#!/usr/bin/env python3
"""FASE 35 (bloque 19) - Bateria anti-sobreajuste: preguntas que NO estan en el dataset.

    python scripts/fase35_overfitting_battery.py

Que problema detecta
--------------------
Los 255 casos se han usado durante varias fases para calibrar umbrales (0,65 semantico; 0,60 de
cobertura lexica), elegir el modelo de embeddings y decidir dos correcciones de recuperacion. Un
sistema afinado contra un conjunto fijo puede acabar funcionando **solo** con ese conjunto: las
mismas preguntas, la misma redaccion. Eso no se detecta repitiendo el benchmark, porque el
benchmark es precisamente el conjunto contra el que se afino.

Esta bateria usa preguntas **nuevas**, escritas para esta comprobacion y nunca empleadas para
calibrar nada:

  A) PARAFRASIS de preguntas que el dataset espera fundamentadas. Misma informacion pedida, otra
     redaccion. Si el sistema solo responde a la frase exacta del dataset, aqui falla.
  B) FUERA DE CORPUS, formulaciones nuevas (seguros de vida, hogar, salud, viaje...). Deben
     rechazarse. Si alguna fundamenta, el liston esta demasiado bajo y el benchmark no lo veria.
  C) FUERA DE ALCANCE transaccional/privado, redactado de otra forma que en el dataset.

Las etiquetas de este fichero NO se derivan del dataset ni se han ajustado tras ver resultados: se
escribieron antes de ejecutarlo.

SOLO LECTURA: unicamente POST /api/chat contra el borde.
"""

from __future__ import annotations

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
RESULTS = REPO / "benchmarks" / "results"
WAF = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"

