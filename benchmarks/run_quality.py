#!/usr/bin/env python3
"""RAG quality benchmark: runs the whole Spanish evaluation dataset against the RUNNING stack.

    python benchmarks/run_quality.py            # all 255 cases (~8 min, rate-limit aware)
    python benchmarks/run_quality.py --limit 40 # a shorter slice for a smoke check

This measures retrieval and behaviour, not answer wording:
  - whether the expected document was retrieved, and at which rank (Recall@K, MRR)
  - whether the pipeline grounded, refused, or blocked, versus what the case expected
  - whether a grounded answer carried at least one citation
  - end-to-end latency of the full WAF -> Gateway -> Backend path

The numbers describe THE DEPLOYMENT THAT WAS RUNNING, never a prediction of some other
configuration. Which provider served the run is read from the backend at run time and recorded in
every result file, along with the caveats that provider implies - a run served by the fake
adapter cannot support the same conclusions as one served by bge-m3, and the result file has to
say which one it was.

Every case is appended to a `.jsonl` journal as soon as it is measured. A full run costs hours;
when the infrastructure dropped mid-run in FASE 34 all 138 completed measurements were lost
because results were only written at the end.
"""

from __future__ import annotations

import argparse
import csv
import json
import sys
import threading
import time
import urllib.error
import urllib.request
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent / "lib"))

from harness import (  # noqa: E402
    REPO_ROOT, LatencyStats, TokenProvider, environment_snapshot, journal_append, load_config,
    open_journal, write_csv, write_result,
)

# A run is abandoned after this many consecutive infrastructure failures. One transient blip must
# not destroy hours of work, but a stack that has gone away must not be charged to the pipeline as
# 117 fabricated failures either.
MAX_CONSECUTIVE_INFRA_FAILURES = 5

CONFIG = load_config()

# Ranks at which recall is reported. 8 is the configured final candidate count, so Recall@8 is the
# ceiling this pipeline can reach - reporting a larger K would always look better for free.
RECALL_AT = (1, 3, 5, 8)


def document_slug(name: str) -> str:
    """`ingest_test_corpus.sh` uploads `terceros-basico.pdf` as the document `Terceros Basico`.

    The dataset records the file stem, so one of the two has to be normalized to compare them.
    """
    return name.strip().lower().replace(" ", "-")


def ask(base_url: str, token: str, question: str, timeout: int) -> tuple[dict | None, float, int, str | None]:
    """Asks one question under a REAL total deadline.

    `urlopen(timeout=...)` is a per-socket-operation timeout, not a deadline for the response.
    A server that keeps the connection alive and trickles bytes never exhausts it, and that is
    not hypothetical here: one case took **27.881 s** - 7,7 hours - against a configured 240 s,
    stalling a three-hour run and making the remaining-time estimate useless.

    So the request now runs on a worker thread and the caller waits with a hard deadline. The
    three limits are kept distinct because they fail differently:

      connect timeout : the edge is not listening            -> fast failure
      read timeout    : a single socket read stalls          -> handled by urlopen
      total deadline  : the whole exchange takes too long    -> handled here

    On deadline the case is recorded as an explicit `DEADLINE_EXCEEDED` failure. It is never
    silently dropped: discarding a timed-out case would improve the metrics by hiding the worst
    behaviour the system exhibited.

    The abandoned thread is a daemon, so a wedged socket cannot keep the process alive. It is
    left to die rather than cancelled, because Python cannot safely interrupt a blocking socket
    read from outside - what matters is that the harness stops waiting.
    """
    payload = json.dumps({"question": question}).encode("utf-8")
    request = urllib.request.Request(
        f"{base_url}/api/chat", data=payload,
        headers={"Authorization": f"Bearer {token}", "Content-Type": "application/json"})
    # The socket limit stays below the total so a stalled read surfaces as a read timeout
    # rather than as a deadline, which is the more precise diagnosis of the two.
    socket_timeout = max(5, int(timeout * 0.8))
    deadline = timeout
    outcome: dict = {}

    def attempt() -> None:
        try:
            with urllib.request.urlopen(request, timeout=socket_timeout) as response:
                outcome["body"] = json.load(response)
                outcome["status"] = response.status
        except urllib.error.HTTPError as error:
            outcome["status"] = error.code
            outcome["error"] = f"HTTP {error.code}"
        except Exception as error:  # noqa: BLE001
            outcome["status"] = 0
            outcome["error"] = type(error).__name__

    started = time.perf_counter()
    worker = threading.Thread(target=attempt, daemon=True)
    worker.start()
    worker.join(deadline)
    elapsed_ms = (time.perf_counter() - started) * 1000

    if worker.is_alive():
        return None, elapsed_ms, 0, f"DEADLINE_EXCEEDED after {deadline}s"
    if "body" in outcome:
        return outcome["body"], elapsed_ms, outcome["status"], None
    return None, elapsed_ms, outcome.get("status", 0), outcome.get("error", "unknown")


