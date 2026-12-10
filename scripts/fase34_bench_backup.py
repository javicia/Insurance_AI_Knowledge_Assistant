#!/usr/bin/env python3
"""FASE 34 (F33-008) - Respaldo reversible de los 7 documentos sinteticos, y NADA MAS.

    python scripts/fase34_bench_backup.py backup     # vuelca a backups/fase34-bench/
    python scripts/fase34_bench_backup.py verify     # comprueba recuentos del volcado
    python scripts/fase34_bench_backup.py test-restore  # restaura en una BD AISLADA y compara
    python scripts/fase34_bench_backup.py emit-delete   # IMPRIME el SQL de borrado (no lo ejecuta)

ESTE SCRIPT NO BORRA NADA. `emit-delete` solo escribe el SQL por salida estandar para que una
persona lo revise y lo ejecute si lo autoriza. No existe ninguna ruta de codigo aqui que ejecute un
DELETE contra la base principal: eso es deliberado, porque el enunciado distingue expresamente
entre autorizar la PREPARACION de la limpieza y autorizar el BORRADO.

Que se respalda, y por que ese conjunto exacto: las filas de las 6 tablas que dejarian de existir
o quedarian huerfanas. `ai_audit_records` NO entra, y eso se comprobo: no guarda texto de pregunta
ni de respuesta (sus columnas de texto son trace_id, outcome, provider, grounding_status,
retrieval_outcome, prompt_key, error_classification), asi que borrar estos documentos no deja
ninguna traza de auditoria huerfana.
"""

from __future__ import annotations

import csv
import io
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "backups" / "fase34-bench"

MAIN = dict(container="insurance-ai-postgres", user="insurance_ai", db="insurance_ai")
# Base AISLADA para probar la restauracion. Es la de la version anterior, en su propio volumen y su propio
# proyecto compose: restaurar ahi no puede afectar a la base principal.
ISOLATED = dict(container="fase30-eval-postgres", user="fase30_eval", db="fase30_eval")

# El criterio es la tabla de exclusion, que se poblo por PROCEDENCIA (el marcador que el benchmark
# escribe en sus propios PDF), no por el nombre del documento.
VERSIONS = "(SELECT document_version_id FROM excluded_document_versions)"
DOCS = "(SELECT DISTINCT document_id FROM excluded_document_versions)"

# Orden de volcado = orden de restauracion: padres antes que hijos.
TABLES: list[tuple[str, str]] = [
    ("documents", f"SELECT * FROM documents WHERE id IN {DOCS}"),
    ("document_versions", f"SELECT * FROM document_versions WHERE id IN {VERSIONS}"),
    ("document_version_contents",
     f"SELECT * FROM document_version_contents WHERE document_version_id IN {VERSIONS}"),
    ("document_chunks", f"SELECT * FROM document_chunks WHERE document_version_id IN {VERSIONS}"),
    ("vector_store",
     f"SELECT * FROM vector_store WHERE (metadata->>'documentVersionId')::uuid IN {VERSIONS}"),
    ("vector_store_bge_m3",
     f"SELECT * FROM vector_store_bge_m3 WHERE (metadata->>'documentVersionId')::uuid IN {VERSIONS}"),
    ("excluded_document_versions", "SELECT * FROM excluded_document_versions"),
]


