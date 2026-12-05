#!/usr/bin/env python3
"""FASE 34 (F33-008) - Mide el efecto de la exclusion logica sobre los casos que la sufrian.

    python scripts/fase34_bench_exclusion_effect.py [N]

Compara, contra el BORDE REAL (:8000), los casos que en la ejecucion anterior de 255 perdieron su
documento esperado del top-8 mientras habia duplicados `bench-*` dentro. Para cada uno informa:

    citas bench antes -> despues        (debe ser N -> 0)
    documento esperado en el top-8      (debe pasar de NO a SI en la mayoria)

No reescribe el CSV de la ejecucion anterior ni toca el dataset: lee el "antes" del ultimo
`*quality-cases.csv` y pregunta de nuevo para obtener el "despues".
"""

from __future__ import annotations

import csv
import json
import sys
import time
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"
DATASET = REPO / "docs" / "testing" / "evaluation_dataset.csv"
BASE = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai/protocol/openid-connect/token"


def token() -> str:
    body = urllib.parse.urlencode({
        "grant_type": "password", "client_id": "insurance-ai-e2e-test",
        "client_secret": "e2e-test-dev-secret-never-used-in-production",
        "username": "alice.user", "password": "alice-password"}).encode()
    req = urllib.request.Request(KEYCLOAK, data=body,
                                 headers={"Content-Type": "application/x-www-form-urlencoded"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)["access_token"]


def ask(question: str) -> tuple[dict, float]:
    req = urllib.request.Request(f"{BASE}/api/chat",
                                 data=json.dumps({"question": question}).encode(),
                                 headers={"Authorization": f"Bearer {token()}",
                                          "Content-Type": "application/json"})
    t0 = time.perf_counter()
    with urllib.request.urlopen(req, timeout=300) as r:
        return json.load(r), time.perf_counter() - t0


def slug(name: str) -> str:
    """El CSV guarda slugs ('terceros-ampliado'); la API devuelve nombres ('Terceros Ampliado')."""
    return name.strip().lower().replace(" ", "-")


def main() -> int:
    limit = int(sys.argv[1]) if len(sys.argv) > 1 else 10

    before_csv = sorted(RESULTS.glob("*quality-cases.csv"))[-1]
    before = {r["id"]: r for r in csv.DictReader(before_csv.open(encoding="utf-8"))}
    questions = {r["id"]: r["question"] for r in csv.DictReader(DATASET.open(encoding="utf-8"))}

    displaced = [r for r in before.values()
                 if r["actual_grounding"] == "GROUNDED"
                 and r["expected_document"]
                 and not r["expected_document_rank"]
                 and "bench-" in r["retrieved_documents"]]
    print(f"==> antes: {before_csv.name}")
    print(f"==> casos que perdian el documento esperado por culpa de duplicados: {len(displaced)}")
    print(f"==> se comprueban los primeros {min(limit, len(displaced))}\n")

    recovered = bench_before = bench_after = 0
    for row in displaced[:limit]:
        case_id = row["id"]
        question = questions.get(case_id)
        if not question:
            print(f"  {case_id}: sin pregunta en el dataset, se omite")
            continue
        expected = {slug(d) for d in row["expected_document"].split(";") if d}
        n_bench_before = sum(1 for d in row["retrieved_documents"].split("|") if d.startswith("bench-"))

        body, elapsed = ask(question)
        docs_after = [slug(s["document"]) for s in body.get("sources", [])]
        n_bench_after = sum(1 for d in docs_after if d.startswith("bench-"))
        hit = bool(expected & set(docs_after))

        bench_before += n_bench_before
        bench_after += n_bench_after
        recovered += 1 if hit else 0
        print(f"  {case_id}: bench {n_bench_before} -> {n_bench_after} | "
              f"doc esperado en top-8: NO -> {'SI' if hit else 'NO'} | "
              f"modo={body.get('answerMode')} {elapsed:.0f}s")

    checked = min(limit, len(displaced))
    print(f"\n== Resumen sobre {checked} casos ==")
    print(f"  huecos de cita `bench-*`      : {bench_before} -> {bench_after}")
    print(f"  recuperan el doc esperado      : {recovered}/{checked}")
    if bench_after:
        print("  ATENCION: siguen apareciendo duplicados sinteticos; la exclusion no esta completa")
    return 0 if bench_after == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