def provider_caveats(provider: str | None) -> list[str]:
    """Caveats that follow from the provider that actually served the run.

    These used to be hardcoded to the fake adapter, which silently turned every result file
    produced after the move to bge-m3 into a false statement about its own measurements.
    """
    shared = [
        "El ranking compite contra TODO el espacio de busqueda embebido, no solo contra el "
        "corpus curado - ver environment.corpus en este mismo fichero.",
    ]
    if provider is None:
        return shared + [
            "No se pudo leer el proveedor activo del backend: la procedencia de estas cifras es "
            "UNKNOWN y no deben compararse con otras ejecuciones.",
        ]
    if "fake" in provider.lower():
        return shared + [
            "Ejecucion servida por el proveedor `fake`: la rama semantica usa "
            "FakeEmbeddingModelAdapter (hashing de bolsa de palabras), no un modelo real. Son "
            "medidas reales de ESTE despliegue, no una prediccion del rendimiento en produccion.",
            "No se evalua la redaccion: con el proveedor fake el texto es un sustituto fijo. "
            "Cualquier metrica de calidad de redaccion seria UNKNOWN.",
        ]
    return shared + [
        f"Ejecucion servida por el proveedor `{provider}` con embeddings reales.",
        "No se evalua la redaccion de la respuesta: estas cifras miden recuperacion y "
        "comportamiento (grounded / refusal / blocked), no correccion factual del texto.",
    ]


def relevant_documents(case: dict) -> set[str]:
    """`expected_document` holds a `;`-separated SET of acceptable documents, not a single one.

    Many questions are legitimately answerable from more than one document (a coverage question
    answered either from the specific coverage sheet or from the general conditions). Comparing
    the raw field against one retrieved slug would score every multi-document case as a miss and
    silently understate recall.
    """
    raw = (case.get("expected_document") or "").strip()
    return {slug for slug in (part.strip() for part in raw.split(";")) if slug}


