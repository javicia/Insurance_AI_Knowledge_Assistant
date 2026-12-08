"""Re-evaluates gemma4 now that the context fix freed ~7,4 GB (FASE 36).

WHY THIS IS A RE-EVALUATION
---------------------------
FASE 36 block 6 concluded that gemma4 "fails to load" and selected llama3.2:3b by elimination.
That conclusion was drawn with llama3.2:3b holding 10 GB - a 2,0 GB model inflated by a 65536
context nobody had chosen - which left too little for a 9,6 GB model. The stated cause (low
free memory) was real; the stated reason was not, and the difference matters because one is a
hardware limit and the other was a configuration default.

Reading the Ollama server log afterwards showed something block 6 never reported: gemma4 DID
load. It mapped 6879 MiB of tensors plus 1851 MiB of repacked weights at n_ctx 8192 and
generated at 6,2-8,0 tok/s. What actually happened is that the client gave up -
`[GIN] 500 | 4m57s | POST "/api/generate"` followed by `srv stop: cancel task` - during a cold
load. So the recorded verdict confused a client timeout with a load failure.

This script settles it on measurement. It is deliberately a DIAGNOSTIC, not a candidate
benchmark: the options are the cheapest that can still answer, because the question is whether
this host can run an 8B model at a usable latency at all, and that has to be answered before
anyone spends hours benchmarking quality.

  num_ctx 2048     the smallest window that fits a real RAG prompt (measured max 1205 tokens),
                   so the KV cache cost is near its floor
  num_predict 64   a deliberately tiny answer: this measures load and throughput, not quality
  think false      gemma4 declares the `thinking` capability. Left on, it emits reasoning
                   tokens before the answer, so a latency figure would mostly measure thinking
  temperature 0,1  the Modelfile ships temperature 1, top_k 64, top_p 0,95 - creative-writing
                   defaults, overridden for the same reason as on llama3.2:3b
  streaming        the only way to separate time-to-first-token from total time, and on a cold
                   8B load on CPU that gap is most of the wall clock

Nothing here is installed or downloaded: gemma4:latest is already present locally. llama3.2:3b
is unloaded first to give the measurement the memory it needs, and restored at the end.

USAGE
    python scripts/fase36_gemma4_diagnostic.py
"""

from __future__ import annotations

import json
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from fase36_ollama_inference_battery import (  # noqa: E402
    RESULTS_DIR, SYSTEM_PROMPT, SYSTEM_PROMPT_VERSION, QUESTION,
    ollama_ps, post, real_chunks, user_message,
)

CANDIDATE = "gemma4:latest"
INCUMBENT = "llama3.2:3b"
# Generous on purpose. The measured failure in block 6 was a client giving up at 4m57s during a
# cold load, and repeating that mistake would reproduce the wrong conclusion.
LOAD_TIMEOUT = 900


