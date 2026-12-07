#!/usr/bin/env python3
"""FASE 35 (bloque 5) - Concurrencia y contrapresion con un modelo local en CPU.

    python scripts/fase35_concurrency_probe.py

Por que NO se usa el barrido del arnes
--------------------------------------
`benchmarks/run_benchmark.py quick` esta configurado con `requests_per_level: 60` en los niveles
1/5/10 y `request_timeout_seconds: 120`. Con el proveedor `fake` eso duraba ~3 minutos. Con
`llama3.2:3b` en CPU una sola respuesta cuesta 25-45 s, asi que 180 peticiones costarian horas y
la mayoria terminarian en timeout: el resultado seria una tabla de ceros que no mide el sistema,
mide el reloj.

La pregunta que SI importa con un modelo local no es el caudal maximo -se sabe que es ~1 peticion
concurrente, porque Ollama serializa la generacion en CPU-, sino si el sistema **degrada de forma
honesta** cuando llegan mas peticiones de las que puede atender:

  - ¿responde a todas, o alguna se queda colgada sin contestar?
  - ¿los fallos son codigos de error claros (429/503/504) o errores 500 genericos?
  - ¿alguna respuesta vuelve corrupta, truncada o sin las citas que afirma tener?
  - ¿el limitador del gateway actua antes de saturar al modelo?

Eso se mide con pocas peticiones y es lo que este script hace: niveles 1, 3 y 5, cuatro
peticiones por nivel, con el timeout real del gateway.

SOLO LECTURA: unicamente POST /api/chat contra el borde.
"""

from __future__ import annotations

import concurrent.futures
import json
import statistics
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"
WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"
TIMEOUT = 300

QUESTIONS = [
    "¿Qué cubre la modalidad de terceros básico?",
    "¿Cuál es la franquicia de la cobertura de lunas?",
    "¿Cuál es el plazo para comunicar un siniestro?",
    "¿Qué documentación necesito para declarar un siniestro?",
    "¿Qué cubre la asistencia en carretera?",
]


def token() -> str:
    body = urllib.parse.urlencode({
        "grant_type": "password", "client_id": "insurance-ai-e2e-test",
        "client_secret": "e2e-test-dev-secret-never-used-in-production",
        "username": "alice.user", "password": "alice-password",
    }).encode()
    request = urllib.request.Request(f"{KEYCLOAK}/protocol/openid-connect/token", data=body)
    request.add_header("Content-Type", "application/x-www-form-urlencoded")
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)["access_token"]


def one(bearer: str, question: str) -> dict:
    payload = json.dumps({"question": question}).encode()
    request = urllib.request.Request(f"{WAF}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {bearer}", "Content-Type": "application/json"})
    started = time.perf_counter()
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
            body = json.load(response)
            elapsed = (time.perf_counter() - started) * 1000
            mode = body.get("answerMode")
            sources = body.get("sources") or []
            answer = body.get("answer") or ""
            return {
                "status": response.status, "ms": elapsed, "mode": mode,
                "citations": len(sources), "chars": len(answer),
                # Una respuesta que se declara fundamentada sin citas, o vacia, seria corrupcion
                # bajo carga: es lo que hay que detectar, no la latencia.
                "coherent": not (mode == "DOCUMENT_GROUNDED" and (not sources or not answer)),
                "traceId": body.get("traceId"),
            }
    except urllib.error.HTTPError as error:
        return {"status": error.code, "ms": (time.perf_counter() - started) * 1000,
                "mode": None, "citations": 0, "chars": 0, "coherent": True,
                "error": f"HTTP {error.code}"}
    except Exception as error:  # noqa: BLE001
        return {"status": 0, "ms": (time.perf_counter() - started) * 1000,
                "mode": None, "citations": 0, "chars": 0, "coherent": True,
                "error": type(error).__name__}


def level(concurrency: int, requests: int) -> dict:
    bearer = token()
    jobs = [QUESTIONS[i % len(QUESTIONS)] for i in range(requests)]
    started = time.perf_counter()
    with concurrent.futures.ThreadPoolExecutor(max_workers=concurrency) as pool:
        outcomes = list(pool.map(lambda q: one(bearer, q), jobs))
    wall = time.perf_counter() - started

    ok = [o for o in outcomes if o["status"] == 200]
    latencies = sorted(o["ms"] for o in ok)
    codes: dict[str, int] = {}
    for outcome in outcomes:
        key = str(outcome["status"])
        codes[key] = codes.get(key, 0) + 1

    summary = {
        "concurrency": concurrency,
        "requests": requests,
        "wall_seconds": round(wall, 1),
        "status_codes": codes,
        "answered": len(ok),
        "incoherent": [o for o in outcomes if not o["coherent"]],
        "p50_ms": round(statistics.median(latencies), 1) if latencies else None,
        "max_ms": round(latencies[-1], 1) if latencies else None,
        "distinct_trace_ids": len({o.get("traceId") for o in ok if o.get("traceId")}),
    }
    print(f"  concurrencia {concurrency:>2}: {len(ok)}/{requests} respondidas en "
          f"{summary['wall_seconds']}s  p50={summary['p50_ms']}ms  max={summary['max_ms']}ms  "
          f"codigos={codes}")
    if summary["incoherent"]:
        print(f"     !! {len(summary['incoherent'])} respuestas incoherentes")
    return summary


def main() -> int:
    print("==> Concurrencia y contrapresion contra el borde (modelo local en CPU)\n")
    levels = [level(1, 2), level(3, 4), level(5, 5)]

    answered = sum(l["answered"] for l in levels)
    issued = sum(l["requests"] for l in levels)
    incoherent = sum(len(l["incoherent"]) for l in levels)
    server_errors = sum(count for l in levels for code, count in l["status_codes"].items()
                        if code.startswith("5") and code != "503")
    unreachable = sum(count for l in levels for code, count in l["status_codes"].items()
                      if code == "0")

    print("\n" + "=" * 78)
    print(f"peticiones emitidas / respondidas : {issued} / {answered}")
    print(f"respuestas incoherentes           : {incoherent}")
    print(f"errores 5xx distintos de 503      : {server_errors}")
    print(f"peticiones sin respuesta del par  : {unreachable}")
    for l in levels:
        print(f"  c={l['concurrency']}  p50={l['p50_ms']}ms  max={l['max_ms']}ms  "
              f"ids_traza_distintos={l['distinct_trace_ids']}/{l['answered']}")

    payload = {"benchmark": "concurrency-local-model", "levels": levels,
               "summary": {"issued": issued, "answered": answered,
                           "incoherent": incoherent, "server_errors": server_errors,
                           "unreachable": unreachable}}
    RESULTS.mkdir(parents=True, exist_ok=True)
    out = RESULTS / "fase35_concurrency.json"
    out.write_text(json.dumps(payload, indent=2, ensure_ascii=False, default=str),
                   encoding="utf-8")
    print(f"\nResultado: {out.relative_to(REPO)}")

    # Criterio de aceptacion: degradar despacio es aceptable; perder o corromper respuestas no.
    return 0 if incoherent == 0 and server_errors == 0 and unreachable == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