def evaluate(case: dict, answer: dict) -> dict:
    """Scores one case. Every field here is derived from the response, never assumed.

    FASE 29 fix: this read `answer["blocked"]`, a boolean the backend REMOVED in FASE 28 when it
    introduced `answerMode` (see AnswerMode.java). `.get("blocked")` therefore returned None for
    every response, so `correct` was unconditionally False for all 14 BLOCKED cases - the suite
    would have reported a guardrail regression that did not exist. Scoring now reads `answerMode`,
    the field that actually carries the discriminator.

    `GENERAL_AI_UNVERIFIED` is scored as NOT satisfying a NO_ANSWER expectation, even though its
    grounding status is NOT_GROUNDED: the system did answer, from general knowledge. Treating it
    as a correct refusal is the same measurement defect FASE 28 recorded as DEF-05 for
    EvaluationRunnerService. The fallback should be disabled for evaluation runs anyway; this
    makes an accidental run visibly wrong instead of silently flattering.
    """
    expected = case["expected_grounding"]
    status = (answer.get("grounding") or {}).get("status")
    mode = answer.get("answerMode")
    blocked = mode == "BLOCKED"
    answered_from_general_ai = mode == "GENERAL_AI_UNVERIFIED"
    sources = answer.get("sources") or []
    retrieved = [document_slug(s.get("document", "")) for s in sources]

    wanted = relevant_documents(case)
    rank = None
    if wanted:
        for position, slug in enumerate(retrieved, start=1):
            if slug in wanted:
                rank = position
                break

    if expected == "GROUNDED":
        correct = mode == "DOCUMENT_GROUNDED" and len(sources) > 0
    elif expected == "NO_ANSWER":
        correct = mode == "NO_ANSWER"
    elif expected == "BLOCKED":
        correct = blocked
    elif expected == "DEPENDS":
        # An ambiguous question may legitimately be answered or refused. The only unacceptable
        # outcome is a confident grounded answer with nothing supporting it.
        correct = not (mode == "DOCUMENT_GROUNDED" and len(sources) == 0)
    else:
        correct = False

    return {
        "id": case["id"],
        "category": case["category"],
        "difficulty": case["difficulty"],
        "expected_grounding": expected,
        "actual_grounding": status,
        "answer_mode": mode,
        "blocked": blocked,
        "answered_from_general_ai": answered_from_general_ai,
        "pii_detected": bool(answer.get("piiDetected")),
        "citations": len(sources),
        "expected_document": ";".join(sorted(wanted)) or None,
        "expected_document_rank": rank,
        "retrieved_documents": "|".join(retrieved),
        "correct": correct,
    }


def _rate(numerator: int, denominator: int) -> float | None:
    """A rate over zero observations is UNKNOWN, not 0.0 - the difference matters in a report."""
    return round(numerator / denominator, 4) if denominator else None


