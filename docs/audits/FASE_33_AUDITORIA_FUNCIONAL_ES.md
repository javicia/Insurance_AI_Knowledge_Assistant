# FASE 33 — Auditoría funcional (resumen)

Fecha: 2026-11-22. Rama `feature/security`. HEAD `fc86dd6` al empezar; al terminar era `5ef94de`, un commit ajeno a esta auditoría hecho durante la sesión. La auditoría no hizo commit ni push.

## Estado general: RED

La interfaz en `http://localhost:8000` funciona como aplicación (login, navegación, cuatro roles, guardarraíl de inyección), pero el asistente que sirve **no es el de las FASES 31-32**: usa el proveedor `fake`, devuelve chunks crudos y mantiene tres de los cuatro falsos grounding que el checkpoint de FASE 32 da por cerrados. Detalle en `FASE_33_DEFECTOS_REPRODUCIBLES_ES.md` (F33-001, F33-002).

## Cómo se probó

- Navegador real: Chrome con la extensión de Claude. El panel de navegador integrado no sirve para esta app: bloquea la petición a `localhost:8180` y deja la pantalla en blanco (de ahí salió F33-007).
- Cuentas: las cuatro de prueba de `e2e/support/users.ts`.
- Ruta efectiva verificada: navegador → WAF nginx/ModSecurity (`:8000`) → `/api/` al gateway (`:8082`) → backend (`:8080`); todo lo demás, al contenedor frontend. Keycloak en `:8180`.

## Cobertura

94 pruebas: 47 PASS, 25 FAIL, 4 BLOCKED, 11 NOT TESTED, 7 NOT IMPLEMENTED (ver `FASE_33_MATRIZ_PRUEBAS_ES.md`). 6 pantallas descubiertas y recorridas (ver `FASE_33_INVENTARIO_PANTALLAS_ES.md`).

## Lo que no se pudo hacer

- **Docker, PostgreSQL, Kafka y Ollama**: sin shell en el host Windows; solo se comprobaron por HTTP el WAF, el backend y Keycloak.
- **Subida de documentos y «Run evaluation» con permiso**: escribirían en el corpus y la base reales; la UI no apunta a ningún entorno aislado.
- **Responsive**: la ventana de Chrome no se redimensionó. Solo escritorio 1920×889.
- **Errores 409/429/5xx/timeout en la UI**: requieren interceptación de red; quedan escritos como tests en `e2e/audit/` sin ejecutar.
- **GENERAL_AI_UNVERIFIED**: no ejercitado.
- Durante la sesión hubo tráfico ajeno contra el mismo backend (visible en Audit), lo que afecta a los tiempos y quizá a F33-010.

## Estado de FASE 32 según lo observado

| Punto | En el repositorio | En la app de `:8000` |
|---|---|---|
| Control de alcance (FT-133/242/245) | Código presente (confirmado en `5ef94de`), 52 tests | **No activo** |
| FT-148 | Abierto según checkpoint | NO_ANSWER (correcto aquí) |
| BGE-M3 | Adaptador y migración V10 añadidos | **No activo** (proveedor fake) |
| Nueve falsos NO_ANSWER / multidocumento | Sin evidencia de cierre | FT-213/220/224 siguen en NO_ANSWER |
| Resiliencia Kafka, cold start Ollama, rollback, observabilidad | No auditado | No auditable desde el navegador |
