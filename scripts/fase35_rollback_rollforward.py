#!/usr/bin/env python3
"""FASE 35 (bloque 10) - Rollback y roll-forward EJECUTADOS, no descritos.

    python scripts/fase35_rollback_rollforward.py

Por que hacia falta
-------------------
`docs/operations/FASE_34_DESPLIEGUE_Y_ROLLBACK_ES.md` seccion 6 se titula literalmente "Rollback
no probado". El procedimiento estaba escrito y sus contradicciones corregidas (secciones 5.1-5.6),
pero nunca se habia ejecutado. Un procedimiento de vuelta atras que nadie ha recorrido no es un
procedimiento: es una intencion.

Donde se ejecuta
----------------
En el entorno AISLADO (`docker-compose.fase35-iso.yml`, proyecto `insurance-ai-fase35-iso`), que
tiene su propia base, su propio Kafka y su propio volumen, y un corpus real de 2 documentos / 102
chunks escrito por el camino de escritura real (bloque 8). El despliegue principal no se toca.

Que se demuestra, siguiendo el procedimiento tal como esta escrito
------------------------------------------------------------------
  - La imagen se fija por **ID exacto**, nunca por la etiqueta mutable `latest` (seccion 5.4): un
    `docker compose build` posterior sobrescribe `latest` y destruiria el punto de retorno.
  - Se registra, en cada salto, la **configuracion efectiva** (`/actuator/info`) y la **version
    de migracion** aplicada (`flyway_schema_history`), porque una imagen anterior con migraciones
    posteriores aplicadas no es un estado valido (seccion 5.5).
  - Tras cada salto el sistema **responde de verdad**: una consulta RAG real sobre el corpus
    aislado, no solo un health check verde.
  - El rollback **no** cambia de proveedor (seccion 5.1): se vuelve de imagen, no de modelo.

AUTORIZADO Y REVERSIBLE: solo manipula el contenedor del backend aislado. No borra datos, no toca
volumenes, no toca el despliegue principal ni otros proyectos. Al terminar deja el entorno en la
imagen actual.
"""

from __future__ import annotations

import json
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
COMPOSE = ["docker", "compose", "-p", "insurance-ai-fase35-iso",
           "-f", str(REPO / "docker-compose.fase35-iso.yml")]
OVERRIDE = REPO / "docker-compose.fase35-iso.rollback.yml"
ISO = "http://localhost:8095"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"
BACKEND = "fase35-iso-backend"
QUESTION = "¿Cuál es la franquicia de la cobertura de lunas?"

failures: list[str] = []


def check(label: str, ok: bool, detail: str = "") -> None:
    print(f"  [{'OK ' if ok else 'FALLA'}] {label}" + (f" - {detail}" if detail else ""))
    if not ok:
        failures.append(label)


def run(args: list[str]) -> str:
    return subprocess.run(args, capture_output=True, text=True, encoding="utf-8").stdout.strip()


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


def wait_ready(seconds: int = 240) -> bool:
    deadline = time.time() + seconds
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(ISO + "/actuator/health/readiness", timeout=10) as r:
                if json.load(r).get("status") == "UP":
                    return True
        except Exception:  # noqa: BLE001
            pass
        time.sleep(5)
    return False


def deployment_info() -> dict:
    request = urllib.request.Request(ISO + "/actuator/info",
                                     headers={"Authorization": f"Bearer {token()}"})
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.load(response).get("deployment", {})


def flyway_version() -> str:
    return run(["docker", "exec", "fase35-iso-postgres", "psql", "-U", "fase35_iso",
                "-d", "fase35_iso", "-tA", "-c",
                "SELECT max(version::numeric)||' ('||count(*)||' migraciones)' "
                "FROM flyway_schema_history WHERE success"])


def ask() -> tuple[int, dict | None]:
    payload = json.dumps({"question": QUESTION}).encode()
    request = urllib.request.Request(f"{ISO}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {token()}", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=300) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        return error.code, None
    except Exception:  # noqa: BLE001
        return 0, None


def pin(image_id: str) -> None:
    """Fija la imagen por ID en un override temporal y explicito (seccion 5.4)."""
    OVERRIDE.write_text(
        "# Generado por scripts/fase35_rollback_rollforward.py. Temporal y explicito.\n"
        "# La imagen se fija por ID, nunca por la etiqueta mutable `latest`.\n"
        "services:\n"
        "  backend-fase35:\n"
        f"    image: {image_id}\n", encoding="utf-8")
    subprocess.run([*COMPOSE, "-f", str(OVERRIDE), "up", "-d", "--no-deps", "backend-fase35"],
                   capture_output=True, text=True, encoding="utf-8")


