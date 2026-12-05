# FASE 33 — Evidencias

Capturas en `docs/audits/fase33-evidencias/` (solo usuarios de prueba, sin tokens ni contraseñas):

| Fichero | Qué muestra |
|---|---|
| 00-pantalla-en-blanco-discovery-inaccesible.jpg | F33-007 |
| 01-login-keycloak.jpg | Redirección a login |
| 02-assistant-inicial-alice.jpg | Estado inicial e insignia «Unavailable» (F33-003) |
| 03-respuesta-fake-provider-FT001.jpg | F33-001, F33-008 |
| 04-documents.jpg | Pantalla Documents |
| 05-governance.jpg | Governance, proveedor fake |
| 06 y 07 | F33-004 |
| 08-blocked-y-no-answer.jpg | Render de BLOCKED y NO_ANSWER |
| 09-waf-403-mensaje-permiso.jpg | F33-012 |
| 10-governance-risk-texto-cortado.jpg | F33-015 |
| 11-login-credenciales-invalidas.jpg | Error de login |
| 12, 13 | Audit como auditor y detalle |
| 14-evaluation-evaluador.jpg | F33-009 |

## Datos HTTP relevantes

- `GET :8000/actuator/health` → 200 `text/html` (index.html). `GET :8080/actuator/health` → `{"groups":["liveness","readiness"],"status":"UP"}`.
- 500 transitorios (F33-010), requestId del gateway: `81c9ca0e-2287`, `1bc5e4b2-2288`, `b11a530b-2289`, `062a8685-2290`, `1f88fa14-2292`, `fe894099-2293` (22:05:16–22:05:25 UTC).
- Carga inicial tras login: TTFB 293 ms, DOM interactivo 380 ms, load 512 ms (una muestra).

## Huella de la auditoría en los datos

Se generaron unos 50 registros de auditoría de chat (preguntas de prueba) y eventos de login/logout en Keycloak. No se subieron documentos, no se ejecutaron evaluaciones ni escrituras de governance, y no se tocó la base de datos.

No hay trazas Playwright: los tests nuevos no se ejecutaron.
