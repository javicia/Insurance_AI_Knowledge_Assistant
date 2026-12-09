"""Compares the three authoritative 255-case runs and names the remaining failures (FASE 36).

Reads the harness's own `-quality.json` summaries rather than recomputing anything, so the
numbers here are the ones the harness reported and cannot drift from them.

A warning about one figure in particular: the per-case progress monitor counts answer MODES
(how many responses were `DOCUMENT_GROUNDED` across all 255 cases, including `DEPENDS` cases
that were legitimately answered). That is NOT the harness's `GROUNDED` accuracy, which is
"of the 153 cases whose expected outcome is GROUNDED, how many were answered groundedly with
at least one citation". The two differ by about thirty and only the second is comparable
across runs.

USAGE
    python scripts/fase36_benchmark_compare.py
"""

from __future__ import annotations

import csv
import json
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"

RUNS = [
    ("FASE 35 (baseline)", "2026-12-07T131627Z-quality.json"),
    ("FASE 36 pre-optimizacion", "2026-12-08T110027Z-quality.json"),
    ("FASE 36 post-optimizacion", "2026-12-08T151105Z-quality.json"),
    ("FASE 36 operand grounding", "2026-12-09T093239Z-quality.json"),
]


def get(d: dict, *path, default=None):
    for key in path:
        if not isinstance(d, dict):
            return default
        d = d.get(key, {})
    return d if d != {} else default


def main() -> int:
    loaded = []
    for label, name in RUNS:
        path = RESULTS / name
        if not path.exists():
            print(f"(ausente: {name})")
            continue
        loaded.append((label, json.loads(path.read_text(encoding="utf-8")), path))

    rows = []
    for label, data, _ in loaded:
        s = data.get("summary") or {}
        rows.append({
            "label": label,
            "accuracy": s.get("overall_accuracy"),
            "grounded": get(s, "by_expected_behaviour", "GROUNDED", "accuracy"),
            "grounded_n": f"{get(s, 'by_expected_behaviour', 'GROUNDED', 'correct', default='?')}"
                          f"/{get(s, 'by_expected_behaviour', 'GROUNDED', 'cases', default='?')}",
            "mrr": get(s, "retrieval", "mrr"),
            "r8": get(s, "retrieval", "recall_at_8"),
            "false_grounding": get(s, "error_directions", "false_grounding_rate"),
            "failed_requests": data.get("requests_failed"),
        })

    header = (f"{'run':<28} {'exactitud':>10} {'GROUNDED':>10} {'n':>9} {'MRR':>7} "
              f"{'Recall@8':>9} {'falsos gr.':>11} {'req.fall.':>10}")
    print(header)
    print("-" * len(header))

    def f(v, nd=4):
        return f"{v:.{nd}f}" if isinstance(v, (int, float)) else "n/a"

    for r in rows:
        failed = r["failed_requests"]
        failed_text = str(len(failed)) if isinstance(failed, list) else str(failed)
        print(f"{r['label']:<28} {f(r['accuracy']):>10} {f(r['grounded']):>10} "
              f"{r['grounded_n']:>9} {f(r['mrr']):>7} {f(r['r8']):>9} "
              f"{f(r['false_grounding']):>11} {failed_text:>10}")

    if len(rows) >= 2:
        prev, last = rows[-2], rows[-1]
        print(f"\ndelta frente a «{prev['label']}»:")
        for key, name in [("accuracy", "exactitud"), ("grounded", "GROUNDED"),
                          ("mrr", "MRR"), ("r8", "Recall@8")]:
            a, b = prev[key], last[key]
            if isinstance(a, (int, float)) and isinstance(b, (int, float)):
                print(f"    {name:<10} {a:.4f} -> {b:.4f}  ({b - a:+.4f})")

    # The cases still failing, named, so they are a work list and not a percentage.
    latest_csv = RESULTS / RUNS[-1][1].replace("-quality.json", "-quality-cases.csv")
    if latest_csv.exists():
        with latest_csv.open(encoding="utf-8", newline="") as fh:
            cases = list(csv.DictReader(fh))
        bad = [c for c in cases if c.get("correct", "").strip().lower() in ("false", "0", "")]
        print(f"\ncasos incorrectos en la ultima ejecucion: {len(bad)}")
        for c in bad:
            print(f"    {c['id']:<8} esperado={c['expected_grounding']:<10} "
                  f"modo={c['answer_mode']:<20} citas={c['citations']:<2} "
                  f"cat={c['category']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