def hop(label: str, image_id: str) -> None:
    print(f"\n== {label} ==")
    print(f"  fijando imagen {image_id[:26]}...")
    pin(image_id)
    ready = wait_ready()
    check("readiness = UP tras el salto", ready)
    if not ready:
        print(run(["docker", "logs", BACKEND, "--tail", "15"]))
        return

    running = run(["docker", "inspect", BACKEND, "--format", "{{.Image}}"])
    check("el contenedor corre EXACTAMENTE la imagen fijada", running == image_id,
          f"{running[:26]}...")

    info = deployment_info()
    print(f"  /actuator/info : gitCommit={info.get('gitCommit')} "
          f"buildTime={info.get('buildTime')}")
    print(f"                   chat={info.get('chatProvider')} "
          f"emb={info.get('embeddingProvider')} "
          f"dims={info.get('embeddingDimensions')} "
          f"tabla={info.get('vectorStoreIdentity')}")
    # Seccion 5.1: el rollback no cambia de proveedor.
    check("el proveedor sigue siendo local en ambos sentidos",
          info.get("chatProvider") == "ollama" and info.get("embeddingProvider") == "ollama",
          f"{info.get('chatProvider')}/{info.get('embeddingProvider')}")
    check("el espacio vectorial no cambia (1024d, bge-m3)",
          info.get("embeddingDimensions") == 1024, str(info.get("embeddingDimensions")))

    print(f"  flyway         : {flyway_version()}")

    status, body = ask()
    ok = status == 200 and body is not None
    check("una consulta RAG real responde tras el salto", ok,
          f"HTTP {status} modo={(body or {}).get('answerMode')} "
          f"citas={len((body or {}).get('sources') or [])}")


def main() -> int:
    print("=" * 78)
    print("FASE 35 bloque 10 - rollback y roll-forward EJECUTADOS (entorno AISLADO)")
    print("=" * 78)

    current_running = run(["docker", "inspect", BACKEND, "--format", "{{.Image}}"])
    latest = run(["docker", "inspect", "insurance-knowledge-assistant-backend:latest",
                  "--format", "{{.Id}}"])
    print(f"\nimagen en ejecucion al empezar : {current_running}")
    print(f"imagen actual (`latest`)       : {latest}")

    if current_running == latest:
        print("\nAviso: el contenedor ya corre la imagen actual. Se necesita una imagen anterior")
        print("distinta para demostrar el salto; abortando sin tocar nada.")
        return 2

    previous = current_running
    flyway_before = flyway_version()
    print(f"version de migracion de partida: {flyway_before}")

    # Seccion 5.5: una imagen anterior con migraciones posteriores no es un estado valido. Aqui
    # ambas imagenes comparten V1..V12, y se comprueba que la version no se mueve en ningun salto.
    hop("ROLL-FORWARD a la imagen actual", latest)
    check("la version de migracion no cambia al avanzar",
          flyway_version() == flyway_before, flyway_version())

    hop("ROLLBACK a la imagen anterior (por ID, no por `latest`)", previous)
    check("la version de migracion no cambia al volver atras",
          flyway_version() == flyway_before, flyway_version())

    hop("ROLL-FORWARD de nuevo: el entorno queda en la imagen actual", latest)

    OVERRIDE.unlink(missing_ok=True)
    print(f"\noverride temporal eliminado: {OVERRIDE.name}")

    print("\n== Integridad: el despliegue PRINCIPAL no se ha tocado ==")
    main_counts = run(["docker", "exec", "insurance-ai-postgres", "psql", "-U", "insurance_ai",
                       "-d", "insurance_ai", "-tA", "-c",
                       "SELECT (SELECT count(*) FROM documents)||'/'||"
                       "(SELECT count(*) FROM document_chunks)||'/'||"
                       "(SELECT count(*) FROM vector_store_bge_m3)"])
    check("corpus principal = 37/1661/1661", main_counts == "37/1661/1661", main_counts)

    print("\n" + "=" * 78)
    if failures:
        print(f"FALLOS: {len(failures)}")
        for failure in failures:
            print(f"  - {failure}")
        return 1
    print("Rollback y roll-forward ejecutados y verificados en ambos sentidos.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
