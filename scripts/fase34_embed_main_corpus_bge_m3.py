#!/usr/bin/env python3
"""FASE 34 - Genera embeddings bge-m3 del corpus PRINCIPAL en `vector_store_bge_m3`.

    python scripts/fase34_embed_main_corpus_bge_m3.py            # los 2.037 chunks
    python scripts/fase34_embed_main_corpus_bge_m3.py --verify   # solo comprobar

POR QUE ES NECESARIO: la tabla `vector_store_bge_m3` la crea V10 pero esta VACIA en la base
principal; los 1.650 vectores bge-m3 de la FASE 30/31 viven en las bases aisladas (puertos
5434/5435). Apuntar el backend principal a una tabla vacia habria dado cero citas en todas las
preguntas, que es exactamente el riesgo que el enunciado advierte en su bloque B.4.

GARANTIAS DE NO DESTRUCCION:
  - `vector_store` se lee y NUNCA se escribe: sus 2.037 embeddings fake v1 (1536 dims) quedan
    intactos, y son lo que permite revertir el proveedor con un cambio de configuracion.
  - La unica escritura va a `vector_store_bge_m3`, que esta vacia. Es una operacion ADITIVA.
  - El rollback es `UPDATE` de configuracion + reinicio; si se quiere limpiar,
    `TRUNCATE vector_store_bge_m3` no toca ningun dato original.
  - Los `id` de chunk se CONSERVAN: los mismos uuid que en `vector_store`, de modo que los
    metadatos (documentId, documentVersionId, page, section) siguen resolviendo contra
    `documents`/`document_versions` y las citas no cambian de identidad.
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
import urllib.request

MAIN = dict(container="insurance-ai-postgres", user="insurance_ai", db="insurance_ai")
OLLAMA_EMBED = "http://localhost:11434/api/embed"
MODEL = "bge-m3:latest"
DIMS = 1024
BATCH = 32


def read(sql: str) -> list[list[str]]:
    r = subprocess.run(["docker", "exec", "-i", MAIN["container"], "psql", "-U", MAIN["user"],
                        "-d", MAIN["db"], "-v", "ON_ERROR_STOP=1", "-tAF\t", "-c", sql],
                       capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        raise RuntimeError(f"lectura fallo: {r.stderr.strip()[:400]}")
    return [ln.split("\t") for ln in r.stdout.strip().splitlines() if ln.strip()]


def write(sql: str) -> None:
    r = subprocess.run(["docker", "exec", "-i", MAIN["container"], "psql", "-U", MAIN["user"],
                        "-d", MAIN["db"], "-v", "ON_ERROR_STOP=1", "-q"],
                       input=sql, capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        raise RuntimeError(f"escritura fallo: {r.stderr.strip()[:600]}")


def embed(texts: list[str]) -> list[list[float]]:
    body = json.dumps({"model": MODEL, "input": texts}).encode()
    req = urllib.request.Request(OLLAMA_EMBED, data=body,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=1800) as r:
        return json.load(r)["embeddings"]


def verify() -> int:
    rows = read("""
        SELECT (SELECT count(*) FROM vector_store),
               (SELECT count(*) FROM vector_store_bge_m3),
               coalesce((SELECT vector_dims(embedding) FROM vector_store_bge_m3 LIMIT 1), 0),
               (SELECT count(*) FROM vector_store v
                  WHERE NOT EXISTS (SELECT 1 FROM vector_store_bge_m3 b WHERE b.id = v.id));
    """)
    legacy, bge, dims, missing = (int(x) for x in rows[0])
    print(f"  vector_store (fake v1, 1536 dims) : {legacy}  <- debe seguir intacto")
    print(f"  vector_store_bge_m3               : {bge} (dims={dims})")
    print(f"  chunks sin vector bge-m3          : {missing}")
    return 0 if (legacy == 2037 and bge == legacy and dims == DIMS and missing == 0) else 1


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--verify", action="store_true")
    a = ap.parse_args()
    if a.verify:
        return verify()

    print("==> FASE 34: embeddings bge-m3 del corpus principal -> vector_store_bge_m3")
    before = read("SELECT count(*) FROM vector_store;")[0][0]
    print(f"    vector_store (origen, solo lectura): {before} chunks")

    probe = embed(["prueba de dimension"])
    if len(probe[0]) != DIMS:
        sys.exit(f"ABORTA: {MODEL} devolvio {len(probe[0])} dims, se esperaban {DIMS}")

    # Solo los chunks que aun no tienen vector: hace el script reanudable sin duplicar trabajo
    # ni violar la clave primaria si se interrumpe a mitad.
    rows = read("""
        SELECT v.id::text, replace(replace(v.content, E'\\t', ' '), E'\\n', ' '), v.metadata::text
        FROM vector_store v
        WHERE NOT EXISTS (SELECT 1 FROM vector_store_bge_m3 b WHERE b.id = v.id)
        ORDER BY v.id;
    """)
    total = len(rows)
    if total == 0:
        print("    nada que hacer: todos los chunks ya tienen vector bge-m3")
        return verify()
    print(f"    pendientes de embeber: {total}")

    esc = lambda s: s.replace("'", "''")  # noqa: E731
    done, t0 = 0, time.perf_counter()
    for start in range(0, total, BATCH):
        group = rows[start:start + BATCH]
        vecs = embed([c for _, c, _ in group])
        if len(vecs) != len(group):
            sys.exit(f"ABORTA: Ollama devolvio {len(vecs)} vectores para {len(group)} chunks")
        values = ",".join(
            f"('{cid}'::uuid,'{esc(content)}','{esc(meta)}'::json,"
            f"'[{','.join(f'{x:.7f}' for x in vec)}]'::vector)"
            for (cid, content, meta), vec in zip(group, vecs))
        write(f"INSERT INTO vector_store_bge_m3 (id, content, metadata, embedding) VALUES {values};")
        done += len(group)
        el = time.perf_counter() - t0
        print(f"    {done}/{total}  {done / el:.2f} chunks/s  ETA {(total - done) / (done / el) / 60:.1f} min")

    print(f"\n==> Completado en {(time.perf_counter() - t0) / 60:.1f} min")
    return verify()


if __name__ == "__main__":
    raise SystemExit(main())