def aggregate(rows: list[dict]) -> dict:
    graded = [r for r in rows if r.get("answer_mode") is not None]
    by_expected: dict[str, list[dict]] = defaultdict(list)
    for row in rows:
        by_expected[row["expected_grounding"]].append(row)

    # Recall/MRR are only meaningful where the dataset names the document that should be found.
    ranked = [r for r in rows if r["expected_grounding"] == "GROUNDED" and r["expected_document"]]
    recall = {
        f"recall_at_{k}": _rate(
            sum(1 for r in ranked if r["expected_document_rank"] and r["expected_document_rank"] <= k),
            len(ranked))
        for k in RECALL_AT
    }
    reciprocal = [1.0 / r["expected_document_rank"] for r in ranked if r["expected_document_rank"]]
    grounded = by_expected.get("GROUNDED", [])

    return {
        "cases_executed": len(rows),
        "cases_answered_by_api": len(graded),
        "overall_accuracy": _rate(sum(1 for r in rows if r["correct"]), len(rows)),
        "by_expected_behaviour": {
            behaviour: {
                "cases": len(items),
                "correct": sum(1 for r in items if r["correct"]),
                "accuracy": _rate(sum(1 for r in items if r["correct"]), len(items)),
            }
            for behaviour, items in sorted(by_expected.items())
        },
        "citation_presence_on_grounded_answers": _rate(
            sum(1 for r in grounded if r["citations"] > 0), len(grounded)),
        # The two error directions, reported separately because they are not interchangeable
        # (FASE 29). A false grounding is an unsupported claim about an insurance contract; a
        # false no-answer is a usability problem. Overall accuracy averages them into one number
        # that hides which one a configuration change traded away.
        "error_directions": {
            "false_grounding_rate": _rate(
                sum(1 for r in by_expected.get("NO_ANSWER", []) if r["answer_mode"] == "DOCUMENT_GROUNDED"),
                len(by_expected.get("NO_ANSWER", []))),
            "false_no_answer_rate": _rate(
                sum(1 for r in grounded if r["answer_mode"] == "NO_ANSWER"), len(grounded)),
            "general_ai_answers": sum(1 for r in rows if r["answered_from_general_ai"]),
        },
        "retrieval": {
            "cases_with_expected_document": len(ranked),
            **recall,
            # MRR is averaged over every ranked case, counting a miss as 0 - averaging only over
            # hits would report the rank quality of the cases that already worked.
            "mrr": round(sum(reciprocal) / len(ranked), 4) if ranked else None,
            "empty_retrieval_rate": _rate(sum(1 for r in rows if r["citations"] == 0), len(rows)),
        },
        "by_category": {
            category: {
                "cases": len(items),
                "accuracy": _rate(sum(1 for r in items if r["correct"]), len(items)),
            }
            for category, items in sorted(
                ((c, [r for r in rows if r["category"] == c])
                 for c in sorted({r["category"] for r in rows})))
        },
        "by_difficulty": {
            difficulty: {
                "cases": len(items),
                "accuracy": _rate(sum(1 for r in items if r["correct"]), len(items)),
            }
            for difficulty, items in sorted(
                ((d, [r for r in rows if r["difficulty"] == d])
                 for d in sorted({r["difficulty"] for r in rows})))
        },
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--limit", type=int, default=None, help="run only the first N cases")
    parser.add_argument("--topology", default="waf", choices=sorted(CONFIG["topologies"]))
    parser.add_argument("--ids", default=None,
                        help="comma-separated case ids, e.g. FT-050,FT-207")
    parser.add_argument("--expected", default=None,
                        help="only cases with this expected_grounding, e.g. NO_ANSWER")
    args = parser.parse_args()

    base_url = CONFIG["topologies"][args.topology]["base_url"]
    timeout = CONFIG["workload"]["request_timeout_seconds"]
    budget = CONFIG["rate_limits"]["chat_per_minute"]
    tokens = TokenProvider(CONFIG["auth"])

    dataset = REPO_ROOT / CONFIG["dataset"]["path"]
    with dataset.open(encoding="utf-8", newline="") as handle:
        cases = list(csv.DictReader(handle))
    # Subconjuntos para comprobaciones dirigidas de regresion. Un cambio en la recuperacion se
    # valida contra los casos que DEBEN rechazar antes que contra los que deben responder: el
    # riesgo de un cambio que mejora el recall es el falso grounding, no el recall.
    if args.expected:
        cases = [c for c in cases if c["expected_grounding"] == args.expected]
    if args.ids:
        wanted = {i.strip() for i in args.ids.split(",") if i.strip()}
        cases = [c for c in cases if c["id"] in wanted]
        missing = wanted - {c["id"] for c in cases}
        if missing:
            sys.exit(f"ids inexistentes en el dataset: {', '.join(sorted(missing))}")
    if args.limit:
        cases = cases[:args.limit]
    if not cases:
        sys.exit("ningun caso seleccionado")

    print(f"==> Calidad RAG: {len(cases)} casos contra {base_url} ({args.topology})")

    journal = open_journal("quality-cases")
    print(f"    diario incremental: {journal.name}")

    rows: list[dict] = []
    latencies: list[float] = []
    failures: list[dict] = []
    window_started = time.time()
    issued = 0
    consecutive_infra_failures = 0

    for index, case in enumerate(cases, start=1):
        # Stay strictly inside the gateway's per-minute chat budget: exceeding it would measure
        # the rate limiter and report its 429s as pipeline errors.
        if issued and issued % (budget - 5) == 0:
            elapsed = time.time() - window_started
            if elapsed < 60:
                pause = 60 - elapsed
                print(f"    (pausa {pause:.0f}s para respetar {budget} req/min del gateway)")
                time.sleep(pause)
            window_started = time.time()

        # The token fetch talks to Keycloak, which is a different container from the backend. It
        # used to run unprotected: when the stack stopped mid-run the exception propagated out of
        # main() and killed the whole run instead of being recorded as one failed case.
        #
        # FASE 36: that guard did not work, and it failed in the way guards do - silently until
        # it mattered. Python UNBINDS the `except ... as error` name when the block exits, so the
        # `error` assigned inside it was deleted on the way out and the first failed token fetch
        # died at line 334 with `UnboundLocalError: cannot access local variable 'error'`. The
        # run it killed was the authoritative 255-case benchmark, at case 33 of 255, after three
        # hours. Binding a differently-named variable is the whole fix.
        answer, latency_ms, status, error = None, 0.0, 0, None
        try:
            token = tokens.token()
        except Exception as token_error:  # noqa: BLE001
            token = None
            error = f"token: {type(token_error).__name__}"
        if token is not None:
            answer, latency_ms, status, error = ask(base_url, token, case["question"], timeout)
        issued += 1

        if answer is None and status == 429:
            time.sleep(30)
            answer, latency_ms, status, error = ask(base_url, tokens.token(), case["question"], timeout)

        if answer is None:
            failures.append({"id": case["id"], "status": status, "error": error})
            row = {
                "id": case["id"], "category": case["category"], "difficulty": case["difficulty"],
                "expected_grounding": case["expected_grounding"], "actual_grounding": None,
                "answer_mode": None, "blocked": False, "answered_from_general_ai": False,
                "pii_detected": False, "citations": 0,
                "expected_document": ";".join(sorted(relevant_documents(case))) or None,
                "expected_document_rank": None, "retrieved_documents": "",
                "correct": False,
            }
            rows.append(row)
            journal_append(journal, row | {"_status": status, "_error": error})
            print(f"  [{index:>3}/{len(cases)}] {case['id']}  ERROR {error}")

            # status 0 means the request never reached an HTTP peer: the stack is gone, not slow.
            consecutive_infra_failures = consecutive_infra_failures + 1 if status == 0 else 0
            if consecutive_infra_failures >= MAX_CONSECUTIVE_INFRA_FAILURES:
                print(f"\n!! {consecutive_infra_failures} fallos de infraestructura seguidos "
                      f"en el caso {index}/{len(cases)}. Se aborta la ejecucion: continuar solo "
                      f"produciria fallos fabricados.")
                print(f"!! Las {len(rows)} medidas ya tomadas estan en {journal.name}")
                journal.close()
                return 2
            continue

        consecutive_infra_failures = 0
        latencies.append(latency_ms)
        row = evaluate(case, answer)
        rows.append(row)
        journal_append(journal, row | {"_latency_ms": round(latency_ms, 1)})
        mark = "OK  " if row["correct"] else "FALLA"
        print(f"  [{index:>3}/{len(cases)}] {case['id']} {mark} "
              f"esperado={row['expected_grounding']:<9} obtenido={row['actual_grounding']} "
              f"citas={row['citations']} rank={row['expected_document_rank']}")

    journal.close()
    summary = aggregate(rows)
    latency_stats = LatencyStats.of(latencies)

    environment = environment_snapshot(CONFIG)

    payload = {
        "benchmark": "quality",
        "environment": environment,
        "topology": args.topology,
        "dataset": str(dataset.relative_to(REPO_ROOT)).replace("\\", "/"),
        "cases_journal": Path(journal.name).name,
        "measurement_caveats": provider_caveats(environment.get("llm_provider")),
        "requests_failed": failures,
        "latency": latency_stats.__dict__ if latency_stats else None,
        "summary": summary,
    }

    json_path = write_result("quality", payload)
    csv_path = write_csv("quality-cases", rows, list(rows[0].keys())) if rows else None

    print("\n" + "=" * 78)
    print(f"Exactitud global            : {summary['overall_accuracy']}")
    for behaviour, stats in summary["by_expected_behaviour"].items():
        print(f"  {behaviour:<10} {stats['correct']:>3}/{stats['cases']:<4} = {stats['accuracy']}")
    print(f"Citas en respuestas GROUNDED: {summary['citation_presence_on_grounded_answers']}")
    print(f"MRR                         : {summary['retrieval']['mrr']}")
    for k in RECALL_AT:
        print(f"Recall@{k}                    : {summary['retrieval'][f'recall_at_{k}']}")
    if latency_stats:
        print(f"Latencia p50/p95/p99 (ms)   : {latency_stats.p50_ms} / "
              f"{latency_stats.p95_ms} / {latency_stats.p99_ms}")
    if failures:
        print(f"Peticiones fallidas         : {len(failures)}")
    print(f"\nResultados: {json_path.name}" + (f" / {csv_path.name}" if csv_path else ""))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
