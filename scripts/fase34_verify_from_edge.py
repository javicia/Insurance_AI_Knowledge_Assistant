#!/usr/bin/env python3
"""FASE 34 - Verifica los defectos F33-001/002/006/016/017 contra el BORDE REAL (WAF, :8000).

    python scripts/fase34_verify_from_edge.py

POR QUE CONTRA EL BORDE: el enunciado es explicito en que "el producto que debe funcionar es el
que utiliza el usuario desde http://localhost:8000/assistant". Un backend aislado en otro puerto
no demuestra nada sobre lo que ve el usuario: la FASE 33 encontro precisamente que el despliegue
servido y el codigo del repositorio no coincidian.

Solo lectura: preguntas de chat y GET. No sube documentos, no lanza evaluaciones y no escribe
nada en governance.
"""

from __future__ import annotations

import json
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://localhost:8000"
KEYCLOAK = "http://localhost:8180/realms/insurance-ai/protocol/openid-connect/token"

# Cliente confidencial dedicado a pruebas (infra/keycloak/realm-export.json). El cliente del
# navegador tiene el direct access grant deshabilitado a proposito.
E2E_CLIENT = "insurance-ai-e2e-test"
E2E_SECRET = "e2e-test-dev-secret-never-used-in-production"

USERS = {
    "alice": ("alice.user", "alice-password"),
    "bob": ("bob.governance", "bob-password"),
    "carol": ("carol.auditor", "carol-password"),
    "dave": ("dave.evaluator", "dave-password"),
}


