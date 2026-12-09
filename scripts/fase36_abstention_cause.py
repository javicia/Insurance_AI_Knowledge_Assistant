"""Names the cause of each abstention, from the backend's own logs (FASE 36).

WHY
---
The transition matrix proves exactly four cases regressed against FASE 35, all of them
`DOCUMENT_GROUNDED -> NO_ANSWER`, and that the expected document was retrieved in all four
(ranks 4, 1, 6, 2). So retrieval is not the cause; one of the two FASE 36 verifiers is. Which
one, and over which figure, is recorded by the backend when it abstains:

    UNVERIFIED_FIGURES: <literals>     -> NumericClaimVerifier
    CONTRADICTED_EXCLUSION: <subject>  -> ExclusionPolarityVerifier

This runs only the cases given on the command line - the brief is explicit that the full
benchmark must not be re-run indiscriminately - and pairs each response with the log lines the
backend emitted while answering it, so the diagnosis is the system's own account and not an
inference from the final text.

USAGE
    python scripts/fase36_abstention_cause.py FT-036 FT-039 FT-223 FT-227
"""

from __future__ import annotations

import csv
import json
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DATASET = REPO / "docs" / "testing" / "evaluation_dataset.csv"
RESULTS = REPO / "benchmarks" / "results"
WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"

INTERESTING = re.compile(
    r"(UNVERIFIED_FIGURES|CONTRADICTED_EXCLUSION|numeric_verification|polarity_verification|"
    r"Hybrid retrieval diagnostics|out of supported line|rag\.line|abstain|NO_ANSWER|"
    r"insufficient|Sufficient)", re.IGNORECASE)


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


def ask(bearer: str, question: str) -> tuple[int, dict, float]:
    payload = json.dumps({"question": question}, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(f"{WAF}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {bearer}",
        "Content-Type": "application/json; charset=utf-8"})
    started = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=300) as resp:
            return resp.status, json.load(resp), time.perf_counter() - started
    except urllib.error.HTTPError as e:
        return e.code, {"error": e.read().decode("utf-8", "replace")[:300]}, \
            time.perf_counter() - started


def backend_logs(since: str) -> list[str]:
    proc = subprocess.run(
        ["docker", "logs", "--since", since, "insurance-ai-backend"],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    return [ln for ln in (proc.stdout + proc.stderr).splitlines() if INTERESTING.search(ln)]


def main(ids: list[str]) -> int:
    rows = {r["id"]: r for r in csv.DictReader(DATASET.open(encoding="utf-8"))}
    bearer = token()
    findings = []

    for case_id in ids:
        case = rows.get(case_id)
        if not case:
            print(f"{case_id}: no existe en el dataset")
            continue
        since = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S")
        time.sleep(1)
        status, body, elapsed = ask(bearer, case["question"])
        time.sleep(2)  # let the container flush its log
        logs = backend_logs(since)

        mode = body.get("answerMode")
        answer = (body.get("answer") or "").strip()
        sources = body.get("sources") or []
        reasons = [ln.split(" - ", 1)[-1] for ln in logs
                   if "UNVERIFIED_FIGURES" in ln or "CONTRADICTED_EXCLUSION" in ln]

        print(f"== {case_id}  cat={case['category']}  HTTP {status}  {elapsed:.0f}s")
        print(f"   PREGUNTA : {case['question']}")
        print(f"   modo={mode}  citas={len(sources)}  chars={len(answer)}")
        if reasons:
            for r in reasons:
                print(f"   MOTIVO   : {r.strip()[:300]}")
        else:
            print("   MOTIVO   : (sin linea de verificador en el log de este intervalo)")
        for ln in logs:
            if "Hybrid retrieval diagnostics" in ln:
                print(f"   RECUPERA : {ln.split('Hybrid retrieval diagnostics:', 1)[-1].strip()}")
        if answer:
            print(f"   RESPUESTA: {answer[:400]}")
        print()

        findings.append({
            "id": case_id, "category": case["category"], "question": case["question"],
            "expectedAnswer": case["expected_answer"], "httpStatus": status,
            "answerMode": mode, "citations": len(sources), "answer": answer,
            "seconds": round(elapsed, 1), "verifierReasons": reasons,
            "logLines": logs,
        })

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%M%SZ")
    out = RESULTS / f"{stamp}-abstention-cause.json"
    out.write_text(json.dumps({"measuredAt": stamp, "cases": findings},
                              indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"written: {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:] or ["FT-036", "FT-039", "FT-223", "FT-227"]))
