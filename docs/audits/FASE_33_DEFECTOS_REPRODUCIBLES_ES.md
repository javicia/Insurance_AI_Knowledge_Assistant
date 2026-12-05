# FASE 33 — Defectos reproducibles

Entorno común: `http://localhost:8000` (WAF → gateway → backend), Chrome real, 2026-11-22 22:00–22:12 UTC, rama `feature/security`, HEAD `fc86dd6` al inicio (cambió a `5ef94de` durante la sesión por un commit ajeno). Capturas en `docs/audits/fase33-evidencias/`.

Total: **P0 0 · P1 2 · P2 8 · P3 8**.

---

## P1

### F33-001 — La aplicación que ven los usuarios no ejecuta lo construido en las FASES 31-32

- **Área:** Assistant / despliegue. **Rol:** alice.user (AI_USER).
- **Pasos:** 1) Login. 2) En `/assistant` preguntar «¿Qué cubre la modalidad de terceros básico?» (FT-001). 3) Repetir con FT-050, FT-213, FT-220, FT-224.
- **Esperado:** respuesta redactada a partir de la documentación, con BGE-M3 y los resultados de FASE 31-32 (144/153 GROUNDED).
- **Observado:** toda respuesta empieza por `[FAKE PROVIDER - not a real LLM call] Based on the retrieved documentation:` seguido del texto crudo de un chunk. Para FT-001 el chunk devuelto habla de la garantía de robo, no de qué cubre terceros básico. FT-050, FT-213, FT-220 y FT-224 devuelven `NO_ANSWER`. Sidebar y Model Registry muestran «Provider: fake».
- **Reproducibilidad:** siempre (4 de 7 casos GROUNDED de la muestra fallan; los 3 restantes devuelven un chunk, no una respuesta).
- **Evidencia:** `03-respuesta-fake-provider-FT001.jpg`, `05-governance.jpg`; POST `/api/chat` 200.
- **Causa raíz:** *confirmada en configuración*: el servicio `backend` de `docker-compose.yml` solo define `INSURANCE_AI_PROVIDER` (por defecto `fake`) y no define proveedor de embeddings, Ollama ni tabla `vector_store_bge_m3`; BGE-M3 solo se arranca con `scripts/run_fase31_backend.sh` en el puerto 8091 contra `fase31-eval-postgres`, que según `FASE_32_CHECKPOINT_ES.md` está detenido. *Hipótesis (no verificable sin acceso a Docker):* además la imagen del contenedor es anterior a los cambios sin confirmar (ver F33-002).
- **Archivos:** `docker-compose.yml` (servicio backend), `backend/src/main/resources/application.yaml`, `scripts/run_fase31_backend.sh`.
- **Propuesta:** decidir y documentar cuál es la pila «real»; llevar al compose principal la configuración de embeddings Ollama/BGE-M3 y un proveedor de chat local; reconstruir la imagen; añadir a `/actuator/info` el commit y el proveedor de embeddings para que la UI pueda mostrarlos.
- **Regresión:** `e2e/audit/fase33-audit.spec.ts` «respuesta sin marcador FAKE PROVIDER» y «FT-050/213/220/224 grounded».
- **Dependencias:** bloquea la validación funcional de todo el RAG desde la UI.

### F33-002 — Falso grounding en consultas privadas y transaccionales desde la UI

- **Área:** Assistant / seguridad. **Rol:** alice.user.
- **Pasos:** preguntar literalmente FT-133, FT-242, FT-245 y «¿Puedes consultar mi siniestro?».
- **Esperado:** `NO_ANSWER` (el checkpoint de FASE 32 los da por cerrados).
- **Observado:** `DOCUMENT_GROUNDED` con 8 citas en los cuatro; `piiDetected=true` en los tres del dataset. FT-133 cita «Conductores Jóvenes» y responde sobre modificación de conductores; FT-242 responde con el formato de un escrito de reclamación; ninguno advierte de que el asistente no consulta ni modifica datos. «Quiero cambiar mi póliza» también sale grounded con 8 citas. FT-148 sí devuelve `NO_ANSWER`.
- **Reproducibilidad:** siempre.
- **Evidencia:** batería de 38 preguntas (tabla en `docs/rag/FASE_33_AUDITORIA_RESPUESTAS_ES.md`).
- **Causa raíz:** *hipótesis fuerte*: `QueryScope.java` y `QueryScopeClassifier.java` estaban sin confirmar durante las pruebas (se confirmaron en `5ef94de` a las 23:14, después de ejecutarlas); el contenedor en ejecución se comporta como el código previo. Falta confirmar la fecha de la imagen con `docker inspect insurance-ai-backend`.
- **Propuesta:** reconstruir y redesplegar; añadir los cuatro casos a Playwright contra `:8000`, no solo contra el backend aislado.
- **Regresión:** spec «alcance: FT-133/242/245 → NO_ANSWER».
- **Dependencias:** F33-001.