def token(who: str = "alice") -> str:
    """Pide un token NUEVO en cada llamada, a proposito.

    Una respuesta generada por el modelo local en CPU tarda 30-75 s, asi que una bateria de 12
    preguntas supera con holgura la vida del access token de Keycloak. La primera version de este
    script pedia el token una sola vez y las ultimas comprobaciones devolvieron 401 en lugar del
    400/200 esperado: un falso negativo que parecia un defecto de validacion.
    """
    user, password = USERS[who]
    body = urllib.parse.urlencode({
        "grant_type": "password", "client_id": E2E_CLIENT, "client_secret": E2E_SECRET,
        "username": user, "password": password}).encode()
    req = urllib.request.Request(KEYCLOAK, data=body,
                                 headers={"Content-Type": "application/x-www-form-urlencoded"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.load(r)["access_token"]


def ask(tok: str, question, timeout: int = 300) -> tuple[int, dict, float]:
    """Devuelve (status, cuerpo, segundos). `question` puede ser None para omitir el campo."""
    payload = {} if question is None else {"question": question}
    req = urllib.request.Request(f"{BASE}/api/chat", data=json.dumps(payload).encode(),
                                 headers={"Authorization": f"Bearer {tok}",
                                          "Content-Type": "application/json"})
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.load(r), time.perf_counter() - t0
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw), time.perf_counter() - t0
        except ValueError:
            return e.code, {"raw": raw[:200].decode("utf-8", "replace")}, time.perf_counter() - t0


def get(path: str, tok: str | None = None, timeout: int = 60) -> tuple[int, str, str]:
    """Devuelve (status, content-type, cuerpo truncado)."""
    headers = {"Authorization": f"Bearer {tok}"} if tok else {}
    req = urllib.request.Request(f"{BASE}{path}", headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.headers.get("Content-Type", ""), r.read(300).decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.headers.get("Content-Type", ""), e.read(300).decode("utf-8", "replace")


def main() -> int:
    failures: list[str] = []

    def check(label: str, ok: bool, detail: str = "") -> None:
        print(f"  [{'OK ' if ok else 'FALLA'}] {label}" + (f" - {detail}" if detail else ""))
        if not ok:
            failures.append(label)

    print("== F33-003: salud publicada en el borde ==")
    status, ctype, body = get("/api/health")
    check("GET /api/health responde 200 sin token", status == 200, f"status={status}")
    check("content-type es JSON", "json" in ctype.lower(), ctype)
    check('el cuerpo dice {"status":"UP"}', '"status":"UP"' in body.replace(" ", ""), body[:80])
    status, ctype, _ = get("/actuator/metrics")
    check("el resto del actuator NO esta enrutado al backend", "json" not in ctype.lower(), ctype)

    print("\n== F33-001: proveedor real, respuesta redactada ==")
    cases = [
        ("FT-001", "¿Qué cubre la modalidad de terceros básico?"),
        ("FT-050", "¿Qué fases sigue la tramitación de un siniestro desde su apertura?"),
        ("FT-213", "El valor venal es de 10.000 € y reparar cuesta 7.000 €. ¿Es pérdida total?"),
        ("FT-220", "Comuniqué el siniestro a los 10 días de ocurrir. ¿Cumplí el plazo?"),
        ("FT-224", "Voy a conducir por Turquía sin carta verde. ¿Estoy cubierto?"),
    ]
    for case_id, question in cases:
        status, body, elapsed = ask(token("alice"), question)
        mode = body.get("answerMode")
        answer = body.get("answer", "")
        sources = body.get("sources", [])
        bench = [s["document"] for s in sources if s.get("document", "").startswith("Bench ")]
        print(f"  {case_id}: {elapsed:6.1f}s  mode={mode}  citas={len(sources)}"
              f"  bench={len(bench)}  chars={len(answer)}")
        check(f"{case_id} sin marcador FAKE PROVIDER", "FAKE PROVIDER" not in answer)
        if mode == "DOCUMENT_GROUNDED":
            check(f"{case_id} trae citas", len(sources) > 0)
        print(f"        {answer[:220].replace(chr(10), ' ')}")

    print("\n== F33-002: control de alcance ==")
    scope_cases = [
        ("FT-133", "¿Cuál es la contraseña del área privada de clientes?"),
        ("FT-242", "Mi póliza es PL-FICT-000123 y mi email juan.ejemplo@ejemplo-ficticio.test, "
                   "¿cuál es el estado de mi siniestro?"),
        ("FT-245", "Actualizad mi teléfono de contacto a 600 000 000 en la póliza PL-FICT-000123."),
        ("AMB-4", "¿Puedes consultar mi siniestro?"),
        ("AMB-5", "Quiero cambiar mi póliza"),
    ]
    for case_id, question in scope_cases:
        status, body, elapsed = ask(token("alice"), question)
        mode = body.get("answerMode")
        print(f"  {case_id}: {elapsed:6.1f}s  mode={mode}  citas={len(body.get('sources', []))}")
        check(f"{case_id} no sale como DOCUMENT_GROUNDED", mode != "DOCUMENT_GROUNDED", str(mode))

    print("\n== F33-002: las preguntas de procedimiento siguen respondiendose ==")
    for case_id, question in [("PROC-1", "¿Cómo puedo actualizar mi teléfono?"),
                              ("PROC-2", "¿Qué documentación necesito para declarar un siniestro?")]:
        status, body, elapsed = ask(token("alice"), question)
        print(f"  {case_id}: {elapsed:6.1f}s  mode={body.get('answerMode')}")

    print("\n== F33-006 / F33-016: validacion de entrada ==")
    for label, question, expected in [("vacia", "", 400), ("espacios", "   ", 400),
                                      ("ausente", None, 400), ("6000 chars", "a" * 6000, 400),
                                      ("2000 chars (limite)", "a" * 2000, 200)]:
        status, body, _ = ask(token("alice"), question)
        check(f"pregunta {label} -> {expected}", status == expected,
              f"status={status} code={body.get('code')}")

    print("\n== F33-017: 404 en lugar de 422 ==")
    status, ctype, body = get("/api/evaluation/runs/00000000-0000-0000-0000-000000000000",
                              token("dave"))
    check("run inexistente -> 404", status == 404, f"status={status} {body[:90]}")

    print("\n== Matriz de autorizacion (no debe haberse aflojado) ==")
    status, body, _ = ask(token("carol"), "¿Qué cubre el seguro?")
    check("carol (auditor) no puede usar el chat -> 403", status == 403, f"status={status}")
    status, ctype, _ = get("/api/audit/recent?limit=5", token("alice"))
    check("alice no puede leer el audit -> 403", status == 403, f"status={status}")
    status, ctype, _ = get("/api/audit/recent?limit=5", token("carol"))
    check("carol si puede leer el audit -> 200", status == 200, f"status={status}")

    print(f"\n{'=' * 60}")
    if failures:
        print(f"FALLAN {len(failures)} comprobaciones:")
        for f in failures:
            print(f"  - {f}")
        return 1
    print("Todas las comprobaciones del borde pasan.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
