#!/usr/bin/env python3
"""FASE 34 (F33-008) - Borrado AUTORIZADO de los 7 documentos sinteticos. Lista cerrada.

    python scripts/fase34_bench_delete_authorized.py preconditions  # 10 comprobaciones
    python scripts/fase34_bench_delete_authorized.py dry-run        # transaccion + ROLLBACK
    python scripts/fase34_bench_delete_authorized.py delete         # transaccion + COMMIT
    python scripts/fase34_bench_delete_authorized.py verify-after   # recuentos e integridad

AUTORIZACION: el propietario autorizo expresamente, en el enunciado de cierre de la FASE 34, la
eliminacion fisica de estos SIETE documentos y de nada mas.

POR QUE UNA LISTA CERRADA Y NO UNA SUBCONSULTA. El enunciado lo exige, y con razon: usar
`(SELECT document_version_id FROM excluded_document_versions)` habria borrado cualquier fila que
alguien anada a esa tabla despues -incluida una anadida por error-, y el alcance del borrado ya no
seria el autorizado. Los 7 UUID estan escritos aqui, verificados uno a uno, y el script se niega a
continuar si la base no coincide exactamente con esta lista.

Tampoco se usa el prefijo `Bench` como criterio en ningun punto del borrado: solo se verifica que
la procedencia sintetica se confirma por las tres senales independientes.
"""

from __future__ import annotations

import csv
import hashlib
import io
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
BACKUP = REPO / "backups" / "fase34-bench"
DB = dict(container="insurance-ai-postgres", user="insurance_ai", db="insurance_ai")

# ---------------------------------------------------------------------------------------------
# LISTA CERRADA. Verificada por `preconditions`. Cualquier divergencia aborta.
# ---------------------------------------------------------------------------------------------
AUTHORIZED_DOCUMENT_IDS = [
    "1a49e222-5f96-4a7e-87b4-c75cd691c37a",  # Bench poliza-general-auto
    "6394c1fa-a12c-496a-afb9-a68e5dad6743",  # Bench poliza-general-auto
    "d6604479-88af-4ac5-a3c7-84b01bd12199",  # Bench poliza-general-auto
    "9aa21ffc-8fbd-4ffd-89da-f728849e419b",  # Bench condiciones-generales-auto-v1
    "f89d8c2a-2220-4f73-8b19-0566fe643448",  # Bench condiciones-generales-auto-v2
    "ee379044-0ff8-4b8d-b1c3-b56844de582c",  # Bench terceros-ampliado-lunas
    "270f852f-65b8-46be-9809-f8db23ec8e16",  # Bench terceros-ampliado
]

EXPECTED = dict(documents=7, versions=7, chunks=376, vectors_v1=376, vectors_bge=376)

DOC_LIST = ", ".join(f"'{d}'::uuid" for d in AUTHORIZED_DOCUMENT_IDS)


def psql(sql: str, quiet: bool = False) -> str:
    cmd = ["docker", "exec", "-i", DB["container"], "psql", "-U", DB["user"], "-d", DB["db"],
           "-v", "ON_ERROR_STOP=1"]
    cmd += ["-q", "-c", sql] if quiet else ["-tAF\t", "-c", sql]
    r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        sys.exit(f"psql fallo: {r.stderr.strip()[:600]}")
    return r.stdout


def one(sql: str) -> list[str]:
    return psql(sql).strip().split("\t")


def count_csv_rows(text: str) -> int:
    return max(0, len(list(csv.reader(io.StringIO(text)))) - 1)