def free_ram_gb() -> float:
    proc = subprocess.run(
        ["powershell", "-NoProfile", "-Command",
         "(Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory/1MB"],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    try:
        return float(proc.stdout.strip().replace(",", "."))
    except ValueError:
        return -1.0


def unload(model: str) -> None:
    try:
        with post("/api/chat", {"model": model, "messages": [], "stream": False,
                                "keep_alive": 0}, stream=False) as resp:
            resp.read()
    except (urllib.error.URLError, TimeoutError, OSError):
        pass
    time.sleep(5)


def measure(model: str, messages: list[dict], options: dict, think: bool | None) -> dict:
    payload = {"model": model, "messages": messages, "stream": True,
               "keep_alive": "5m", "options": options}
    if think is not None:
        payload["think"] = think
    started = time.perf_counter()
    first_at = None
    text: list[str] = []
    thinking: list[str] = []
    result: dict = {"model": model, "options": options, "think": think}
    try:
        with post("/api/chat", payload, stream=True) as resp:
            for raw in resp:
                if not raw.strip():
                    continue
                event = json.loads(raw)
                message = event.get("message", {})
                piece = message.get("content", "")
                # Captured separately: if these are non-empty, the latency below is reasoning
                # time and a quality comparison against a non-thinking model is not like-for-like.
                reasoning = message.get("thinking") or ""
                if reasoning:
                    thinking.append(reasoning)
                if piece and first_at is None:
                    first_at = time.perf_counter()
                text.append(piece)
                if event.get("done"):
                    result["loadSeconds"] = event.get("load_duration", 0) / 1e9
                    result["promptEvalSeconds"] = event.get("prompt_eval_duration", 0) / 1e9
                    result["promptTokens"] = event.get("prompt_eval_count", 0)
                    result["evalTokens"] = event.get("eval_count", 0)
                    eval_s = max(event.get("eval_duration", 1) / 1e9, 1e-9)
                    result["tokensPerSecond"] = result["evalTokens"] / eval_s
                    result["doneReason"] = event.get("done_reason")
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        result["error"] = f"{type(e).__name__}: {e}"
        result["totalSeconds"] = time.perf_counter() - started
        return result
    result["totalSeconds"] = time.perf_counter() - started
    result["ttftSeconds"] = (first_at - started) if first_at else None
    result["answer"] = "".join(text).strip()
    result["thinkingChars"] = len("".join(thinking))
    result["loaded"] = ollama_ps()
    return result


def main() -> int:
    chunks = real_chunks()
    msg = user_message(QUESTION, chunks)
    messages = [{"role": "system", "content": SYSTEM_PROMPT},
                {"role": "user", "content": msg}]

    print(f"free RAM before: {free_ram_gb():.1f} GB")
    print(f"loaded now:\n{ollama_ps()}\n")
    print(f"unloading {INCUMBENT} to give the 8B candidate room...")
    unload(INCUMBENT)
    print(f"free RAM after unload: {free_ram_gb():.1f} GB\n")

    options = {"num_ctx": 2048, "num_predict": 64, "temperature": 0.1,
               "num_thread": 12, "num_batch": 128}
    print(f"-- {CANDIDATE}  options={options} think=False")
    print(f"   (cold load allowed up to {LOAD_TIMEOUT}s - block 6's verdict came from a client "
          "giving up at 4m57s)")
    gemma = measure(CANDIDATE, messages, options, think=False)
    if "error" in gemma:
        print(f"   FAILED after {gemma['totalSeconds']:.0f}s: {gemma['error']}")
    else:
        print(f"   load={gemma.get('loadSeconds', 0):.1f}s "
              f"ttft={gemma.get('ttftSeconds') or 0:.1f}s "
              f"total={gemma['totalSeconds']:.1f}s "
              f"gen={gemma.get('tokensPerSecond', 0):.2f} tok/s")
        print(f"   prompt_tokens={gemma.get('promptTokens')} "
              f"eval_tokens={gemma.get('evalTokens')} "
              f"thinking_chars={gemma.get('thinkingChars')} "
              f"done_reason={gemma.get('doneReason')}")
        print(f"   ollama ps:\n{gemma.get('loaded')}")
        print(f"   answer: {gemma.get('answer', '')[:300]}")
    print(f"\nfree RAM with the candidate resident: {free_ram_gb():.1f} GB")

    print(f"\nunloading {CANDIDATE} and restoring {INCUMBENT}...")
    unload(CANDIDATE)
    incumbent = measure(INCUMBENT, messages,
                        {"num_ctx": 4096, "num_predict": 64, "temperature": 0.1,
                         "num_thread": 12}, think=None)
    if "error" not in incumbent:
        print(f"   {INCUMBENT}: load={incumbent.get('loadSeconds', 0):.1f}s "
              f"ttft={incumbent.get('ttftSeconds') or 0:.1f}s "
              f"total={incumbent['totalSeconds']:.1f}s "
              f"gen={incumbent.get('tokensPerSecond', 0):.2f} tok/s")

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%M%SZ")
    RESULTS_DIR.mkdir(parents=True, exist_ok=True)
    out = RESULTS_DIR / f"{stamp}-gemma4-diagnostic.json"
    out.write_text(json.dumps({
        "measuredAt": stamp,
        "host": "i5-10500 6C/12T, 31.8 GB RAM, no GPU offload",
        "systemPromptVersion": SYSTEM_PROMPT_VERSION,
        "question": QUESTION,
        "purpose": "re-evaluate gemma4 after the num_ctx fix freed ~7,4 GB; block 6 recorded a "
                   "client timeout at 4m57s as a load failure",
        "candidate": gemma,
        "incumbent": incumbent,
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nwritten: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
