# FASE 33 — Playwright exploratorio

La exploración se hizo a mano en Chrome; después se escribieron tests de regresión **que no se han ejecutado** (desde el entorno de la auditoría no hay acceso a `localhost` para Node). Pueden contener errores de selector; hay que lanzarlos y ajustarlos antes de fiarse de ellos.

- Suite: `e2e/audit/fase33-audit.spec.ts` (16 tests), configuración `e2e/playwright.audit.config.ts`.
- Ejecución: `cd e2e && npx playwright test -c playwright.audit.config.ts`.
- Está fuera de `testDir` de la suite principal, que no se ha tocado.
- Reutiliza `support/auth.ts` y `support/users.ts`. Solo hace preguntas de chat y GET.
- Resultado esperado hoy: en rojo salvo sorpresa, porque cada test reproduce un defecto abierto (F33-001 a 007, 011, 013, 014).

Sin test todavía: F33-008 (necesita consulta a la base), F33-009, F33-010 (no reproducible), F33-012, F33-015 a 018, y los errores 409/429/5xx/timeout con `page.route`.
