"""Decides num_thread for this host by measurement, not by the usual rule of thumb (FASE 36).

WHY A SECOND, NARROWER SCRIPT
-----------------------------
fase36_ollama_inference_battery.py compared nine configurations and its throughput column
disagreed with the assumption this project had been about to ship. The reasoning was the
standard one: llama.cpp is memory-bandwidth bound, hyperthread siblings share an execution
unit, so threads = physical cores (6 on this i5-10500) should beat 12. The battery measured
7,70 tok/s at 12 threads against 5,85 at 6.

That battery cannot settle it, and saying why matters more than the numbers:

  1. It forces an unload before each configuration - mandatory, because num_ctx and num_thread
     shape the runner and are only applied on load - so the FIRST request of every
     configuration pays the cold load. The battery reported that request's TTFT, which is why
     `baseline` came out with a TTFT (145 s) larger than its own total (133 s). That column
     measured model loading, not prompt processing.
  2. It let the model choose its own answer length, so each configuration generated a different
     number of tokens (227-381). Total wall time across different amounts of work is not a
     comparison.
  3. One sample per configuration on a host also running twelve containers is inside the noise.

So this script fixes all three: it discards a warm-up request, pins temperature to 0 with a
fixed seed so every run generates the SAME answer (and therefore the same token count), and
repeats enough times to report a spread rather than a point. It varies one option only.

USAGE
    python scripts/fase36_ollama_thread_ab.py
    python scripts/fase36_ollama_thread_ab.py --threads 4 6 8 12 --repeats 4
"""

from __future__ import annotations

import argparse
import json
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from fase36_ollama_inference_battery import (  # noqa: E402
    MODEL, RESULTS_DIR, SYSTEM_PROMPT, SYSTEM_PROMPT_VERSION, QUESTION,
    ollama_ps, post, real_chunks, unload, user_message,
)


def run(messages: list[dict], threads: int, repeats: int) -> dict:
    """Measures one thread count: one warm-up discarded, then `repeats` timed requests."""
    options = {
        "num_ctx": 4096, "num_predict": 512, "top_k": 40, "top_p": 0.9,
        "num_thread": threads,
        # Greedy with a fixed seed: the point is to make every request produce an identical
        # answer, so differences in wall time are the thread count and not a longer answer.
        "temperature": 0.0, "seed": 42,
    }
    unload()
    samples: list[dict] = []
    for attempt in range(repeats + 1):
        payload = {"model": MODEL, "messages": messages, "stream": True,
                   "keep_alive": "60m", "options": options}
        started = time.perf_counter()
        first_at = None
        text: list[str] = []
        eval_tokens = prompt_tokens = 0
        tok_s = 0.0
        prompt_eval_s = 0.0
        try:
            with post("/api/chat", payload, stream=True) as resp:
                for raw in resp:
                    if not raw.strip():
                        continue
                    event = json.loads(raw)
                    piece = event.get("message", {}).get("content", "")
                    if piece and first_at is None:
                        first_at = time.perf_counter()
                    text.append(piece)
                    if event.get("done"):
                        eval_tokens = event.get("eval_count", 0)
                        prompt_tokens = event.get("prompt_eval_count", 0)
                        tok_s = eval_tokens / max(event.get("eval_duration", 1) / 1e9, 1e-9)
                        prompt_eval_s = event.get("prompt_eval_duration", 0) / 1e9
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            return {"threads": threads, "error": f"{type(e).__name__}: {e}"}
        total = time.perf_counter() - started
        record = {
            "attempt": attempt, "warmup": attempt == 0, "totalSeconds": total,
            "ttftSeconds": (first_at - started) if first_at else None,
            "promptEvalSeconds": prompt_eval_s, "promptTokens": prompt_tokens,
            "evalTokens": eval_tokens, "tokensPerSecond": tok_s,
            "answerChars": len("".join(text).strip()),
        }
        samples.append(record)
        tag = "warm-up (discarded)" if attempt == 0 else f"run {attempt}"
        print(f"   {tag}: total={total:6.1f}s ttft={record['ttftSeconds'] or 0:6.1f}s "
              f"prompt_eval={prompt_eval_s:5.1f}s gen={tok_s:5.2f} tok/s "
              f"eval_tokens={eval_tokens}")

    timed = [s for s in samples if not s["warmup"]]
    lengths = {s["evalTokens"] for s in timed}
    return {
        "threads": threads,
        "loaded": ollama_ps(),
        "samples": samples,
        "medianTokensPerSecond": statistics.median(s["tokensPerSecond"] for s in timed),
        "medianTotalSeconds": statistics.median(s["totalSeconds"] for s in timed),
        "medianPromptEvalSeconds": statistics.median(s["promptEvalSeconds"] for s in timed),
        "medianTtftSeconds": statistics.median(s["ttftSeconds"] or 0 for s in timed),
        # If the seed did not make the answers identical, the wall-time comparison is weaker and
        # the reader has to know. Reported rather than assumed away.
        "deterministicLength": len(lengths) == 1,
        "evalTokenCounts": sorted(lengths),
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--threads", type=int, nargs="+", default=[6, 12])
    ap.add_argument("--repeats", type=int, default=3)
    args = ap.parse_args()

    chunks = real_chunks()
    msg = user_message(QUESTION, chunks)
    messages = [{"role": "system", "content": SYSTEM_PROMPT},
                {"role": "user", "content": msg}]
    print(f"prompt: {len(SYSTEM_PROMPT) + len(msg)} chars from {len(chunks)} real chunks")
    print(f"i5-10500: 6 physical cores, 12 logical, no GPU offload\n")

    results = []
    for threads in args.threads:
        print(f"-- num_thread={threads}")
        r = run(messages, threads, args.repeats)
        results.append(r)
        if "error" in r:
            print(f"   FAILED {r['error']}\n")
            continue
        print(f"   => median {r['medianTokensPerSecond']:.2f} tok/s, "
              f"prompt_eval {r['medianPromptEvalSeconds']:.1f}s, "
              f"total {r['medianTotalSeconds']:.1f}s, "
              f"identical answers={r['deterministicLength']}\n")

    ok = [r for r in results if "error" not in r]
    if ok:
        print("================ summary ================")
        print(f"{'threads':>8} {'tok/s':>8} {'prompt_eval':>12} {'total':>8} {'same answer':>12}")
        for r in ok:
            print(f"{r['threads']:>8} {r['medianTokensPerSecond']:>8.2f} "
                  f"{r['medianPromptEvalSeconds']:>11.1f}s {r['medianTotalSeconds']:>7.1f}s "
                  f"{str(r['deterministicLength']):>12}")
        best = max(ok, key=lambda r: r["medianTokensPerSecond"])
        margin = best["medianTokensPerSecond"] / min(
            r["medianTokensPerSecond"] for r in ok)
        print(f"\nfastest: num_thread={best['threads']} "
              f"({best['medianTokensPerSecond']:.2f} tok/s, "
              f"{(margin - 1) * 100:.1f}% over the slowest)")

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%M%SZ")
    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    out = RESULTS_DIR / f"{stamp}-ollama-thread-ab.json"
    out.write_text(json.dumps({
        "measuredAt": stamp, "model": MODEL,
        "host": "i5-10500 6C/12T, 31.8 GB RAM, no GPU offload",
        "systemPromptVersion": SYSTEM_PROMPT_VERSION,
        "fixedOptions": {"num_ctx": 4096, "num_predict": 512, "temperature": 0.0,
                         "seed": 42, "top_k": 40, "top_p": 0.9},
        "repeatsPerThreadCount": args.repeats,
        "warmupDiscarded": True,
        "results": results,
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nwritten: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