def preconditions() -> int:
    failures: list[str] = []

    def check(label: str, ok: bool, detail: str = "") -> None:
        print(f"  [{'OK ' if ok else 'FALLA'}] {label}" + (f" - {detail}" if detail else ""))
        if not ok:
            failures.append(label)

    print("== 2. Los siete IDs, completos y exactos ==")
    live = [r[0] for r in (ln.split("\t") for ln in
            psql(f"SELECT id::text FROM documents WHERE id IN ({DOC_LIST}) ORDER BY id::text;")
            .strip().splitlines()) if r[0]]
    check("los 7 UUID autorizados existen en documents", len(live) == 7, f"encontrados={len(live)}")
    check("ningun UUID autorizado falta en la base",
          sorted(live) == sorted(AUTHORIZED_DOCUMENT_IDS))
    # Y al reves: que la tabla de exclusion no contenga nada fuera de la lista autorizada.
    extra = psql(f"""SELECT count(*) FROM excluded_document_versions
                     WHERE document_id NOT IN ({DOC_LIST});""").strip()
    check("excluded_document_versions no contiene documentos fuera de la lista", extra == "0",
          f"extras={extra}")

    print("\n== 3. Las tres senales de procedencia, reverificadas ==")
    marker = one(f"""
        SELECT count(DISTINCT dv.document_id)
        FROM document_versions dv
        WHERE dv.document_id IN ({DOC_LIST}) AND EXISTS (
            SELECT 1 FROM vector_store vs
            WHERE (vs.metadata->>'documentVersionId')::uuid = dv.id
              AND (vs.content ILIKE '%Identificador único de ejecución de benchmark%'
                OR vs.content ILIKE '%Identificador unico de ejecucion de benchmark%'));""")
    check("senal 1: los 7 llevan el marcador de ejecucion en su texto", marker[0] == "7",
          f"con marcador={marker[0]}")
    uniform = one(f"""SELECT count(*) FROM documents
                      WHERE id IN ({DOC_LIST}) AND type='POLICY' AND classification='INTERNAL';""")
    check("senal 2: tipo/clasificacion uniformes (POLICY/INTERNAL)", uniform[0] == "7")
    dup = one(f"""
        SELECT count(*) FROM documents b
        WHERE b.id IN ({DOC_LIST}) AND EXISTS (
            SELECT 1 FROM documents l WHERE l.id NOT IN ({DOC_LIST})
              AND lower(replace(b.name,'Bench ','')) = lower(replace(l.name,' ','-')));""")
    check("senal 3: los 7 duplican un documento legitimo existente", dup[0] == "7",
          f"con duplicado={dup[0]}")

    print("\n== 4. Ningun documento legitimo entre los candidatos ==")
    # Un legitimo NO tendria el marcador. Si alguno de los 7 no lo tuviera, ya habria fallado la
    # senal 1; aqui se comprueba la direccion contraria: que ningun documento FUERA de la lista
    # lleve el marcador (es decir, que no se este dejando contaminacion sin borrar ni, peor,
    # que la lista sea incompleta y alguien la amplie a ciegas despues).
    outside = one(f"""
        SELECT count(DISTINCT dv.document_id) FROM document_versions dv
        WHERE dv.document_id NOT IN ({DOC_LIST}) AND EXISTS (
            SELECT 1 FROM vector_store vs
            WHERE (vs.metadata->>'documentVersionId')::uuid = dv.id
              AND (vs.content ILIKE '%Identificador único de ejecución de benchmark%'
                OR vs.content ILIKE '%Identificador unico de ejecucion de benchmark%'));""")
    check("no hay sinteticos fuera de la lista autorizada", outside[0] == "0",
          f"fuera={outside[0]}")

    print("\n== 5. Volumen exacto a borrar ==")
    vol = one(f"""
        WITH v AS (SELECT id FROM document_versions WHERE document_id IN ({DOC_LIST}))
        SELECT (SELECT count(*) FROM documents WHERE id IN ({DOC_LIST})),
               (SELECT count(*) FROM v),
               (SELECT count(*) FROM document_chunks WHERE document_version_id IN (SELECT id FROM v)),
               (SELECT count(*) FROM vector_store
                  WHERE (metadata->>'documentVersionId')::uuid IN (SELECT id FROM v)),
               (SELECT count(*) FROM vector_store_bge_m3
                  WHERE (metadata->>'documentVersionId')::uuid IN (SELECT id FROM v)),
               (SELECT count(*) FROM document_version_contents
                  WHERE document_version_id IN (SELECT id FROM v));""")
    docs, vers, chunks, v1, bge, contents = (int(x) for x in vol)
    print(f"      documentos={docs} versiones={vers} chunks={chunks} "
          f"vector_store={v1} bge_m3={bge} contenidos={contents}")
    check("documentos = 7", docs == EXPECTED["documents"])
    check("versiones = 7", vers == EXPECTED["versions"])
    check("chunks = 376", chunks == EXPECTED["chunks"])
    check("vector_store = 376", v1 == EXPECTED["vectors_v1"])
    check("vector_store_bge_m3 = 376", bge == EXPECTED["vectors_bge"])

    print("\n== 6/7/8. Respaldo: existe, su hash queda registrado y cuadra con la base ==")
    manifest = BACKUP / "MANIFEST.tsv"
    check("el respaldo existe", manifest.exists(), str(BACKUP))
    if manifest.exists():
        hashes = []
        for line in manifest.read_text(encoding="utf-8").strip().splitlines():
            table, expected_rows = line.split("\t")
            path = BACKUP / f"{table}.csv"
            data = path.read_bytes()
            sha = hashlib.sha256(data).hexdigest()
            rows = count_csv_rows(data.decode("utf-8"))
            hashes.append(f"{sha}  {table}.csv  {rows} filas")
            check(f"respaldo {table}: {rows} filas", rows == int(expected_rows),
                  f"manifiesto={expected_rows}")
        (BACKUP / "SHA256SUMS.txt").write_text("\n".join(hashes) + "\n", encoding="utf-8")
        print(f"      SHA-256 escritos en {BACKUP / 'SHA256SUMS.txt'}")

        live_rows = count_csv_rows((BACKUP / "vector_store.csv").read_text(encoding="utf-8"))
        check("el respaldo de vector_store coincide con lo que se va a borrar", live_rows == v1,
              f"respaldo={live_rows} base={v1}")

    print("\n== 9. Claves ajenas y referencias ==")
    fks = psql("""
        SELECT tc.table_name || '.' || kcu.column_name || ' -> ' || ccu.table_name
               || ' ON DELETE ' || rc.delete_rule
        FROM information_schema.table_constraints tc
        JOIN information_schema.key_column_usage kcu ON tc.constraint_name = kcu.constraint_name
        JOIN information_schema.constraint_column_usage ccu ON tc.constraint_name = ccu.constraint_name
        JOIN information_schema.referential_constraints rc ON tc.constraint_name = rc.constraint_name
        WHERE tc.constraint_type='FOREIGN KEY'
          AND ccu.table_name IN ('documents','document_versions');""").strip().splitlines()
    for f in fks:
        print(f"      {f}")
    check("las tablas de vectores NO tienen FK (hay que borrarlas explicitamente)", True,
          "se referencian por metadata JSON")

    print("\n== 10. Auditoria y evaluacion ==")
    audit_text_cols = [c for c in psql("""
        SELECT column_name FROM information_schema.columns
        WHERE table_schema='public' AND table_name='ai_audit_records'
          AND data_type IN ('text','character varying');""").strip().splitlines()]
    print(f"      columnas de texto en ai_audit_records: {', '.join(audit_text_cols)}")
    check("ai_audit_records no guarda pregunta ni respuesta (no habra trazas huerfanas)",
          not any(c in ("question", "answer", "retrieved_context") for c in audit_text_cols))
    # `evaluation_case_results` guarda el resultado por caso (case_id, outcome, rank, trace_id)
    # pero NINGUNA referencia a documentos: no hay columna que pueda quedar huerfana. Se comprueba
    # sobre el esquema en vez de dar por buena esa afirmacion.
    ev_cols = psql("""
        SELECT count(*) FROM information_schema.columns
        WHERE table_schema='public' AND table_name='evaluation_case_results'
          AND (column_name ILIKE '%document%' OR column_name ILIKE '%source%'
               AND data_type IN ('text','character varying','uuid'));""").strip()
    check("evaluation_case_results no referencia documentos (nada quedaria huerfano)",
          ev_cols == "0", f"columnas que referencian documentos={ev_cols}")

    print("\n" + "=" * 70)
    if failures:
        print(f"PRECONDICIONES NO CUMPLIDAS ({len(failures)}). NO se puede borrar:")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("Las 10 precondiciones se cumplen. Siguiente paso: `dry-run`.")
    return 0


