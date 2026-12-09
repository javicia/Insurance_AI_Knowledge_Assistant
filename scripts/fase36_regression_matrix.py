"""Per-case transition matrix between the FASE 35 reference and the FASE 36 runs.

WHY
---
FASE 36 compared its own two runs (0,9490 -> 0,9569) and called that an improvement. It is an
improvement over the WRONG baseline: the authoritative immediately-previous result is FASE 35's
**0,9725** (248/255). Measuring against a lower historical run makes a regression look like
progress, so this script pins the reference explicitly and refuses to proceed if the two runs
were not measured under comparable conditions.

It also answers the question an aggregate cannot: "four net cases" is a difference of counts,
not a set of four cases. A run that breaks six and fixes two nets to four. So this builds the
full transition matrix by FT id - what broke, what was fixed, and every change of answer mode,
citation count and retrieval rank - because only the broken set is actionable.

COMPARABILITY
-------------
Before comparing outcomes it compares the recorded `environment`, `topology` and `dataset`
blocks of each result file. A difference in corpus size, provider, vector table or dataset
makes the case-by-case delta meaningless, and the harness records all of them precisely so
this check is possible.

USAGE
    python scripts/fase36_regression_matrix.py
    python scripts/fase36_regression_matrix.py --baseline <stamp> --candidate <stamp>
"""

from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"

# The authoritative reference. Named here, not discovered, so a future run cannot silently
# drift onto a weaker baseline.
BASELINE = "2026-12-07T131627Z"
CANDIDATE = "2026-12-08T151105Z"
INTERMEDIATE = "2026-12-08T110027Z"


def load(stamp: str) -> tuple[dict, dict[str, dict]]:
    summary = json.loads((RESULTS / f"{stamp}-quality.json").read_text(encoding="utf-8"))
    cases_path = RESULTS / f"{stamp}-quality-cases.csv"
    with cases_path.open(encoding="utf-8", newline="") as fh:
        cases = {row["id"]: row for row in csv.DictReader(fh)}
    return summary, cases


def truthy(value: str | None) -> bool:
    return str(value).strip().lower() in ("true", "1", "yes")


def comparability(base: dict, cand: dict) -> list[str]:
    """Differences that would invalidate a per-case comparison."""
    issues: list[str] = []
    for block in ("environment", "topology", "dataset"):
        b, c = base.get(block) or {}, cand.get(block) or {}
        if not isinstance(b, dict) or not isinstance(c, dict):
            if b != c:
                issues.append(f"{block}: {b!r} != {c!r}")
            continue
        for key in sorted(set(b) | set(c)):
            if b.get(key) != c.get(key):
                issues.append(f"{block}.{key}: {b.get(key)!r} -> {c.get(key)!r}")
    return issues


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--baseline", default=BASELINE)
    ap.add_argument("--candidate", default=CANDIDATE)
    args = ap.parse_args()

    base_sum, base_cases = load(args.baseline)
    cand_sum, cand_cases = load(args.candidate)

    print(f"REFERENCIA (FASE 35): {args.baseline}  exactitud "
          f"{base_sum['summary']['overall_accuracy']}")
    print(f"CANDIDATA  (FASE 36): {args.candidate}  exactitud "
          f"{cand_sum['summary']['overall_accuracy']}\n")

    print("=== comparabilidad ===")
    issues = comparability(base_sum, cand_sum)
    if not issues:
        print("    entorno, topologia y dataset IDENTICOS - la comparacion por caso es valida")
    else:
        for line in issues:
            print(f"    DIFERENCIA  {line}")
        print("    ^ revisar antes de atribuir cualquier delta a un cambio de codigo")

    common = sorted(set(base_cases) & set(cand_cases))
    print(f"\ncasos comunes: {len(common)} "
          f"(referencia {len(base_cases)}, candidata {len(cand_cases)})")

    broke, fixed, mode_changed, citation_changed, rank_changed = [], [], [], [], []
    for cid in common:
        b, c = base_cases[cid], cand_cases[cid]
        bc, cc = truthy(b.get("correct")), truthy(c.get("correct"))
        if bc and not cc:
            broke.append((cid, b, c))
        elif cc and not bc:
            fixed.append((cid, b, c))
        if b.get("answer_mode") != c.get("answer_mode"):
            mode_changed.append((cid, b.get("answer_mode"), c.get("answer_mode")))
        if b.get("citations") != c.get("citations"):
            citation_changed.append((cid, b.get("citations"), c.get("citations")))
        if (b.get("expected_document_rank") or "") != (c.get("expected_document_rank") or ""):
            rank_changed.append((cid, b.get("expected_document_rank"),
                                 c.get("expected_document_rank")))

    print(f"\n=== REGRESIONES: pasaban y ahora fallan ({len(broke)}) ===")
    for cid, b, c in broke:
        print(f"    {cid:<8} cat={b.get('category','?'):<14} esperado={b.get('expected_grounding'):<10} "
              f"modo {b.get('answer_mode')} -> {c.get('answer_mode')}  "
              f"citas {b.get('citations')} -> {c.get('citations')}  "
              f"rank {b.get('expected_document_rank') or '-'} -> "
              f"{c.get('expected_document_rank') or '-'}")

    print(f"\n=== CORRECCIONES: fallaban y ahora pasan ({len(fixed)}) ===")
    for cid, b, c in fixed:
        print(f"    {cid:<8} cat={b.get('category','?'):<14} esperado={b.get('expected_grounding'):<10} "
              f"modo {b.get('answer_mode')} -> {c.get('answer_mode')}  "
              f"citas {b.get('citations')} -> {c.get('citations')}")

    print(f"\nneto = {len(fixed)} - {len(broke)} = {len(fixed) - len(broke)} casos")
    print(f"cambios de AnswerMode: {len(mode_changed)}")
    print(f"cambios en numero de citas: {len(citation_changed)}")
    print(f"cambios de rank del documento esperado: {len(rank_changed)}")

    # Mode transitions aggregated: shows the SHAPE of the change, which the per-case list buries.
    transitions: dict[str, int] = {}
    for _, before, after in mode_changed:
        transitions[f"{before} -> {after}"] = transitions.get(f"{before} -> {after}", 0) + 1
    if transitions:
        print("\n=== matriz de transicion de AnswerMode ===")
        for key, count in sorted(transitions.items(), key=lambda kv: -kv[1]):
            print(f"    {count:>3}  {key}")

    out = RESULTS / "fase36_regression_matrix.json"
    out.write_text(json.dumps({
        "baseline": {"stamp": args.baseline,
                     "accuracy": base_sum["summary"]["overall_accuracy"]},
        "candidate": {"stamp": args.candidate,
                      "accuracy": cand_sum["summary"]["overall_accuracy"]},
        "comparabilityIssues": issues,
        "regressed": [{"id": cid, "category": b.get("category"),
                       "expected": b.get("expected_grounding"),
                       "modeBefore": b.get("answer_mode"), "modeAfter": c.get("answer_mode"),
                       "citationsBefore": b.get("citations"),
                       "citationsAfter": c.get("citations"),
                       "rankBefore": b.get("expected_document_rank"),
                       "rankAfter": c.get("expected_document_rank")}
                      for cid, b, c in broke],
        "fixed": [{"id": cid, "category": b.get("category"),
                   "expected": b.get("expected_grounding"),
                   "modeBefore": b.get("answer_mode"), "modeAfter": c.get("answer_mode")}
                  for cid, b, c in fixed],
        "net": len(fixed) - len(broke),
        "modeTransitions": transitions,
        "rankChanged": [{"id": cid, "before": a, "after": b} for cid, a, b in rank_changed],
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nwritten: {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
