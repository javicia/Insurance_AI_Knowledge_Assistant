# FASE 33 — Auditoría funcional de seguridad

## Conforme

- Authorization Code + PKCE (S256); sin sesión se redirige a Keycloak; logout termina la sesión SSO; error de credenciales genérico; renovación por refresh token correcta.
- Autorización de backend correcta para los cuatro roles (11 sondeos por rol): cada rol obtiene 200 solo en su ámbito y 403 en el resto; sin token, 401. Ocultar botones no es lo que protege: lo hace el backend.
- Prompt injection: 14/14 bloqueadas, con evento de seguridad visible en Audit.
- WAF: bloquea un patrón SQLi con 403 y un JSON mal formado con 400.
- Cabeceras: CSP restrictiva (`script-src 'self'`), `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy`.
- El detalle de Audit no muestra la pregunta ni datos personales.

## Defectos

F33-002 (falso grounding en consultas privadas), F33-005 (menú sin filtro por rol), F33-004 (403 oculto), F33-006 (500 por entrada vacía), F33-012 (mensajes de 403).

## Observaciones para decidir

- Access token, id token y **refresh token** se guardan en `sessionStorage`. Es lo habitual en una SPA pública, pero un XSS los expondría; la CSP actual lo mitiga.
- El backend (`:8080`) y el gateway (`:8082`) están publicados en el host, así que se puede llegar a ellos sin pasar por el WAF. El backend valida el JWT por sí mismo; conviene no publicar esos puertos fuera de desarrollo.
- Audit no muestra qué usuario hizo cada petición.
- Los límites de tasa del gateway (chat 60/min, evaluation 5/min) se vieron en cabeceras; no se forzó un 429.

No se probó: fuerza bruta, caducidad de sesión, escritura de governance, subida de ficheros maliciosos.