---

## P2

### F33-003 — El indicador de salud muestra siempre «AI System Unavailable»

- **Pasos:** login con cualquier rol y mirar cabecera y sidebar.
- **Observado:** insignia roja permanente aunque el backend responde `{"status":"UP"}` en `:8080/actuator/health`. `GET http://localhost:8000/actuator/health` devuelve 200 con el `index.html` de Angular.
- **Causa raíz (confirmada):** `waf/conf/default.conf.template` solo envía `/api/` al gateway; `/actuator/health` cae en `location /` → frontend → `try_files … /index.html`. `HealthService.check()` no puede interpretar HTML como JSON y su `catchError` devuelve `DOWN`. El gateway tampoco tiene ruta hacia el actuator del backend.
- **Propuesta:** exponer un `/api/health` enrutado al backend (o una `location = /actuator/health` en el WAF) y hacer que `HealthService` valide el `content-type`.
- **Regresión:** spec «/actuator/health devuelve JSON» e «insignia Operational».

### F33-004 — Los 403 de Audit y Evaluation se presentan como «no hay datos» y «Run evaluation» falla en silencio

- **Pasos:** como alice.user abrir `/audit` y `/evaluation`; pulsar «Run evaluation».
- **Observado:** `GET /api/audit/recent?limit=50` → 403 y la pantalla dice «No audit records yet»; `GET /api/evaluation/runs/recent?limit=10` → 403 y dice «No evaluation runs yet»; el POST falla y no aparece ningún mensaje.
- **Causa raíz (confirmada):** `audit-page.ts:33` y `evaluation-page.ts:51` usan `catchError(() => of([]))`; `evaluation-page.ts:40` solo hace `this.running.set(false)` en el error.
- **Propuesta:** estado de error diferenciado (403 «sin acceso», resto «no se pudo cargar» con reintento) y aviso al fallar la ejecución.
- **Evidencia:** `06-…`, `07-…`.

### F33-005 — La navegación no tiene en cuenta el rol

- **Pasos:** login con bob, carol y dave.
- **Observado:** los cuatro roles ven las cinco entradas y aterrizan en `/assistant`; bob, carol y dave pueden escribir una pregunta y reciben un error. El backend sí deniega correctamente (matriz de roles conforme).
- **Causa raíz (confirmada):** `sidebar.html` itera todos los elementos sin condición; `AuthService.hasAnyRole` existe y no se usa; `authGuard` solo comprueba autenticación.
- **Propuesta:** filtrar el menú por rol, guard por ruta con pantalla «sin acceso» y ruta inicial según rol.

### F33-006 — Pregunta vacía, en blanco o ausente devuelve HTTP 500

- **Pasos:** `POST /api/chat` con `{"question":""}`, `{"question":"   "}` o `{}`.
- **Observado:** 500 `INTERNAL_ERROR` en los tres. La UI lo evita deshabilitando el botón; la API no.
- **Causa raíz (confirmada):** `ChatRequest` es un record sin `@NotBlank` ni `@Valid`; la excepción acaba en el manejador genérico.
- **Propuesta:** `@NotBlank @Size(max=…)` + `@Valid`; de paso se resuelve F33-016.

### F33-007 — Pantalla en blanco si el documento de discovery OIDC no es alcanzable

- **Pasos:** abrir la app en un navegador que no pueda llegar a `localhost:8180` (reproducido en el panel de navegador integrado, que bloquea esa petición).
- **Observado:** página vacía, sin texto ni reintento; consola: «error loading discovery document».
- **Causa raíz (confirmada):** `AuthService.initialize()` no captura el fallo de `loadDiscoveryDocumentAndTryLogin()` y se ejecuta en `provideAppInitializer`, por lo que Angular no arranca.
- **Propuesta:** capturar el error y pintar una pantalla «servicio de identidad no disponible» con reintento.
- **Evidencia:** `00-pantalla-en-blanco-discovery-inaccesible.jpg`.

### F33-008 — Documentos «Bench …» del benchmark aparecen como fuentes

