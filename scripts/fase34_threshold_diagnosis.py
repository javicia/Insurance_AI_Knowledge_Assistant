#!/usr/bin/env python3
"""FASE 34 (Bloque D) - Por que los 9 falsos NO_ANSWER no fundamentan: medida, no hipotesis.

    python scripts/fase34_threshold_diagnosis.py

Los diagnosticos del backend ya descartan dos causas posibles: para estos casos la recuperacion SI
devuelve 8 candidatos finales (`finalCandidates=8`), y la generacion nunca se invoca. Luego no es
un fallo de recall ni de generacion: es que ningun candidato supera el listón de evidencia
suficiente.

Este script mide EXACTAMENTE cuanto le falta a cada uno. Para cada una de las 9 preguntas calcula,
contra `vector_store_bge_m3` y con el mismo modelo que usa el backend:

    la similitud coseno maxima alcanzada  vs  el umbral configurado (0,65)

y lo compara con la misma medida sobre preguntas que SI fundamentan, para no caer en el error de
bajar un umbral mirando solo los casos que fallan. Esa comparacion es la parte que importa: el
margen entre los dos grupos es lo que dice si el umbral se puede mover sin reabrir falsos
grounding, que es lo que costo tres fases cerrar.

SOLO LECTURA. No escribe en la base ni cambia ninguna configuracion.
"""

from __future__ import annotations

import csv
import json
import subprocess
import sys
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DATASET = REPO / "docs" / "testing" / "evaluation_dataset.csv"
OLLAMA = "http://localhost:11434/api/embed"
MODEL = "bge-m3:latest"
TABLE = "vector_store_bge_m3"
THRESHOLD = 0.65

# Los 9 falsos NO_ANSWER, estables desde la version anterior y reconfirmados en la ejecucion del 2026-11-23.
FALSE_NO_ANSWER = ["FT-050", "FT-073", "FT-077", "FT-090", "FT-199", "FT-200", "FT-207",
                   "FT-219", "FT-226"]
# Grupo de control: casos que fundamentan correctamente. Sin esto, cualquier conclusion sobre el
# umbral seria un sesgo de seleccion.
GROUNDED_CONTROL = ["FT-001", "FT-002", "FT-010", "FT-030", "FT-213", "FT-220", "FT-224"]


def embed(text: str) -> list[float]:
    body = json.dumps({"model": MODEL, "input": [text], "keep_alive": "60m"}).encode()
    req = urllib.request.Request(OLLAMA, data=body, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=600) as r:
        return json.load(r)["embeddings"][0]


def max_similarity(vector: list[float]) -> tuple[float, int]:
    """Devuelve (similitud maxima, numero de chunks por encima del umbral).

    Se excluyen los documentos sinteticos, igual que hace la recuperacion desde la FASE 34, para
    medir lo mismo que ve el pipeline y no otra cosa.
    """
    literal = "[" + ",".join(f"{x:.7f}" for x in vector) + "]"
    sql = f"""
        WITH s AS (
            SELECT 1 - (embedding <=> '{literal}'::vector) AS sim
            FROM {TABLE} v
            WHERE NOT EXISTS (SELECT 1 FROM excluded_document_versions x
                              WHERE x.document_version_id = (v.metadata->>'documentVersionId')::uuid)
        )
        SELECT round(max(sim)::numeric, 4), count(*) FILTER (WHERE sim >= {THRESHOLD}) FROM s;
    """
    r = subprocess.run(["docker", "exec", "-i", "insurance-ai-postgres", "psql",
                        "-U", "insurance_ai", "-d", "insurance_ai", "-v", "ON_ERROR_STOP=1",
                        "-tAF\t", "-c", sql], capture_output=True, text=True, encoding="utf-8")
    if r.returncode != 0:
        sys.exit(f"consulta fallo: {r.stderr.strip()[:300]}")
    best, above = r.stdout.strip().split("\t")
    return float(best), int(above)


def main() -> int:
    questions = {r["id"]: r["question"] for r in csv.DictReader(DATASET.open(encoding="utf-8"))}

    def measure(ids: list[str], label: str) -> list[float]:
        print(f"\n== {label} ==")
        print(f"  {'caso':8} {'sim_max':8} {'chunks>=0.65':13} veredicto")
        peaks = []
        for case_id in ids:
            question = questions.get(case_id)
            if not question:
                print(f"  {case_id:8} sin pregunta en el dataset")
                continue
            best, above = max_similarity(embed(question))
            peaks.append(best)
            verdict = "supera el umbral" if best >= THRESHOLD else f"LE FALTAN {THRESHOLD - best:.4f}"
            print(f"  {case_id:8} {best:<8.4f} {above:<13} {verdict}")
        return peaks

    failing = measure(FALSE_NO_ANSWER, f"Los 9 falsos NO_ANSWER (umbral semantico {THRESHOLD})")
    control = measure(GROUNDED_CONTROL, "Grupo de control: casos que SI fundamentan")

    print("\n== Lectura ==")
    if failing and control:
        print(f"  falsos NO_ANSWER : max={max(failing):.4f}  min={min(failing):.4f}")
        print(f"  control GROUNDED : max={max(control):.4f}  min={min(control):.4f}")
        gap = min(control) - max(failing)
        # Cuidado con la direccion de la conclusion. Un umbral ENTRE los dos grupos no "arregla"
        # los 9: los deja exactamente igual de fuera. Para que fundamentaran habria que bajar el
        # umbral por DEBAJO de su minimo, y eso es lo que hay que comparar con el grupo correcto.
        needed = min(failing)
        print(f"\n  Para que los 9 fundamentaran por similitud habria que bajar el umbral de"
              f" {THRESHOLD} a <= {needed:.4f}")
        print(f"  Eso son {min(control) - needed:.4f} por debajo del caso correcto mas debil"
              f" ({min(control):.4f}).")
        if gap > 0:
            print(f"  Los dos grupos estan SEPARADOS por {gap:.4f}, asi que el umbral actual los"
                  " distingue bien:")
            print("  estos casos no tienen un chunk semanticamente parecido, no es que el umbral")
            print("  este mal puesto. Bajarlo hasta alcanzarlos admitiria coincidencias mucho mas")
            print("  debiles en TODO el dataset, y los falsos grounding -hoy 0- son lo que costo")
            print("  tres fases cerrar. NO se recomienda tocar el umbral.")
        else:
            print(f"  Los dos grupos SE SOLAPAN en {-gap:.4f}: no hay ningun umbral que los separe.")
    print("\n  Nada de esto se ha aplicado. El camino prometedor NO es el umbral: ver el analisis")
    print("  de FT-090 en docs/rag/FASE_34_BENCHMARK_255_REAL_ES.md (tiene un chunk a 0.6778, por")
    print("  encima del umbral, y aun asi responde NO_ANSWER).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
