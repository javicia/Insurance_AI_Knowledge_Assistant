#!/usr/bin/env python3
"""FASE 34 (F33-008) - Inventario de SOLO LECTURA de los documentos sinteticos de benchmark.

    python scripts/fase34_bench_inventory.py

No escribe nada. No borra nada. Su objetivo es responder, con datos y no por el nombre:

  1. Que documentos son realmente sinteticos y por que lo sabemos.
  2. Cuantos chunks y embeddings cuelgan de ellos, en las dos tablas de vectores.
  3. Que mas los referencia (auditoria, evaluacion) y que se romperia al borrarlos.

El enunciado advierte expresamente: "No supongas que todos los documentos cuyo nombre empieza por
Bench son eliminables. Confirma su procedencia." Asi que el nombre se usa solo como candidato, y la
procedencia se confirma con tres senales independientes que deja `run_benchmark.py`:
el marcador unico que inyecta en el texto, el tipo/clasificacion con que los sube, y que su
contenido duplique el de un documento legitimo.
"""

from __future__ import annotations

import json
import subprocess
import sys

CONTAINER = "insurance-ai-postgres"
USER = "insurance_ai"
DB = "insurance_ai"


def q(sql: str) -> list[list[str]]:
    r = subprocess.run(["docker", "exec", "-i", CONTAINER, "psql", "-U", USER, "-d", DB,
                        "-v", "ON_ERROR_STOP=1", "-tAF\t", "-c", sql],
                       capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        sys.exit(f"consulta fallo: {r.stderr.strip()[:400]}")
    return [ln.split("\t") for ln in r.stdout.strip().splitlines() if ln.strip()]


def main() -> int:
    print("== 1. Candidatos por nombre ==")
    rows = q("""
        SELECT d.id::text, d.name, d.type, d.classification, d.created_at::text,
               (SELECT count(*) FROM document_versions v WHERE v.document_id = d.id)
        FROM documents d
        WHERE d.name LIKE 'Bench %'
        ORDER BY d.created_at;
    """)
    for r in rows:
        print(f"  {r[0]}  {r[1]:42} {r[2]:10} {r[3]:12} {r[4][:19]}  versiones={r[5]}")
    print(f"  total candidatos: {len(rows)}")
    candidate_ids = [r[0] for r in rows]

    print("\n== 2. Confirmacion de procedencia (no por el nombre) ==")
    # Senal 1: el marcador unico que run_benchmark.py inyecta en el texto de cada PDF generado.
    marker = q("""
        SELECT count(DISTINCT dv.document_id)
        FROM vector_store v
        JOIN document_versions dv ON dv.id = (v.metadata->>'documentVersionId')::uuid
        WHERE v.content ILIKE '%Identificador unico de ejecucion de benchmark%'
           OR v.content ILIKE '%Identificador único de ejecución de benchmark%';
    """)
    print(f"  documentos con el marcador de benchmark en su texto : {marker[0][0]}")

    # Senal 2: todos subidos como POLICY/INTERNAL, que es lo que hace el script.
    types = q("""
        SELECT d.type, d.classification, count(*)
        FROM documents d WHERE d.name LIKE 'Bench %'
        GROUP BY 1,2;
    """)
    for t in types:
        print(f"  tipo/clasificacion uniforme                        : {t[0]}/{t[1]} x{t[2]}")

    # Senal 3: su nombre deriva del stem de un PDF del corpus legitimo.
    print("\n  Correspondencia con documentos legitimos (duplicacion de contenido):")
    pairs = q("""
        SELECT b.name, l.name
        FROM documents b
        JOIN documents l
          ON lower(replace(b.name, 'Bench ', '')) = lower(replace(l.name, ' ', '-'))
        WHERE b.name LIKE 'Bench %' AND l.name NOT LIKE 'Bench %';
    """)
    if pairs:
        for p in pairs:
            print(f"    {p[0]:42} <-> {p[1]}")
    else:
        print("    (sin correspondencia exacta por nombre; ver el marcador de arriba)")

    print("\n== 3. Volumen de datos que cuelga de ellos ==")
    vol = q("""
        WITH bench AS (SELECT id FROM documents WHERE name LIKE 'Bench %'),
             bv AS (SELECT v.id FROM document_versions v JOIN bench b ON v.document_id = b.id)
        SELECT (SELECT count(*) FROM bench),
               (SELECT count(*) FROM bv),
               (SELECT count(*) FROM vector_store vs
                  WHERE (vs.metadata->>'documentVersionId')::uuid IN (SELECT id FROM bv)),
               (SELECT count(*) FROM vector_store_bge_m3 vs
                  WHERE (vs.metadata->>'documentVersionId')::uuid IN (SELECT id FROM bv)),
               (SELECT count(*) FROM vector_store),
               (SELECT count(*) FROM vector_store_bge_m3);
    """)
    docs, vers, legacy, bge, tot_legacy, tot_bge = (int(x) for x in vol[0])
    print(f"  documentos                   : {docs}")
    print(f"  versiones                    : {vers}")
    print(f"  chunks en vector_store       : {legacy} de {tot_legacy}"
          f"  ({legacy / tot_legacy * 100:.2f} %)")
    print(f"  chunks en vector_store_bge_m3: {bge} de {tot_bge}"
          f"  ({bge / tot_bge * 100:.2f} %)")

    print("\n== 4. Que mas los referencia (lo que se romperia al borrar) ==")
    tables = q("""
        SELECT table_name, column_name
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND (column_name ILIKE '%document_id%' OR column_name ILIKE '%document_version_id%')
        ORDER BY table_name, column_name;
    """)
    print("  columnas que apuntan a documentos:")
    for t in tables:
        print(f"    {t[0]}.{t[1]}")

    # La auditoria es inmutable por diseno: si cita estos documentos, borrarlos deja trazas
    # huerfanas y eso es una decision que no se puede tomar a la ligera.
    # `ai_audit_records` es inmutable por diseno: si cita estos documentos, borrarlos deja trazas
    # huerfanas, y eso no es una decision que se pueda tomar a la ligera en un sistema cuyo
    # registro de auditoria es un requisito de cumplimiento.
    audit_cols = q("""
        SELECT column_name FROM information_schema.columns
        WHERE table_schema='public' AND table_name='ai_audit_records'
          AND data_type IN ('text','character varying')
        ORDER BY 1;
    """)
    names = [c[0] for c in audit_cols]
    print(f"\n  columnas de texto en ai_audit_records: {', '.join(names)}")
    for col in [c for c in names if c in ("answer", "question", "retrieved_context")]:
        hit = q(f"""
            SELECT count(*) FROM ai_audit_records a
            WHERE EXISTS (SELECT 1 FROM documents d
                          WHERE d.name LIKE 'Bench %' AND a.{col} ILIKE '%' || d.name || '%');
        """)
        print(f"    registros cuyo `{col}` menciona un documento Bench: {hit[0][0]}")

    fks = q("""
        SELECT tc.table_name, kcu.column_name, ccu.table_name, rc.delete_rule
        FROM information_schema.table_constraints tc
        JOIN information_schema.key_column_usage kcu ON tc.constraint_name = kcu.constraint_name
        JOIN information_schema.constraint_column_usage ccu ON tc.constraint_name = ccu.constraint_name
        JOIN information_schema.referential_constraints rc ON tc.constraint_name = rc.constraint_name
        WHERE tc.constraint_type = 'FOREIGN KEY'
          AND ccu.table_name IN ('documents', 'document_versions');
    """)
    print("\n  claves ajenas hacia documents/document_versions (y su ON DELETE):")
    for f in fks:
        print(f"    {f[0]}.{f[1]} -> {f[2]}  ON DELETE {f[3]}")

    print("\n== 5. Identificadores, para el plan de limpieza ==")
    print(json.dumps(candidate_ids, indent=2))
    print("\n  NO se ejecuta ningun DELETE. Ver docs/operations/FASE_34_LIMPIEZA_BENCH_PLAN_ES.md")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
