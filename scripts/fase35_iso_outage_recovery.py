#!/usr/bin/env python3
"""FASE 35 (bloque 6) - Indisponibilidad y recuperacion del modelo, medidas en vivo.

    python scripts/fase35_iso_outage_recovery.py

Que se demuestra y por que asi
------------------------------
Hace falta comprobar que al perder el modelo: `readiness` pasa a DOWN, `liveness` sigue UP, el
contenedor NO entra en bucle de reinicios, las peticiones reciben un error del contrato, y al
restablecer la conectividad el sistema se recupera **solo**.

No se puede hacer parando el Ollama del host: es un proceso del propietario del que dependen
otros trabajos. En su lugar, el entorno aislado (`docker-compose.fase35-iso.yml`) interpone un
proxy HTTP controlable, `fase35-iso-ollama-proxy`, entre SU backend y el Ollama del host. Parar
ese contenedor corta la conectividad de forma exacta y reversible; el Ollama del host no se toca
en ningun momento.

Ni mocks ni pruebas unitarias: esto habla con el backend real, en su contenedor real, con el
modelo real detras del proxy.

ALCANCE: solo el proyecto Compose `insurance-ai-fase35-iso`. No toca el despliegue principal, ni
sus datos, ni sus volumenes, ni otros proyectos. Al final comprueba que el corpus principal
sigue intacto.
"""

from __future__ import annotations

import json
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ISO = "http://localhost:8095"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai"
PROXY = "fase35-iso-ollama-proxy"
BACKEND = "fase35-iso-backend"
QUESTION = "¿Cuál es la franquicia de la cobertura de lunas?"

failures: list[str] = []


def check(label: str, ok: bool, detail: str = "") -> None:
    print(f"  [{'OK ' if ok else 'FALLA'}] {label}" + (f" - {detail}" if detail else ""))
    if not ok:
        failures.append(label)


def docker(*args: str) -> str:
    return subprocess.run(["docker", *args], capture_output=True, text=True,
                          encoding="utf-8").stdout.strip()


def health(group: str = "") -> str:
    path = f"/actuator/health/{group}" if group else "/actuator/health"
    try:
        with urllib.request.urlopen(ISO + path, timeout=15) as response:
            return json.load(response).get("status", "?")
    except urllib.error.HTTPError as error:
        # Actuator devuelve 503 con cuerpo cuando el estado es DOWN: el cuerpo es la respuesta.
        try:
            return json.load(error).get("status", f"HTTP {error.code}")
        except Exception:  # noqa: BLE001
            return f"HTTP {error.code}"
    except Exception as error:  # noqa: BLE001
        return type(error).__name__


def container_state() -> tuple[str, int]:
    out = docker("inspect", BACKEND, "--format", "{{.State.Health.Status}} {{.RestartCount}}")
    parts = out.split()
    return (parts[0], int(parts[1])) if len(parts) == 2 else ("?", -1)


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


