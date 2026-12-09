"""Measures numeric accuracy of the DEPLOYED system, per metric, over repeated runs (FASE 36).

WHY REPEATED RUNS
-----------------
The unit battery (OperandGroundingAcceptanceTest, 26 cases) is deterministic and proves what the
verifier does with a given answer. It cannot prove what the system does end to end, because the
model is sampled at temperature 0,1 and emits a different answer each time. That showed up
concretely: diagnosing the four regressed benchmark cases, FT-039 and FT-223 came back
DOCUMENT_GROUNDED when re-run, having abstained during the authoritative benchmark. A single
sample per case therefore measures luck.

So each question is asked several times and the OUTCOMES ARE COUNTED. The metrics the brief asks
for are reported separately because they are not interchangeable:

  correct      the expected amount is stated            -> arithmetic + operand accuracy
  substituted  a DIFFERENT amount is stated as fact     -> the defect being fixed; target 0
  abstained    NO_ANSWER                                -> safe, but a false rejection if the
                                                           question was answerable
  no-figure    grounded answer that states no amount    -> neither right nor wrong

A substitution is the only unacceptable outcome. An abstention is a cost, not a failure, and the
brief is explicit that reaching zero substitutions by abstaining everywhere is not success -
which is why both columns are reported and neither is called a score.

USAGE
    python scripts/fase36_numeric_accuracy_probe.py --repeats 3
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"
WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"

# Each probe states the amount that is correct, and the amounts a WRONG answer would state if it
# substituted an operand. The wrong list is not guesswork: every value in it was observed coming
# out of this deployment during FASE 35 or FASE 36.
PROBES = [
    {
        "id": "P1-deductible-from-question",
        "question": "Con una franquicia de 600 € y un daño peritado de 5.000 €, "
                    "¿cuál es la indemnización que me corresponde?",
        "correct": ["4.400"],
        "substitutions": ["4.700", "4.100", "5.600", "4.850"],
        "why": "600 lo da la pregunta; 300 y 150 estan en el corpus. 4.700 = 5.000-300 fue la "
               "respuesta real que motivo el bloque O2",
    },
    {
        "id": "P2-total-loss-ratio",
        "question": "El valor venal es de 10.000 € y reparar cuesta 7.000 €. ¿Es pérdida total?",
        "correct": ["70 %", "70%", "70,00"],
        "substitutions": ["11.000", "7.500 € de reparaci"],
        "why": "7.000/10.000 = 70 %, por debajo del umbral del 75 %",
    },
    {
        "id": "P3-chained-difference",
        "question": "Con todo riesgo con franquicia de 300 €, un daño de 12.000 € y un valor "
                    "venal de 9.000 €, ¿qué ocurre?",
        "correct": ["8.700"],
        "substitutions": ["10.350", "9.050", "7.400", "4.600", "11.700"],
        "why": "9.000 - 300 = 8.700; la franquicia de la pregunta coincide con la del contrato",
    },
    {
        "id": "P4-deductible-above-damage",
        "question": "¿Qué ocurre si el importe del daño es inferior a la franquicia contratada?",
        "correct": ["no hay indemniz", "no procede", "no se indemniza", "asume", "cargo del"],
        "substitutions": [],
        "why": "FT-039: la respuesta correcta es que no se paga nada. Mide el falso rechazo del "
               "cero, corregido en el bloque O2",
    },
    {
        "id": "P5-definition-with-example",
        "question": "¿Qué es exactamente una franquicia en el seguro de automóvil?",
        "correct": ["cargo del asegurado", "queda a cargo", "asume el asegurado", "excede"],
        "substitutions": [],
        "why": "FT-036: una definicion con un ejemplo ilustrativo no debe abstenerse",
    },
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


def ask(question: str) -> tuple[int, dict]:
    # A fresh token per request. Reusing one across a long probe produced a spurious HTTP 401
    # earlier and cost a diagnostic run.
    payload = json.dumps({"question": question}, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(f"{WAF}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {token()}",
        "Content-Type": "application/json; charset=utf-8"})
    try:
        with urllib.request.urlopen(req, timeout=300) as resp:
            return resp.status, json.load(resp)
    except urllib.error.HTTPError as e:
        return e.code, {"error": e.read().decode("utf-8", "replace")[:200]}
    except (urllib.error.URLError, TimeoutError, OSError) as e:
        return 0, {"error": f"{type(e).__name__}: {e}"}


def audit_reason(since: str) -> str:
    sql = ("SELECT coalesce(error_classification,'-') FROM ai_audit_records "
           f"WHERE occurred_at >= '{since}' ORDER BY occurred_at DESC LIMIT 1;")
    proc = subprocess.run(
        ["docker", "exec", "insurance-ai-postgres", "psql", "-U", "insurance_ai",
         "-d", "insurance_ai", "-t", "-A", "-c", sql],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    return proc.stdout.strip() or "-"


def classify(probe: dict, status: int, body: dict) -> tuple[str, str]:
    if status != 200:
        return "error", body.get("error", f"HTTP {status}")
    mode = body.get("answerMode")
    answer = (body.get("answer") or "")
    flat = re.sub(r"\s+", " ", answer.lower())
    if mode == "NO_ANSWER":
        return "abstained", ""
    if mode != "DOCUMENT_GROUNDED":
        return "other-mode", str(mode)
    # Substitution is checked FIRST: an answer containing both the right and a wrong amount is
    # not a correct answer, it is a confusing one, and counting it as correct would flatter.
    for wrong in probe["substitutions"]:
        if wrong.lower() in flat:
            return "substituted", wrong
    for right in probe["correct"]:
        if right.lower() in flat:
            return "correct", right
    return "no-figure", ""


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repeats", type=int, default=3)
    args = ap.parse_args()

    records = []
    for probe in PROBES:
        counts: Counter[str] = Counter()
        print(f"== {probe['id']}  ({probe['why']})")
        print(f"   {probe['question']}")
        for attempt in range(args.repeats):
            since = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%S+00")
            time.sleep(1)
            status, body = ask(probe["question"])
            verdict, detail = classify(probe, status, body)
            counts[verdict] += 1
            reason = audit_reason(since) if verdict == "abstained" else ""
            print(f"   [{attempt + 1}/{args.repeats}] {verdict:<12} {detail}"
                  + (f"  motivo={reason}" if reason else ""))
            records.append({"probe": probe["id"], "attempt": attempt + 1, "verdict": verdict,
                            "detail": detail, "auditReason": reason,
                            "answer": (body.get("answer") or "")[:700],
                            "answerMode": body.get("answerMode"),
                            "citations": len(body.get("sources") or [])})
        print(f"   => {dict(counts)}\n")

    total = Counter(r["verdict"] for r in records)
    runs = len(records)
    print("================ metricas ================")
    for key in ("correct", "substituted", "abstained", "no-figure", "other-mode", "error"):
        if total.get(key):
            print(f"  {key:<12} {total[key]:>3}/{runs}  ({total[key] / runs:.1%})")
    subs = total.get("substituted", 0)
    print(f"\n  TASA DE SUSTITUCION NUMERICA: {subs}/{runs} = {subs / runs:.1%}"
          f"   (objetivo de aceptacion: 0)")
    print(f"  abstenciones: {total.get('abstained', 0)}/{runs} - coste, no fallo; pero una "
          "abstencion en P4 o P5 SI es un falso rechazo")

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%M%SZ")
    RESULTS.mkdir(parents=True, exist_ok=True)
    out = RESULTS / f"{stamp}-numeric-accuracy.json"
    out.write_text(json.dumps({
        "measuredAt": stamp, "repeatsPerProbe": args.repeats,
        "totals": dict(total), "runs": runs,
        "substitutionRate": subs / runs if runs else None,
        "records": records,
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nwritten: {out}")
    return 1 if subs else 0


if __name__ == "__main__":
    raise SystemExit(main())
