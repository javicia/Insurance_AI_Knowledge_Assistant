#!/usr/bin/env python3
"""FASE 34 - Analiza el CSV por caso de una ejecucion de run_quality.py.

    python scripts/fase34_analyze_benchmark.py                      # ultima ejecucion
    python scripts/fase34_analyze_benchmark.py <fichero-cases.csv>  # una concreta

Responde tres preguntas que el resumen agregado no responde:
  1. Integridad: 255 casos unicos, sin omitidos ni duplicados.
  2. Que casos concretos fallan, y en que direccion (falso grounding vs falso NO_ANSWER).
  3. Cuanto del top-8 se lo comen los documentos sinteticos `bench-*` (F33-008), que es la
     hipotesis para la caida de MRR y Recall@8 frente a la FASE 32.
"""

from __future__ import annotations

import csv
import glob
import sys
from collections import Counter
from pathlib import Path

RESULTS = Path(__file__).resolve().parent.parent / "benchmarks" / "results"


def latest_cases_csv() -> Path:
    matches = sorted(RESULTS.glob("*quality-cases.csv"))
    if not matches:
        sys.exit("no hay ficheros *quality-cases.csv en benchmarks/results")
    return matches[-1]


def main() -> int:
    path = Path(sys.argv[1]) if len(sys.argv) > 1 else latest_cases_csv()
    rows = list(csv.DictReader(path.open(encoding="utf-8")))
    print(f"==> {path.name}\n")

    # --- 1. Integridad -------------------------------------------------------
    ids = [r["id"] for r in rows]
    dupes = [i for i, c in Counter(ids).items() if c > 1]
    print("== Integridad ==")
    print(f"  filas            : {len(rows)}")
    print(f"  ids unicos       : {len(set(ids))}")
    print(f"  duplicados       : {dupes or 'ninguno'}")
    expected_ids = {f"FT-{n:03d}" for n in range(1, 256)}
    missing = sorted(expected_ids - set(ids))
    print(f"  omitidos         : {missing or 'ninguno'}")
    print(f"  sin answer_mode  : {sum(1 for r in rows if not r['answer_mode'])}")

    # --- 2. Fallos por direccion --------------------------------------------
    print("\n== Casos incorrectos, por direccion del error ==")
    wrong = [r for r in rows if r["correct"] != "True"]
    false_grounding = [r for r in wrong if r["actual_grounding"] == "GROUNDED"
                       and r["expected_grounding"] != "GROUNDED"]
    false_no_answer = [r for r in wrong if r["expected_grounding"] == "GROUNDED"
                       and r["actual_grounding"] != "GROUNDED"]
    otros = [r for r in wrong if r not in false_grounding and r not in false_no_answer]

    print(f"  incorrectos totales : {len(wrong)}")
    print(f"  FALSOS GROUNDING    : {len(false_grounding)}  <- los peligrosos")
    for r in false_grounding:
        print(f"      {r['id']} [{r['category']}] esperado={r['expected_grounding']}"
              f" citas={r['citations']}")
    print(f"  FALSOS NO_ANSWER    : {len(false_no_answer)}")
    for r in false_no_answer:
        print(f"      {r['id']} [{r['category']}/{r['difficulty']}]"
              f" modo={r['answer_mode']} doc_esperado={r['expected_document']}")
    if otros:
        print(f"  otros               : {len(otros)}")
        for r in otros:
            print(f"      {r['id']} esperado={r['expected_grounding']}"
                  f" obtenido={r['actual_grounding']} modo={r['answer_mode']}")

    # --- 3. Contaminacion `bench-*` en el top-8 -----------------------------
    print("\n== F33-008: cuanto top-8 ocupan los documentos sinteticos ==")
    grounded = [r for r in rows if r["actual_grounding"] == "GROUNDED"]
    total_slots = 0
    bench_slots = 0
    affected = 0
    displaced = []  # grounded, doc esperado conocido, fuera del top-8, con bench dentro
    for r in grounded:
        docs = [d for d in r["retrieved_documents"].split("|") if d]
        total_slots += len(docs)
        n_bench = sum(1 for d in docs if d.startswith("bench-"))
        bench_slots += n_bench
        if n_bench:
            affected += 1
        if n_bench and r["expected_document"] and not r["expected_document_rank"]:
            displaced.append((r["id"], n_bench, r["expected_document"]))

    print(f"  respuestas GROUNDED                  : {len(grounded)}")
    print(f"  huecos de cita totales               : {total_slots}")
    print(f"  huecos ocupados por `bench-*`        : {bench_slots}"
          f"  ({bench_slots / total_slots * 100:.1f} %)")
    print(f"  respuestas con al menos una `bench-*`: {affected}"
          f"  ({affected / len(grounded) * 100:.1f} %)")
    print(f"  casos donde el doc esperado NO entra en el top-8 habiendo `bench-*` dentro:"
          f" {len(displaced)}")
    for case_id, n, doc in displaced[:15]:
        print(f"      {case_id}: {n} huecos bench, se esperaba '{doc}'")
    if len(displaced) > 15:
        print(f"      ... y {len(displaced) - 15} mas")

    print("\n  Lectura: cada hueco `bench-*` es una cita duplicada sintetica que desplaza"
          "\n  evidencia legitima del top-8, que es exactamente lo que miden MRR y Recall@8.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