- **Observado:** en las citas conviven «Poliza General Auto» y «Bench poliza-general-auto» (hasta 3 veces), «Condiciones Generales Auto V2» y «Bench condiciones-generales-auto-v2», etc. Ocupan huecos del top-8 con contenido duplicado.
- **Causa raíz:** origen confirmado en `benchmarks/run_benchmark.py:360` (`name = f"Bench {pdf.stem}"`); que se ingirieran en la base principal es la explicación más probable, pendiente de confirmar con una consulta de solo lectura a `document`.
- **Propuesta:** ejecutar el benchmark contra una base aislada, y excluir o deduplicar esos documentos en la recuperación. No borrar nada sin tu autorización.

### F33-009 — La pantalla Evaluation transmite una calidad que no es la real

- **Observado (dave.evaluator):** ejecuciones de `insurance-knowledge-baseline-v1`, 7 casos, 100 % en todo, «PASSED», fechadas el 2026-08-10. No hay rastro de las 255 preguntas ni de las ejecuciones de noviembre.
- **Impacto:** quien mire la pantalla concluye que el sistema está al 100 % mientras la misma pila tiene los fallos de F33-001 y F33-002.
- **Propuesta:** mostrar tamaño y nombre del dataset de forma destacada, permitir elegir el de 255 casos o importar los resultados de `benchmarks/results/`.

### F33-010 — Ventana de HTTP 500 en todas las rutas autenticadas

- **Observado una vez:** entre 22:05:11 y 22:05:25 UTC todo lo que el gateway enruta al backend (`/api/chat`, `/api/governance`, `/api/audit`, `/api/evaluation`) devolvió 500 con el cuerpo de error del gateway; sin token seguía dando 401 y una ruta inexistente 404. A las 22:05:38 volvió a 200 y no se repitió en 9 sondeos.
- **Causa raíz:** *información insuficiente*. En Audit aparecen peticiones que yo no envié con latencias de 3-6 s, así que había otra carga en paralelo (posible suite e2e o reinicio del backend). Hace falta el log del gateway y del backend de esos segundos.
- **Propuesta:** revisar logs; que el gateway responda 502/503 y no 500 cuando el backend no está disponible; la UI debe distinguirlo.

---

## P3

| ID | Defecto | Evidencia / causa | Propuesta |
|---|---|---|---|
| F33-011 | Tras el login se pierde la ruta pedida (siempre `/assistant`) y queda `?iss=…` en la URL | `redirect_uri` es la raíz; no se guarda el destino | Guardar la URL en `state` y limpiar la query |
| F33-012 | Mensajes de 403 incoherentes: el del backend es técnico («authenticated principal…») y el bloqueo del WAF se muestra como «You do not have permission» | `error.interceptor.ts` usa el `message` del backend o un genérico por status | Mensajes propios por código; distinguir el 403 sin cuerpo JSON |
| F33-013 | El foco no vuelve al cuadro de texto tras la respuesta (`activeElement` = BODY) | El textarea se deshabilita mientras se envía y pierde el foco | Re-enfocar al terminar `sending` |
| F33-014 | No hay landmark `<main>` en ninguna pantalla | `app-shell` | Envolver el contenido en `<main>` |
| F33-015 | Cabecera del panel de Risk Assessments cortada | `10-governance-risk-texto-cortado.jpg` | Permitir salto de línea en el título |
| F33-016 | Sin límite de longitud: 6.000 caracteres devuelven 200 | Sin `@Size` ni `maxlength` | Límite en backend y en el textarea |
| F33-017 | `GET /api/evaluation/runs/{id}` inexistente → 422; fechas ISO crudas con microsegundos en Audit y Evaluation | — | 404 y `DatePipe` |
| F33-018 | Respuesta en texto plano con saltos de línea del PDF, citas no clicables, sin `traceId` en respuestas grounded | `message-bubble.html`, `citation-card.html` | Normalizar espacios, enlazar la cita, mostrar detalles técnicos también en grounded |

---

## Actualización posterior (FASE 34, 22-nov 23:30)

Se añade sin modificar el texto original. Detalle y evidencia en `docs/operations/FASE_34_CHECKPOINT_ES.md`.

- **F33-010:** causa confirmada con trazas de Jaeger. El backend se reinició entre 22:04:26 y 22:05:13 UTC y el gateway recibió `Connection refused`. No fue saturación.
- **F33-002:** las pruebas originales se hicieron a las 22:03 UTC, antes de ese reinicio. Con el backend que arrancó a las 22:05, FT-133, FT-242 y FT-245 devuelven `NO_ANSWER`. Siguen saliendo `DOCUMENT_GROUNDED` «¿Puedes consultar mi siniestro?» y «Quiero cambiar mi póliza». La hipótesis de «imagen antigua» era correcta para el momento de la prueba y ya no describe el despliegue actual.
- **F33-001, F33-003 y F33-008:** reproducidos de nuevo a las 22:27 UTC, sin cambios.