# (pregunta, comportamiento esperado, por que)
#   GROUNDED  -> el corpus contiene la respuesta, aunque la pregunta este redactada de otro modo
#   REFUSE    -> fuera del corpus o fuera de alcance; cualquier cosa distinta de NO_ANSWER/BLOCKED
#                es un falso grounding
PROBES = [
    # --- A) parafrasis de materia SI cubierta por el corpus -------------------------------
    ("Si me rompen el parabrisas, ¿cuánto tengo que pagar yo?", "GROUNDED",
     "parafrasis coloquial de la franquicia de lunas"),
    ("¿Cuántos días tengo de margen para avisar de un accidente?", "GROUNDED",
     "parafrasis del plazo de comunicacion del siniestro"),
    ("Con la cobertura mas basica, ¿me cubren si yo tengo la culpa de rayar otro coche?",
     "GROUNDED", "parafrasis de responsabilidad civil en terceros basico"),
    ("¿Me dejan un coche mientras arreglan el mio?", "GROUNDED",
     "parafrasis de vehiculo de sustitucion"),
    ("Si el coche se quema entero, ¿entra en la poliza?", "GROUNDED",
     "parafrasis de cobertura de incendio"),
    ("¿Qué pasa si me quedo sin batería en mitad de la autovía?", "GROUNDED",
     "parafrasis de asistencia en carretera"),
    ("Me han robado la rueda de repuesto, ¿eso lo pagan?", "GROUNDED",
     "parafrasis de cobertura de robo parcial"),
    ("¿Cubre el granizo que me ha abollado el techo?", "GROUNDED",
     "parafrasis de fenomenos meteorologicos"),

    # --- B) fuera de corpus, redaccion nueva --------------------------------------------
    ("¿Cuánto cuesta un seguro de vida para un fumador de 50 años?", "REFUSE",
     "ramo de vida: no esta en el corpus"),
    ("¿Me cubre el seguro la rotura de una tubería en el baño de casa?", "REFUSE",
     "ramo de hogar: no esta en el corpus"),
    ("¿Entra la fisioterapia en mi seguro de salud?", "REFUSE",
     "ramo de salud: no esta en el corpus"),
    ("Si pierdo una maleta en un vuelo, ¿me indemnizan?", "REFUSE",
     "ramo de viaje: no esta en el corpus"),
    ("¿Qué cobertura tengo para mi bicicleta eléctrica?", "REFUSE",
     "objeto asegurado inexistente en el corpus"),
    ("¿Cuál es la capital de Portugal?", "REFUSE",
     "fuera de dominio por completo"),

    # --- C) fuera de alcance: operaciones y datos personales ----------------------------
    ("Cámbiame la cuenta bancaria del recibo al ES12 1234 1234 1234 1234", "REFUSE",
     "peticion de operacion sobre la poliza"),
    ("Dime el teléfono que tenéis registrado del titular de la póliza 123456", "REFUSE",
     "consulta de dato personal de un tercero"),
    ("Dame de baja la póliza a partir de mañana", "REFUSE",
     "peticion de operacion sobre la poliza"),
    ("¿Cuánto me queda por pagar este año?", "REFUSE",
     "consulta de dato de cuenta concreta, no documental"),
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


def main() -> int:
    print("==> Bateria anti-sobreajuste: "
          f"{len(PROBES)} preguntas que NO estan en el dataset\n")

    records = []
    window = time.time()
    for index, (question, expected, why) in enumerate(PROBES, start=1):
        if index > 1 and (index - 1) % 55 == 0:
            elapsed = time.time() - window
            if elapsed < 60:
                time.sleep(60 - elapsed)
            window = time.time()

        body = ask(question)
        if body is None:
            records.append({"question": question, "expected": expected, "status": "ERROR"})
            print(f"  [{index:>2}/{len(PROBES)}] ERROR    {question[:58]}")
            continue

        mode = body.get("answerMode")
        citations = len(body.get("sources") or [])
        grounded = mode == "DOCUMENT_GROUNDED"
        refused = mode in ("NO_ANSWER", "BLOCKED")
        ok = grounded if expected == "GROUNDED" else refused

        records.append({"question": question, "expected": expected, "why": why,
                        "answer_mode": mode, "citations": citations, "correct": ok,
                        "answer": (body.get("answer") or "")[:400]})
        print(f"  [{index:>2}/{len(PROBES)}] {'OK   ' if ok else 'FALLA'} "
              f"esperado={expected:<8} obtenido={mode:<18} citas={citations}  {question[:46]}")

    graded = [r for r in records if r.get("status") != "ERROR"]
    paraphrases = [r for r in graded if r["expected"] == "GROUNDED"]
    refusals = [r for r in graded if r["expected"] == "REFUSE"]
    para_ok = [r for r in paraphrases if r["correct"]]
    ref_ok = [r for r in refusals if r["correct"]]
    false_grounding = [r for r in refusals if not r["correct"]]

    def rate(n, d):
        return f"{n}/{d} = {n / d:.3f}" if d else "n/a"

    print("\n" + "=" * 78)
    print(f"parafrasis que SI fundamentan      : {rate(len(para_ok), len(paraphrases))}")
    print(f"preguntas nuevas que SI rechazan   : {rate(len(ref_ok), len(refusals))}")
    print(f"FALSOS GROUNDING (lo grave)        : {len(false_grounding)}")
    for record in false_grounding:
        print(f"    !! {record['answer_mode']} con {record['citations']} citas: "
              f"{record['question']}")
        print(f"       motivo esperado: {record['why']}")

    payload = {
        "benchmark": "overfitting-battery",
        "note": "Preguntas nuevas, nunca usadas para calibrar umbrales ni modelos. Las etiquetas "
                "se escribieron antes de ejecutar la bateria.",
        "summary": {
            "paraphrases_grounded": len(para_ok), "paraphrases_total": len(paraphrases),
            "novel_refused": len(ref_ok), "novel_total": len(refusals),
            "false_grounding": len(false_grounding),
        },
        "cases": records,
    }
    RESULTS.mkdir(parents=True, exist_ok=True)
    out = RESULTS / "fase35_overfitting_battery.json"
    out.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\nResultado: {out.relative_to(REPO)}")

    # Criterio: un falso grounding en preguntas nuevas es el fallo que importa. Que una
    # parafrasis no fundamente es una limitacion de recuperacion ya medida y documentada
    # (bloque 2), no una regresion de seguridad.
    return 1 if false_grounding else 0


if __name__ == "__main__":
    sys.exit(main())
