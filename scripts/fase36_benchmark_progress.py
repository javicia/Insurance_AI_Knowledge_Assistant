"""Reports progress and pace of the running 255-case quality benchmark (FASE 36).

The harness writes each case to a `.jsonl` journal as soon as it is measured, so progress can
be read without touching the run. This exists because the brief forbids ending the phase while
the authoritative benchmark is still executing, which means the run has to be monitored for
hours - and because the first estimate of its duration was wrong by a factor of four, taken
from wall-clock elapsed time rather than from the recorded per-case latencies.

USAGE
    python scripts/fase36_benchmark_progress.py
    python scripts/fase36_benchmark_progress.py --journal <path>
"""

from __future__ import annotations

import argparse
import json
import statistics
from datetime import datetime, timedelta, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"
TOTAL_CASES = 255


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--journal", type=Path, default=None)
    args = ap.parse_args()

    journal = args.journal or max(RESULTS.glob("*-quality-cases.jsonl"),
                                 key=lambda p: p.stat().st_mtime)
    rows = [json.loads(line) for line in journal.open(encoding="utf-8") if line.strip()]
    if not rows:
        print(f"{journal.name}: no cases yet")
        return 0

    latencies = [r["_latency_ms"] / 1000 for r in rows if r.get("_latency_ms")]
    done = len(rows)
    correct = sum(1 for r in rows if r.get("correct"))
    grounded = sum(1 for r in rows if r.get("answer_mode") == "DOCUMENT_GROUNDED")
    no_answer = sum(1 for r in rows if r.get("answer_mode") == "NO_ANSWER")
    blocked = sum(1 for r in rows if r.get("answer_mode") == "BLOCKED")

    # Started from the journal name, which is the run's own UTC stamp.
    stamp = journal.name.split("-quality")[0]
    started = datetime.strptime(stamp, "%Y-%m-%dT%H%M%SZ").replace(tzinfo=timezone.utc)
    elapsed = (datetime.now(timezone.utc) - started).total_seconds()

    print(f"journal: {journal.name}")
    print(f"progress: {done}/{TOTAL_CASES} ({done / TOTAL_CASES:.1%})")
    print(f"accuracy so far: {correct}/{done} = {correct / done:.4f}")
    print(f"modes: GROUNDED={grounded} NO_ANSWER={no_answer} BLOCKED={blocked}")
    if latencies:
        print(f"request latency: p50={statistics.median(latencies):.1f}s "
              f"min={min(latencies):.1f}s max={max(latencies):.1f}s "
              f"sum={sum(latencies) / 60:.1f} min")
    print(f"wall clock elapsed: {elapsed / 60:.1f} min "
          f"({elapsed / done:.0f}s per case including all overhead)")
    # The gap between the two is the harness's own cost - token fetches, journal writes and the
    # rate-limit window - and is worth seeing separately from inference time.
    if latencies:
        overhead = elapsed - sum(latencies)
        print(f"non-request overhead: {overhead / 60:.1f} min "
              f"({overhead / done:.0f}s per case)")

    remaining = TOTAL_CASES - done
    eta = datetime.now(timezone.utc) + timedelta(seconds=remaining * (elapsed / done))
    print(f"remaining: {remaining} cases, ETA {eta.strftime('%H:%M')} UTC "
          f"(~{remaining * (elapsed / done) / 3600:.1f} h)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