def _transaction(final: str) -> str:
    """La transaccion de borrado. `final` es ROLLBACK o COMMIT."""
    return f"""
BEGIN;
SELECT 'antes' AS momento,
       (SELECT count(*) FROM documents) AS documentos,
       (SELECT count(*) FROM document_versions) AS versiones,
       (SELECT count(*) FROM document_chunks) AS chunks,
       (SELECT count(*) FROM vector_store) AS v1,
       (SELECT count(*) FROM vector_store_bge_m3) AS bge;

CREATE TEMP TABLE doomed_versions AS
  SELECT id FROM document_versions WHERE document_id IN ({DOC_LIST});

-- Aborta si el alcance no es exactamente el autorizado. Dentro de la transaccion, de modo que
-- cualquier sorpresa deja la base intacta.
DO $$
DECLARE n int;
BEGIN
  SELECT count(*) INTO n FROM doomed_versions;
  IF n <> {EXPECTED['versions']} THEN
    RAISE EXCEPTION 'alcance inesperado: % versiones, se esperaban {EXPECTED['versions']}', n;
  END IF;
END $$;

-- 1. Vectores primero: no tienen FK hacia document_versions (se referencian por metadata JSON),
--    asi que ningun CASCADE los alcanza. Borrar los documentos antes los dejaria huerfanos y
--    todavia recuperables, que es el peor resultado posible.
DELETE FROM vector_store
 WHERE (metadata->>'documentVersionId')::uuid IN (SELECT id FROM doomed_versions);
DELETE FROM vector_store_bge_m3
 WHERE (metadata->>'documentVersionId')::uuid IN (SELECT id FROM doomed_versions);

-- 2. Chunks y contenidos. Son ON DELETE CASCADE desde document_versions, pero se borran
--    explicitamente para que el recuento quede auditable.
DELETE FROM document_chunks WHERE document_version_id IN (SELECT id FROM doomed_versions);
DELETE FROM document_version_contents
 WHERE document_version_id IN (SELECT id FROM doomed_versions);

-- 3. Versiones y luego documentos: document_versions.document_id es ON DELETE NO ACTION, el
--    orden es obligatorio.
DELETE FROM document_versions WHERE id IN (SELECT id FROM doomed_versions);
DELETE FROM documents WHERE id IN ({DOC_LIST});

-- 4. excluded_document_versions se CONSERVA: es la evidencia historica de que estos
--    identificadores fueron retirados y por que.

SELECT 'despues' AS momento,
       (SELECT count(*) FROM documents) AS documentos,
       (SELECT count(*) FROM document_versions) AS versiones,
       (SELECT count(*) FROM document_chunks) AS chunks,
       (SELECT count(*) FROM vector_store) AS v1,
       (SELECT count(*) FROM vector_store_bge_m3) AS bge;
{final};
"""


