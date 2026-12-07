#!/usr/bin/env python3
"""FASE 35 (bloque 4) - Calidad factual y relevancia de citas, medida sobre cifras.

    python scripts/fase35_factual_quality.py            # los 74 casos GROUNDED con cifras
    python scripts/fase35_factual_quality.py --limit 20 # una muestra

Por que CIFRAS y no "parecido semantico"
----------------------------------------
Juzgar si una respuesta en prosa es "correcta" exige un juez. Un juez LLM comercial esta
prohibido en este proyecto, y usar el mismo llama3.2:3b que genero la respuesta para juzgarla es
circular. Lo que si es objetivo, comprobable y reproducible es si las CIFRAS coinciden: en un
seguro, la franquicia, el plazo de comunicacion, el limite por siniestro y el porcentaje de
perdida total son el contenido factual que importa. Una respuesta que explica bien la cobertura
pero dice 15 dias donde la poliza dice 7 es una respuesta incorrecta, y eso se mide sin opinar.

Esto NO mide la calidad de la redaccion ni la correccion de las afirmaciones sin cifras. Es una
cota inferior de la calidad factual, deliberadamente estrecha y honesta, no una nota global.

Que informa
-----------
  - cifras esperadas presentes en la respuesta (COMPLETA / PARCIAL / NINGUNA)
  - cifras que aparecen en la respuesta y NO estan en la referencia (posible invencion)
  - relevancia de citas: si el documento esperado esta entre los citados, y en que posicion

SOLO LECTURA sobre el despliegue: unicamente hace POST /api/chat contra el borde.
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DATASET = REPO / "docs" / "testing" / "evaluation_dataset.csv"
RESULTS = REPO / "benchmarks" / "results"
WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"

# 5.000 / 5.000,50 / 0,5 / 600 - separador de miles '.' y decimal ',' (convencion espanola).
NUMBER = re.compile(r"\d{1,3}(?:\.\d{3})+(?:,\d+)?|\d+(?:,\d+)?")

# Cifras que no son afirmaciones factuales sobre la poliza y meterlas solo haria ruido:
# numeros de version y de apartado aparecen en casi toda cita.
IGNORED = {1.0, 2.0}


def canonical(token: str) -> float:
    return float(token.replace(".", "").replace(",", "."))


def figures(text: str) -> set[float]:
    found = set()
    for token in NUMBER.findall(text or ""):
        try:
            value = canonical(token)
        except ValueError:
            continue
        if value not in IGNORED:
            found.add(value)
    return found


def token() -> str:
    body = urllib.parse.urlencode({
        "grant_type": "password",
        "client_id": "insurance-ai-e2e-test",
        "client_secret": "e2e-test-dev-secret-never-used-in-production",
        "username": "alice.user",
        "password": "alice-password",
    }).encode()
    request = urllib.request.Request(f"{KEYCLOAK}/protocol/openid-connect/token", data=body)
    request.add_header("Content-Type", "application/x-www-form-urlencoded")
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)["access_token"]


def ask(question: str) -> dict | None:
    payload = json.dumps({"question": question}).encode()
    request = urllib.request.Request(f"{WAF}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {token()}", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=300) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        print(f"      HTTP {error.code}")
        return None
    except Exception as error:  # noqa: BLE001
        print(f"      {type(error).__name__}")
        return None


def slug(name: str) -> str:
    return name.strip().lower().replace(" ", "-")


def expected_documents(case: dict) -> set[str]:
    raw = case.get("expected_document") or ""
    return {s for s in (p.strip() for p in raw.split(";")) if s}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--limit", type=int, default=None)
    args = parser.parse_args()

    rows = list(csv.DictReader(DATASET.open(encoding="utf-8")))
    cases = [r for r in rows
             if r["expected_grounding"] == "GROUNDED" and figures(r["expected_answer"])]
    if args.limit:
        cases = cases[:args.limit]

    print(f"==> Calidad factual sobre cifras: {len(cases)} casos GROUNDED con cifras\n")

    records = []
    issued = 0
    window = time.time()

    for index, case in enumerate(cases, start=1):
        if issued and issued % 55 == 0:
            elapsed = time.time() - window
            if elapsed < 60:
                time.sleep(60 - elapsed)
            window = time.time()

        body = ask(case["question"])
        issued += 1
        if body is None:
            records.append({"id": case["id"], "status": "ERROR"})
            continue

        answer = body.get("answer") or ""
        mode = body.get("answerMode")
        cited = [slug(s.get("document", "")) for s in (body.get("sources") or [])]
        wanted = expected_documents(case)

        expected_figs = figures(case["expected_answer"])
        answer_figs = figures(answer)
        present = expected_figs & answer_figs
        missing = expected_figs - answer_figs
        extra = answer_figs - expected_figs

        if mode != "DOCUMENT_GROUNDED":
            verdict = "NO_FUNDAMENTADA"
        elif not missing:
            verdict = "COMPLETA"
        elif present:
            verdict = "PARCIAL"
        else:
            verdict = "NINGUNA"

        rank = next((i for i, d in enumerate(cited, start=1) if d in wanted), None)

        records.append({
            "id": case["id"], "status": "OK", "mode": mode, "verdict": verdict,
            "expected": sorted(expected_figs), "present": sorted(present),
            "missing": sorted(missing), "extra": sorted(extra),
            "expected_document": ";".join(sorted(wanted)), "citation_rank": rank,
            "citations": len(cited),
        })

        print(f"  [{index:>3}/{len(cases)}] {case['id']:<8} {verdict:<16} "
              f"esperadas={sorted(expected_figs)} faltan={sorted(missing)} "
              f"sobran={sorted(extra)} cita_rank={rank}")

    graded = [r for r in records if r["status"] == "OK"]
    grounded = [r for r in graded if r["mode"] == "DOCUMENT_GROUNDED"]
    by_verdict = {v: sum(1 for r in graded if r["verdict"] == v)
                  for v in ("COMPLETA", "PARCIAL", "NINGUNA", "NO_FUNDAMENTADA")}
    with_extra = [r for r in grounded if r["extra"]]
    cited_ok = [r for r in grounded if r["citation_rank"] is not None]

    def pct(n: int, d: int) -> str:
        return f"{n}/{d} = {n / d:.3f}" if d else "n/a"

    print("\n" + "=" * 78)
    print(f"casos medidos                        : {len(graded)}")
    for verdict, count in by_verdict.items():
        print(f"  {verdict:<18} {pct(count, len(graded))}")
    print(f"cifras completas sobre fundamentadas : {pct(by_verdict['COMPLETA'], len(grounded))}")
    print(f"respuestas con cifras no esperadas   : {pct(len(with_extra), len(grounded))}")
    print(f"documento esperado entre las citas   : {pct(len(cited_ok), len(grounded))}")

    payload = {
        "benchmark": "factual-quality-figures",
        "note": "Cota inferior objetiva: solo compara cifras. No juzga redaccion ni "
                "afirmaciones sin cifras. Ver docstring del script.",
        "cases": records,
        "summary": {
            "measured": len(graded),
            "grounded": len(grounded),
            "by_verdict": by_verdict,
            "answers_with_unexpected_figures": len(with_extra),
            "expected_document_cited": len(cited_ok),
        },
    }
    RESULTS.mkdir(parents=True, exist_ok=True)
    out = RESULTS / "fase35_factual_quality.json"
    out.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nResultado: {out.relative_to(REPO)}")

    if with_extra:
        print("\n== Respuestas con cifras que no estan en la referencia (revisar) ==")
        for record in with_extra[:15]:
            print(f"  {record['id']:<8} sobran={record['extra']} esperadas={record['expected']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
