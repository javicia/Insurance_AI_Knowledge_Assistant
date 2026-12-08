"""Proves the FASE 36 inference options reach the real Ollama runtime (FASE 36).

Setting a property and declaring it applied are different things, and this project has already
paid for that distinction: an earlier revision of docker-compose.yml set OLLAMA_KEEP_ALIVE,
which configures the Ollama *server* and therefore did nothing at all for a containerised
client. A misspelt Spring property fails the same silent way - the binder ignores what it does
not recognise, and the model keeps running on Ollama's own defaults while the YAML reads as
tuned.

So this script does not inspect configuration. It sends a real question through the real edge
(WAF -> gateway -> backend -> Ollama) and then reads back what Ollama ACTUALLY allocated, from
`ollama ps` and from the server's own log. If num_ctx did not arrive, the context stays at the
auto-fitted 65536 and this script says so.

USAGE
    python scripts/fase36_ollama_effective_options_probe.py
    python scripts/fase36_ollama_effective_options_probe.py --expect-ctx 8192
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"
OLLAMA_LOG = Path(os.environ.get("LOCALAPPDATA", "")) / "Ollama" / "server.log"

QUESTION = ("Con una franquicia de 600 € y un daño peritado de 5.000 €, "
            "¿cuál es la indemnización que me corresponde?")


def token() -> str:
    body = urllib.parse.urlencode({
        "grant_type": "password", "client_id": "insurance-ai-e2e-test",
        "client_secret": "e2e-test-dev-secret-never-used-in-production",
        "username": "alice.user", "password": "alice-password",
    }).encode()
    req = urllib.request.Request(f"{KEYCLOAK}/protocol/openid-connect/token", data=body)
    req.add_header("Content-Type", "application/x-www-form-urlencoded")
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.load(resp)["access_token"]


def ask(bearer: str) -> tuple[int, dict, float]:
    payload = json.dumps({"question": QUESTION}, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(f"{WAF}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {bearer}",
        # charset stated explicitly: the question carries '€' and '¿', and a shell that
        # re-encodes them in the console codepage produces a 400 that looks like a product bug.
        "Content-Type": "application/json; charset=utf-8",
    })
    started = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=300) as resp:
            return resp.status, json.load(resp), time.perf_counter() - started
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:500]
        return e.code, {"error": detail}, time.perf_counter() - started


def ollama_ps() -> str:
    proc = subprocess.run(["ollama", "ps"], capture_output=True, text=True,
                          encoding="utf-8", errors="replace")
    return proc.stdout.strip()


def log_contexts(since_line: int) -> list[str]:
    """The authoritative read: llama.cpp prints the context it built, per load."""
    if not OLLAMA_LOG.exists():
        return [f"(Ollama log not found at {OLLAMA_LOG})"]
    with OLLAMA_LOG.open("r", encoding="utf-8", errors="replace") as fh:
        lines = fh.readlines()[since_line:]
    keep = re.compile(r"(llama_context: n_ctx\s+=|n_ctx_slot = \d+, kv_unified|"
                      r"llama_kv_cache: size =|new prompt, n_ctx_slot)")
    return [ln.rstrip() for ln in lines if keep.search(ln)]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--expect-ctx", type=int, default=4096)
    args = ap.parse_args()

    before = 0
    if OLLAMA_LOG.exists():
        with OLLAMA_LOG.open("r", encoding="utf-8", errors="replace") as fh:
            before = len(fh.readlines())

    print(f"ollama ps BEFORE the request:\n{ollama_ps()}\n")
    print(f"asking through {WAF} (real WAF -> gateway -> backend -> Ollama)...")
    status, body, elapsed = ask(token())
    print(f"HTTP {status} in {elapsed:.1f}s")
    if status != 200:
        print(f"body: {body}")
        return 1

    mode = body.get("answerMode")
    sources = body.get("sources") or []
    answer = (body.get("answer") or "").strip()
    print(f"answerMode={mode} citations={len(sources)} answerChars={len(answer)}")
    print(f"answer: {answer[:600]}\n")

    print(f"ollama ps AFTER the request:\n{ollama_ps()}\n")
    print("Ollama server log, context lines emitted during this request:")
    emitted = log_contexts(before)
    for line in emitted[-14:]:
        print(f"    {line}")

    allocated = {int(m) for line in emitted
                 for m in re.findall(r"n_ctx(?:_slot)?\s*=\s*(\d+)", line)}
    print(f"\ncontexts observed in the log for this request: {sorted(allocated) or 'none'}")
    if args.expect_ctx in allocated:
        print(f"VERIFIED: num_ctx={args.expect_ctx} reached the Ollama runtime.")
        return 0
    print(f"NOT VERIFIED: expected num_ctx={args.expect_ctx}. If 65536 appears, the option did "
          "not reach the request and the model is still on Ollama's auto-fitted default.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