def ask() -> tuple[int, dict | None]:
    payload = json.dumps({"question": QUESTION}).encode()
    request = urllib.request.Request(f"{ISO}/api/chat", data=payload, headers={
        "Authorization": f"Bearer {token()}", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=300) as response:
            return response.status, json.load(response)
    except urllib.error.HTTPError as error:
        try:
            return error.code, json.load(error)
        except Exception:  # noqa: BLE001
            return error.code, None
    except Exception as error:  # noqa: BLE001
        print(f"      excepcion de transporte: {type(error).__name__}")
        return 0, None


def wait_for(group: str, wanted: str, seconds: int) -> str:
    deadline = time.time() + seconds
    status = health(group)
    while status != wanted and time.time() < deadline:
        time.sleep(5)
        status = health(group)
    return status


def main() -> int:
    print("=" * 78)
    print("FASE 35 bloque 6 - indisponibilidad y recuperacion del modelo (entorno AISLADO)")
    print("=" * 78)

    # ---------------------------------------------------------------- 1. estado inicial
    print("\n== 1. Estado inicial ==")
    check("readiness = UP", health("readiness") == "UP", health("readiness"))
    check("liveness = UP", health("liveness") == "UP", health("liveness"))
    status, body = ask()
    baseline_ok = status == 200 and body is not None
    check("una consulta RAG real funciona", baseline_ok,
          f"HTTP {status} modo={(body or {}).get('answerMode')} "
          f"citas={len((body or {}).get('sources') or [])}")
    restarts_before = container_state()[1]
    print(f"  (reinicios del contenedor antes de la prueba: {restarts_before})")

    # ---------------------------------------------- 2. perdida de conectividad con Ollama
    print(f"\n== 2. Se detiene el proxy '{PROXY}' (el Ollama del host NO se toca) ==")
    docker("stop", PROXY)
    print(f"  proxy: {docker('inspect', PROXY, '--format', '{{.State.Status}}')}")

    readiness_down = wait_for("readiness", "DOWN", 60)
    check("readiness = DOWN", readiness_down == "DOWN", readiness_down)
    check("liveness sigue UP", health("liveness") == "UP", health("liveness"))

    status, body = ask()
    # Un error del contrato: codigo de error y traceId, no una traza ni un cuerpo vacio.
    contract = body is not None and "code" in (body or {})
    check("la peticion recibe un error controlado del contrato", status >= 500 and contract,
          f"HTTP {status} cuerpo={json.dumps(body, ensure_ascii=False)[:160] if body else None}")

    # ------------------------------------------------- 3. el contenedor no se desmorona
    print("\n== 3. El contenedor aguanta la caida de su dependencia ==")
    time.sleep(20)  # margen para que el healthcheck del contenedor se ejecute al menos una vez
    state, restarts_after = container_state()
    check("el contenedor sigue operativo (no 'restarting')", state != "restarting", state)
    check("no hay bucle de reinicios", restarts_after == restarts_before,
          f"reinicios {restarts_before} -> {restarts_after}")

    # -------------------------------------------------------- 4. restablecer y recuperar
    print(f"\n== 4. Se arranca de nuevo el proxy '{PROXY}' ==")
    docker("start", PROXY)
    readiness_up = wait_for("readiness", "UP", 120)
    check("readiness vuelve a UP por si solo", readiness_up == "UP", readiness_up)
    check("liveness nunca dejo de estar UP", health("liveness") == "UP", health("liveness"))

    print("\n== 5. Una consulta RAG real despues de la recuperacion ==")
    status, body = ask()
    recovered = status == 200 and body is not None
    check("responde correctamente tras la recuperacion", recovered,
          f"HTTP {status} modo={(body or {}).get('answerMode')} "
          f"citas={len((body or {}).get('sources') or [])}")
    if recovered and (body or {}).get("answerMode") == "DOCUMENT_GROUNDED":
        check("la respuesta recuperada trae citas verificables",
              len(body.get("sources") or []) > 0)

    # ------------------------------------------------------- 6. sin proveedores externos
    print("\n== 6. Ausencia de llamadas a proveedores externos ==")
    logs = docker("logs", BACKEND)
    external = [host for host in ("api.openai.com", "api.anthropic.com") if host in logs]
    check("ninguna traza de api.openai.com / api.anthropic.com", not external, str(external))
    env = docker("exec", BACKEND, "printenv", "INSURANCE_AI_LOCAL_ONLY")
    check("local-only activo en el backend aislado", env == "true", env)

    # --------------------------------------------------------- 7. corpus principal intacto
    print("\n== 7. Integridad del corpus PRINCIPAL (no se ha tocado) ==")
    main_counts = docker("exec", "insurance-ai-postgres", "psql", "-U", "insurance_ai",
                         "-d", "insurance_ai", "-tA", "-c",
                         "SELECT (SELECT count(*) FROM documents)||'/'||"
                         "(SELECT count(*) FROM document_chunks)||'/'||"
                         "(SELECT count(*) FROM vector_store_bge_m3)")
    check("corpus principal = 37/1661/1661", main_counts == "37/1661/1661", main_counts)
    iso_counts = docker("exec", "fase35-iso-postgres", "psql", "-U", "fase35_iso",
                        "-d", "fase35_iso", "-tA", "-c",
                        "SELECT (SELECT count(*) FROM documents)||'/'||"
                        "(SELECT count(*) FROM document_chunks)||'/'||"
                        "(SELECT count(*) FROM vector_store_bge_m3)")
    print(f"  (corpus aislado, desechable: {iso_counts})")

    print("\n" + "=" * 78)
    if failures:
        print(f"FALLOS: {len(failures)}")
        for failure in failures:
            print(f"  - {failure}")
        return 1
    print("Todas las comprobaciones del bloque 6 pasan.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