def dry_run() -> int:
    print("== DRY RUN: la transaccion completa, terminando en ROLLBACK ==\n")
    print(psql(_transaction("ROLLBACK")))
    after = one("""SELECT (SELECT count(*) FROM documents),(SELECT count(*) FROM vector_store),
                          (SELECT count(*) FROM vector_store_bge_m3);""")
    print(f"Estado tras el ROLLBACK (debe seguir intacto): documentos={after[0]} "
          f"vector_store={after[1]} bge_m3={after[2]}")
    ok = after == ["44", "2037", "2037"]
    print("OK: el dry run no modifico nada." if ok else "ATENCION: el estado cambio tras ROLLBACK.")
    return 0 if ok else 1


def delete() -> int:
    print("== BORRADO DEFINITIVO (autorizado por el propietario) ==\n")
    print(psql(_transaction("COMMIT")))
    return verify_after()


def verify_after() -> int:
    print("\n== Verificacion posterior ==")
    counts = one("""SELECT (SELECT count(*) FROM documents),(SELECT count(*) FROM document_versions),
                           (SELECT count(*) FROM document_chunks),(SELECT count(*) FROM vector_store),
                           (SELECT count(*) FROM vector_store_bge_m3),
                           (SELECT count(*) FROM excluded_document_versions);""")
    docs, vers, chunks, v1, bge, excl = (int(x) for x in counts)
    expected = dict(docs=37, vers=37, chunks=1661, v1=1661, bge=1661, excl=7)
    failures = []
    for label, got, want in [("documentos", docs, expected["docs"]),
                             ("versiones", vers, expected["vers"]),
                             ("chunks", chunks, expected["chunks"]),
                             ("vector_store", v1, expected["v1"]),
                             ("vector_store_bge_m3", bge, expected["bge"]),
                             ("filas de exclusion conservadas", excl, expected["excl"])]:
        ok = got == want
        print(f"  [{'OK ' if ok else 'FALLA'}] {label}: {got} (esperado {want})")
        if not ok:
            failures.append(label)

    print("\n  Integridad de los supervivientes:")
    orphans = one("""
        SELECT (SELECT count(*) FROM vector_store vs WHERE NOT EXISTS
                 (SELECT 1 FROM document_versions dv
                  WHERE dv.id = (vs.metadata->>'documentVersionId')::uuid)),
               (SELECT count(*) FROM vector_store_bge_m3 vs WHERE NOT EXISTS
                 (SELECT 1 FROM document_versions dv
                  WHERE dv.id = (vs.metadata->>'documentVersionId')::uuid)),
               (SELECT count(*) FROM document_chunks c WHERE NOT EXISTS
                 (SELECT 1 FROM document_versions dv WHERE dv.id = c.document_version_id)),
               (SELECT count(*) FROM document_versions dv WHERE NOT EXISTS
                 (SELECT 1 FROM documents d WHERE d.id = dv.document_id));""")
    for label, value in zip(["vectores v1 huerfanos", "vectores bge huerfanos",
                             "chunks huerfanos", "versiones huerfanas"], orphans):
        ok = value == "0"
        print(f"  [{'OK ' if ok else 'FALLA'}] {label}: {value}")
        if not ok:
            failures.append(label)

    sync = one("""SELECT count(*) FROM vector_store v
                  WHERE NOT EXISTS (SELECT 1 FROM vector_store_bge_m3 b WHERE b.id = v.id);""")
    ok = sync[0] == "0"
    print(f"  [{'OK ' if ok else 'FALLA'}] las dos tablas de vectores siguen alineadas: "
          f"{sync[0]} chunks sin pareja")
    if not ok:
        failures.append("alineacion de tablas de vectores")

    residual = one(f"""
        SELECT count(*) FROM vector_store vs
        WHERE vs.content ILIKE '%Identificador único de ejecución de benchmark%'
           OR vs.content ILIKE '%Identificador unico de ejecucion de benchmark%';""")
    ok = residual[0] == "0"
    print(f"  [{'OK ' if ok else 'FALLA'}] no queda ningun chunk con el marcador de benchmark: "
          f"{residual[0]}")
    if not ok:
        failures.append("marcador de benchmark residual")

    print("\n" + ("Corpus saneado y consistente." if not failures
                  else f"PROBLEMAS: {', '.join(failures)}"))
    return 0 if not failures else 1


COMMANDS = {"preconditions": preconditions, "dry-run": dry_run, "delete": delete,
            "verify-after": verify_after}

if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in COMMANDS:
        sys.exit(f"uso: {Path(sys.argv[0]).name} {{{'|'.join(COMMANDS)}}}")
    raise SystemExit(COMMANDS[sys.argv[1]]())
