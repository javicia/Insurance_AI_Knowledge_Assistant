"""Consistent, verifiable backup of the deployment's persistent data.

Taken before the All-in-One migration. Two different techniques, because copying a live
database's files is not a backup:

  PostgreSQL -> `pg_dumpall` through the running server, which gives a transactionally
                consistent logical dump. Copying $PGDATA from under a running postmaster can
                capture a torn page and restore into a database that will not start.
  Keycloak / Kafka / otel -> a tar of the volume taken from a throwaway container. Keycloak's
                H2 file and Kafka's log segments are safe to copy once their process is stopped;
                while running, the tar is best-effort, so the caller is told which mode was used.

Nothing is deleted and no volume is touched. Everything lands OUTSIDE the repository.

USAGE
    python scripts/backup_volumes.py                 # live (postgres dump is still consistent)
    python scripts/backup_volumes.py --verify <dir>
"""

from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
from datetime import datetime, timezone
from pathlib import Path

BACKUP_ROOT = Path("D:/Javier/Proyectos/_rag_springai_backups")
PROJECT = "insurance-knowledge-assistant"
PG_CONTAINER = "insurance-ai-postgres"
PG_USER = "insurance_ai"
PG_DB = "insurance_ai"

# Volumes that hold state. Their service is recorded so the report says what each one is.
VOLUMES = {
    f"{PROJECT}_postgres-data": "postgres (documentos, chunks, embeddings, auditoria)",
    f"{PROJECT}_keycloak-data": "keycloak (realms, usuarios, roles)",
    f"{PROJECT}_kafka-data": "kafka (segmentos de log)",
    f"{PROJECT}_otel-security-events": "otel (eventos de seguridad)",
}

# Row counts that must survive the migration unchanged. Chosen because each one would be a
# different kind of data loss: corpus, vectors, audit trail, governance.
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
    # Identity of the vector space. A migration that changed this would invalidate every
    # embedding, so it is recorded as a value and not just a count.
    "embedding_dims": "SELECT DISTINCT vector_dims(embedding) FROM vector_store_bge_m3 LIMIT 1",
    "pgvector_version": "SELECT extversion FROM pg_extension WHERE extname='vector'",
    "pg_version": "SHOW server_version",
}


def run(args: list[str], capture: bool = True) -> subprocess.CompletedProcess:
    return subprocess.run(args, capture_output=capture, text=True,
                          encoding="utf-8", errors="replace")


def psql(sql: str) -> str:
    proc = run(["docker", "exec", PG_CONTAINER, "psql", "-U", PG_USER, "-d", PG_DB,
                "-t", "-A", "-c", sql])
    return proc.stdout.strip() if proc.returncode == 0 else f"ERROR: {proc.stderr.strip()[:80]}"


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--verify", type=Path, default=None)
    args = ap.parse_args()

    if args.verify:
        return verify(args.verify)

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%M%SZ")
    out = BACKUP_ROOT / f"volumes-{stamp}"
    out.mkdir(parents=True, exist_ok=True)
    print(f"respaldo en: {out}\n")

    # 1. Logical, transactionally consistent dump of the whole cluster.
    counts = {name: psql(sql) for name, sql in COUNT_QUERIES.items()}
    print("recuentos ANTES:")
    for name, value in counts.items():
        print(f"  {name:<24} {value}")

    dump = out / "postgres-all.sql"
    proc = run(["docker", "exec", PG_CONTAINER, "pg_dumpall", "-U", PG_USER])
    if proc.returncode != 0:
        raise SystemExit(f"pg_dumpall fallo: {proc.stderr[:300]}")
    dump.write_text(proc.stdout, encoding="utf-8")
    print(f"\npg_dumpall -> {dump.name} ({dump.stat().st_size} B)")

    # 2. Volume tars. Read-only mount of the source so the backup cannot modify it.
    artefacts = {"postgres-all.sql": sha256(dump)}
    running = {c for c in run(["docker", "ps", "--format", "{{.Names}}"]).stdout.split()}
    for volume, purpose in VOLUMES.items():
        exists = run(["docker", "volume", "inspect", volume]).returncode == 0
        if not exists:
            print(f"  (ausente: {volume})")
            continue
        tar = out / f"{volume}.tar"
        proc = run(["docker", "run", "--rm", "-v", f"{volume}:/src:ro",
                    "-v", f"{out.as_posix()}:/dst", "alpine:3.21",
                    "tar", "-cf", f"/dst/{tar.name}", "-C", "/src", "."])
        if proc.returncode != 0 or not tar.exists():
            print(f"  FALLO tar {volume}: {proc.stderr[:120]}")
            continue
        artefacts[tar.name] = sha256(tar)
        print(f"  {tar.name:<52} {tar.stat().st_size:>12} B  [{purpose}]")

    manifest = {
        "takenAt": stamp,
        "project": PROJECT,
        # Recorded because a tar of a live volume is best-effort for Keycloak and Kafka; the
        # PostgreSQL dump is consistent regardless.
        "containersRunningDuringBackup": sorted(n for n in running if "insurance-ai" in n),
        "countsBefore": counts,
        "artefacts": artefacts,
        "volumes": VOLUMES,
    }
    (out / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False),
                                       encoding="utf-8")
    print(f"\nmanifiesto: {out / 'manifest.json'}")
    return verify(out)


def verify(out: Path) -> int:
    manifest_path = out / "manifest.json"
    if not manifest_path.exists():
        print(f"NO VERIFICADO: falta {manifest_path}")
        return 1
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    problems = []
    for name, digest in manifest["artefacts"].items():
        path = out / name
        if not path.exists():
            problems.append(f"ausente {name}")
        elif sha256(path) != digest:
            problems.append(f"digest distinto {name}")

    dump = out / "postgres-all.sql"
    if dump.exists():
        text = dump.read_text(encoding="utf-8", errors="replace")
        # A dump that does not end with the completion marker was truncated.
        if "PostgreSQL database cluster dump complete" not in text:
            problems.append("el volcado de postgres no termina con el marcador de completitud")
        for table in ("vector_store_bge_m3", "documents", "ai_audit_records"):
            if table not in text:
                problems.append(f"el volcado no menciona {table}")

    print(f"\nverificando {out.name} ...")
    print(f"  artefactos: {len(manifest['artefacts'])}")
    if problems:
        for p in problems:
            print(f"  PROBLEMA: {p}")
        print("RESPALDO NO VERIFICADO")
        return 1
    print("RESPALDO VERIFICADO: digests intactos y volcado completo")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
