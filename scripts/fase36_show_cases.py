"""Prints selected dataset cases in full, for root-cause work (FASE 36).

A regression list gives ids; diagnosing one needs the question, the expected answer and the
acceptable documents. Kept as a script because the Git-bash shell on this host mangles inline
Python heredocs containing accented Spanish text.

USAGE
    python scripts/fase36_show_cases.py FT-036 FT-039 FT-223 FT-227
"""

from __future__ import annotations

import csv
import sys
from pathlib import Path

DATASET = Path(__file__).resolve().parent.parent / "docs" / "testing" / "evaluation_dataset.csv"


def main(ids: list[str]) -> int:
    rows = {r["id"]: r for r in csv.DictReader(DATASET.open(encoding="utf-8"))}
    missing = [i for i in ids if i not in rows]
    if missing:
        print(f"no existen en el dataset: {missing}")
    for case_id in ids:
        r = rows.get(case_id)
        if not r:
            continue
        print(f"== {case_id}  cat={r['category']}  dif={r['difficulty']}  "
              f"esperado={r['expected_grounding']}")
        print(f"   docs aceptables: {r['expected_document']}")
        print(f"   PREGUNTA : {r['question']}")
        print(f"   ESPERADO : {r['expected_answer']}")
        print()
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:] or ["FT-036", "FT-039", "FT-223", "FT-227"]))
