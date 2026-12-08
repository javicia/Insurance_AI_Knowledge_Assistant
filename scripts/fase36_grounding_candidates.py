"""Finds a question the FUNCTIONAL corpus really grounds, for the Chrome E2E suite (FASE 36).

WHY
---
`e2e/tests/03-assistant.spec.ts` asserted that "Is water damage from a burst pipe covered?"
returns a grounded answer with citations. In real Chrome it failed, and the cause is not a
regression: a corpus query showed the ONLY two chunks in the database mentioning "burst pipe"
or "water damage" belong to home-policy.pdf and home-premium-fase6.pdf - both isolated as
TEST_FIXTURE by FASE 36 block 3, with zero non-fixture chunks covering the subject. The test
was grounded on documents the product must no longer retrieve, so the product refusing it is
correct behaviour.

Replacing the question is therefore legitimate - the test's intent ("a grounded answer carries
citations") is preserved and only its accidental dependency on a test fixture is removed. But
picking a replacement by eye would just repeat the mistake, so this script asks the REAL
deployed pipeline and reports which candidates actually come back DOCUMENT_GROUNDED with
citations. Only a question verified here belongs in the suite.

USAGE
    python scripts/fase36_grounding_candidates.py
"""

from __future__ import annotations

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"

CANDIDATES = [
    "¿Qué cubre la cobertura de lunas?",
    "¿Cuál es el plazo para comunicar un siniestro?",
    "¿Qué cubre la modalidad de terceros básico?",
    "¿Qué documentación necesito para declarar un siniestro?",
    "¿Qué es una franquicia y cómo se aplica?",
]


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


def ask(bearer: str, question: str) -> dict:
    payload = json.dumps({"question": question}, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(f"{WAF}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {bearer}",
        "Content-Type": "application/json; charset=utf-8"})
    started = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=300) as resp:
            body = json.load(resp)
    except urllib.error.HTTPError as e:
        return {"question": question, "status": e.code,
                "seconds": time.perf_counter() - started,
                "error": e.read().decode("utf-8", "replace")[:200]}
    return {
        "question": question, "status": 200, "seconds": time.perf_counter() - started,
        "answerMode": body.get("answerMode"),
        "citations": len(body.get("sources") or []),
        "answerChars": len((body.get("answer") or "").strip()),
    }


def main() -> int:
    bearer = token()
    results = []
    for question in CANDIDATES:
        r = ask(bearer, question)
        results.append(r)
        print(f"{r['seconds']:6.1f}s  {str(r.get('answerMode')):18} "
              f"citations={r.get('citations', 0):<2} chars={r.get('answerChars', 0):<5} "
              f"{question}")

    grounded = [r for r in results
                if r.get("answerMode") == "DOCUMENT_GROUNDED" and r.get("citations", 0) > 0]
    print(f"\n{len(grounded)}/{len(results)} candidates are grounded with citations")
    if grounded:
        slowest = max(grounded, key=lambda r: r["seconds"])
        print(f"slowest grounded candidate: {slowest['seconds']:.1f}s - the E2E inner timeout "
              "must exceed this")
        for r in grounded:
            print(f"  USABLE: {r['question']}")
    return 0 if grounded else 1


if __name__ == "__main__":
    sys.exit(main())