def psql(db: dict, sql: str, stdin: str | None = None) -> str:
    cmd = ["docker", "exec", "-i", db["container"], "psql", "-U", db["user"], "-d", db["db"],
           "-v", "ON_ERROR_STOP=1", "-tAF\t"]
    cmd += ["-c", sql] if stdin is None else ["-q"]
    r = subprocess.run(cmd, input=stdin, capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        sys.exit(f"psql fallo en {db['container']}: {r.stderr.strip()[:500]}")
    return r.stdout


def copy_out(db: dict, query: str) -> str:
    """CSV con cabecera. Se usa COPY y no INSERT generados porque el tipo `vector` se serializa
    correctamente como texto y vuelve a entrar con COPY FROM sin perder precision."""
    r = subprocess.run(["docker", "exec", "-i", db["container"], "psql", "-U", db["user"],
                        "-d", db["db"], "-v", "ON_ERROR_STOP=1",
                        "-c", f"\\copy ({query}) TO STDOUT WITH (FORMAT csv, HEADER true)"],
                       capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        sys.exit(f"COPY fallo: {r.stderr.strip()[:500]}")
    return r.stdout


def count_csv_rows(csv_text: str) -> int:
    """Cuenta filas con un parser CSV de verdad, no por lineas.

    `vector_store.content` y `document_chunks.content` contienen saltos de linea del PDF original,
    asi que una fila CSV ocupa varias lineas de fichero. Contar con `splitlines()` daba 896 donde
    hay 376: un respaldo que parece inconsistente sin estarlo, o -peor- al reves. Lo delato que
    `vector_store_bge_m3` si daba 376, porque el script de embeddings normaliza los saltos a
    espacios y ahi una fila SI es una linea.
    """
    rows = list(csv.reader(io.StringIO(csv_text)))
    return max(0, len(rows) - 1)  # menos la cabecera


def do_backup() -> int:
    OUT.mkdir(parents=True, exist_ok=True)
    print(f"==> volcando a {OUT}")
    manifest = []
    for table, query in TABLES:
        csv_text = copy_out(MAIN, query)
        rows = count_csv_rows(csv_text)
        (OUT / f"{table}.csv").write_text(csv_text, encoding="utf-8", newline="")
        manifest.append(f"{table}\t{rows}")
        print(f"    {table:28} {rows:5} filas")
    (OUT / "MANIFEST.tsv").write_text("\n".join(manifest) + "\n", encoding="utf-8")
    print(f"\n    manifiesto: {OUT / 'MANIFEST.tsv'}")
    print("    NO se ha borrado nada.")
    return 0


def do_verify() -> int:
    manifest = OUT / "MANIFEST.tsv"
    if not manifest.exists():
        sys.exit("no hay volcado: ejecuta primero `backup`")
    print("==> comparando volcado contra la base principal")
    ok = True
    for line in manifest.read_text(encoding="utf-8").strip().splitlines():
        table, expected = line.split("\t")
        query = dict(TABLES)[table]
        live = int(psql(MAIN, f"SELECT count(*) FROM ({query}) t;").strip())
        dumped = count_csv_rows((OUT / f"{table}.csv").read_text(encoding="utf-8"))
        match = (live == dumped == int(expected))
        ok &= match
        print(f"    [{'OK ' if match else 'FALLA'}] {table:28} base={live} volcado={dumped}")
    print("\n" + ("Volcado consistente." if ok else "VOLCADO INCONSISTENTE: no autorizar borrado."))
    return 0 if ok else 1


def do_test_restore() -> int:
    """Restaura en la base AISLADA, en un esquema propio, y compara recuentos.

    Probar la restauracion en la base principal no probaria nada: las filas ya estan ahi. Por eso
    va a un esquema nuevo de otra base, donde el exito o el fracaso es inequivoco.
    """
    schema = "fase34_restore_test"
    print(f"==> restaurando en {ISOLATED['container']}, esquema {schema}")
    psql(ISOLATED, f"DROP SCHEMA IF EXISTS {schema} CASCADE; CREATE SCHEMA {schema};")

    ok = True
    for table, _ in TABLES:
        csv_text = (OUT / f"{table}.csv").read_text(encoding="utf-8")
        header = csv_text.splitlines()[0]
        expected = count_csv_rows(csv_text)
        # Se crea la tabla destino como copia vacia de la estructura real de la base principal.
        ddl = psql(MAIN, f"""
            SELECT string_agg(column_name || ' ' || udt_name, ', ' ORDER BY ordinal_position)
            FROM information_schema.columns
            WHERE table_schema='public' AND table_name='{table}';""").strip()
        psql(ISOLATED, f"CREATE TABLE {schema}.{table} ({ddl});")
        r = subprocess.run(["docker", "exec", "-i", ISOLATED["container"], "psql",
                            "-U", ISOLATED["user"], "-d", ISOLATED["db"], "-v", "ON_ERROR_STOP=1",
                            "-c", f"\\copy {schema}.{table} ({header}) FROM STDIN "
                                  f"WITH (FORMAT csv, HEADER true)"],
                           input=csv_text,
                           capture_output=True, text=True, encoding="utf-8")
        if r.returncode != 0:
            print(f"    [FALLA] {table}: {r.stderr.strip()[:200]}")
            ok = False
            continue
        restored = int(psql(ISOLATED, f"SELECT count(*) FROM {schema}.{table};").strip())
        match = restored == expected
        ok &= match
        print(f"    [{'OK ' if match else 'FALLA'}] {table:28} restauradas={restored}/{expected}")

    print("\n" + ("Restauracion validada: el respaldo es utilizable."
                  if ok else "LA RESTAURACION FALLA: no autorizar borrado."))
    print(f"Para limpiar la prueba: DROP SCHEMA {schema} CASCADE; en {ISOLATED['container']}")
    return 0 if ok else 1


def do_emit_delete() -> int:
    """Imprime la transaccion de borrado. NO la ejecuta."""
    print(f"""-- FASE 34 (F33-008) - Borrado selectivo de los 7 documentos sinteticos de benchmark.
-- GENERADO POR scripts/fase34_bench_backup.py. NO SE EJECUTA AUTOMATICAMENTE.
--
-- REQUISITOS ANTES DE EJECUTAR:
--   1. `python scripts/fase34_bench_backup.py backup` terminado.
--   2. `... verify` en verde.
--   3. `... test-restore` en verde.
--   4. Autorizacion explicita del propietario para una operacion destructiva.
--
-- Todo va en UNA transaccion: si cualquier paso falla, no se borra nada.
-- El criterio es `excluded_document_versions`, poblada por procedencia y no por nombre.

BEGIN;

-- Recuentos previos, para dejarlos en el log de la sesion.
SELECT 'antes' AS momento,
       (SELECT count(*) FROM documents) AS documentos,
       (SELECT count(*) FROM vector_store) AS chunks_v1,
       (SELECT count(*) FROM vector_store_bge_m3) AS chunks_bge;

-- 1. Vectores. No tienen clave ajena hacia document_versions (se referencian por metadata JSON),
--    asi que hay que borrarlos explicitamente: ningun CASCADE los alcanza.
DELETE FROM vector_store
 WHERE (metadata->>'documentVersionId')::uuid IN {VERSIONS};
DELETE FROM vector_store_bge_m3
 WHERE (metadata->>'documentVersionId')::uuid IN {VERSIONS};

-- 2. Chunks y contenidos. `document_chunks.document_version_id` y
--    `document_version_contents.document_version_id` son ON DELETE CASCADE, asi que el paso 3 los
--    arrastraria; se borran aqui de forma explicita para que el recuento sea auditable.
DELETE FROM document_chunks WHERE document_version_id IN {VERSIONS};
DELETE FROM document_version_contents WHERE document_version_id IN {VERSIONS};

-- 3. Versiones y documentos. `document_versions.document_id` es ON DELETE NO ACTION, de modo que
--    el orden importa: primero las versiones, despues los documentos.
DELETE FROM document_versions WHERE id IN {VERSIONS};
DELETE FROM documents WHERE id IN {DOCS};

-- 4. La tabla de exclusion se queda COMO ESTA, a proposito. Es el registro de que esos
--    identificadores fueron retirados y por que. Vaciarla borraria la justificacion.

-- Comprobacion final. Debe dar 37 documentos, 1.661 chunks v1 y 1.661 chunks bge-m3.
SELECT 'despues' AS momento,
       (SELECT count(*) FROM documents) AS documentos,
       (SELECT count(*) FROM vector_store) AS chunks_v1,
       (SELECT count(*) FROM vector_store_bge_m3) AS chunks_bge;

-- Revisa los numeros ANTES de confirmar.
-- COMMIT;
ROLLBACK;  -- <- por defecto NO borra. Cambiar a COMMIT deliberadamente.
""")
    return 0


COMMANDS = {"backup": do_backup, "verify": do_verify, "test-restore": do_test_restore,
            "emit-delete": do_emit_delete}

if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in COMMANDS:
        sys.exit(f"uso: {Path(sys.argv[0]).name} {{{'|'.join(COMMANDS)}}}")
    raise SystemExit(COMMANDS[sys.argv[1]]())
