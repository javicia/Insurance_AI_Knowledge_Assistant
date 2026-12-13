"""Seeds the CANDIDATE volumes from the verified backup, then verifies the row counts.

Why a binary $PGDATA restore and not the SQL dump
-------------------------------------------------
The dump would have to be loaded into a database the backend has already migrated, so Flyway and
the restore would both be writing the same schema and the order would decide the outcome. Copying
$PGDATA instead reproduces the real migration path: init-dirs.sh finds a non-empty data directory
and leaves it strictly alone, Flyway finds V13 already applied and runs nothing, and the corpus,
the HNSW indexes and the audit trail arrive exactly as they are today.

This is only safe because the versions line up, which is the reason the runtime stage is built on
debian:bookworm-slim: PostgreSQL 16 from PGDG - the same packaging the pgvector image uses - plus
vector.so copied out of that very image, so the extension that reads the vectors is the one that
wrote them. postgres-all.sql stays as the fallback if a binary restore ever refuses to start.

Nothing here touches the live deployment's volumes. The names are different by construction and
asserted before anything is written.

USAGE
    python scripts/restore_candidate_volumes.py            # seed the candidate volumes
    python scripts/restore_candidate_volumes.py --verify   # count rows in the running candidate
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path

BACKUP_DIR = Path("D:/Javier/Proyectos/_rag_springai_backups/volumes-2026-12-11T091223Z")
SOURCE_PROJECT = "insurance-knowledge-assistant"
CANDIDATE_PROJECT = "insurance-ai-candidate"
CANDIDATE_CONTAINER = "insurance-ai-candidate"
HELPER_IMAGE = "debian:bookworm-slim"

# backup tar -> candidate volume. The keys are the LIVE volume names, used only to locate the
# archive; the values are where the bytes go, and they are never the keys.
RESTORE_MAP = {
    f"{SOURCE_PROJECT}_postgres-data": f"{CANDIDATE_PROJECT}_candidate-postgres-data",
    f"{SOURCE_PROJECT}_keycloak-data": f"{CANDIDATE_PROJECT}_candidate-keycloak-data",
    f"{SOURCE_PROJECT}_kafka-data": f"{CANDIDATE_PROJECT}_candidate-kafka-data",
    f"{SOURCE_PROJECT}_otel-security-events": f"{CANDIDATE_PROJECT}_candidate-otel-data",
}

COUNT_QUERIES = {
    "documents": "SELECT count(*) FROM documents",
    "document_versions": "SELECT count(*) FROM document_versions",
    "document_chunks": "SELECT count(*) FROM document_chunks",
    "vector_store_bge_m3": "SELECT count(*) FROM vector_store_bge_m3",
    "vector_store": "SELECT count(*) FROM vector_store",
    "ai_audit_records": "SELECT count(*) FROM ai_audit_records",
    "ai_systems": "SELECT count(*) FROM ai_systems",
    "ai_models": "SELECT count(*) FROM ai_models",
    "prompts": "SELECT count(*) FROM prompts",
    "document_corpus_scope": "SELECT count(*) FROM document_corpus_scope",
    "embedding_identity": "SELECT count(*) FROM embedding_identity",
    "flyway_applied": "SELECT count(*) FROM flyway_schema_history WHERE success",
    "embedding_dims": "SELECT DISTINCT vector_dims(embedding) FROM vector_store_bge_m3 LIMIT 1",
    "pgvector_version": "SELECT extversion FROM pg_extension WHERE extname = 'vector'",
    "pg_version": "SELECT version()",
}


def run(cmd: list[str], **kwargs) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, check=True, capture_output=True, text=True, **kwargs)


def baseline() -> dict[str, str]:
    manifest = json.loads((BACKUP_DIR / "manifest.json").read_text(encoding="utf-8"))
    return manifest["countsBefore"]


def seed() -> int:
    # The whole safety argument of this script rests on writing to names that are not the live
    # ones, so it is asserted rather than trusted.
    for live, candidate in RESTORE_MAP.items():
        if candidate == live or SOURCE_PROJECT in candidate:
            print(f"FATAL: destino {candidate} apunta al despliegue vivo", file=sys.stderr)
            return 1

    existing = run(["docker", "volume", "ls", "-q"]).stdout.split()
    for live, candidate in RESTORE_MAP.items():
        archive = BACKUP_DIR / f"{live}.tar"
        if not archive.is_file():
            print(f"FATAL: no existe {archive}", file=sys.stderr)
            return 1

        if candidate not in existing:
            run(["docker", "volume", "create", candidate])

        # Refusing to overwrite is deliberate: a second run would otherwise silently blend a
        # restore into whatever the candidate has since written.
        probe = run([
            "docker", "run", "--rm", "-v", f"{candidate}:/target", HELPER_IMAGE,
            "sh", "-c", "ls -A /target | head -1",
        ])
        if probe.stdout.strip():
            print(f"OMITIDO  {candidate} ya contiene datos (no se sobrescribe)")
            continue

        print(f"restaurando {archive.name} -> {candidate}")
        with archive.open("rb") as stream:
            subprocess.run(
                ["docker", "run", "--rm", "-i", "-v", f"{candidate}:/target", HELPER_IMAGE,
                 "tar", "-C", "/target", "-xf", "-"],
                check=True, stdin=stream,
            )
        listing = run([
            "docker", "run", "--rm", "-v", f"{candidate}:/target", HELPER_IMAGE,
            "sh", "-c", "ls -A /target | wc -l",
        ])
        print(f"   {listing.stdout.strip()} entradas en {candidate}")

    print("volumenes candidatos sembrados")
    return 0


def verify() -> int:
    base = baseline()
    print(f"{'metrica':<26} {'base':<42} {'candidato':<42} veredicto")
    failures = 0
    for name, query in COUNT_QUERIES.items():
        # -U insurance_ai, not the default: this cluster was created by the pgvector image with
        # POSTGRES_USER=insurance_ai, so there is no `postgres` ROLE at all - only the OS user.
        result = subprocess.run(
            ["docker", "exec", "-u", "postgres", CANDIDATE_CONTAINER,
             "psql", "-qtAX", "-U", "insurance_ai", "-d", "insurance_ai", "-c", query],
            capture_output=True, text=True,
        )
        got = result.stdout.strip() if result.returncode == 0 else f"ERROR: {result.stderr.strip()[:30]}"
        want = base.get(name, "?")
        ok = got == want
        if not ok:
            failures += 1
        print(f"{name:<26} {want:<42} {got:<42} {'OK' if ok else 'DISTINTO'}")

    print(f"\n{len(COUNT_QUERIES) - failures}/{len(COUNT_QUERIES)} coinciden con la base")
    return 1 if failures else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", action="store_true",
                        help="cuenta filas en el candidato en ejecucion y compara con la base")
    args = parser.parse_args()
    return verify() if args.verify else seed()


if __name__ == "__main__":
    raise SystemExit(main())
