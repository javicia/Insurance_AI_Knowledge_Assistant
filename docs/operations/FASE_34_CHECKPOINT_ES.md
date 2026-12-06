# FASE 34 — Checkpoint

> **Cómo leer este documento.** La sección «ESTADO VIGENTE» es la única autoritativa. Todo lo que
> viene después, bajo «HISTÓRICO», son las actualizaciones por bloque en el orden en que se
> hicieron: se conservan porque documentan decisiones y mediciones, pero **contienen estados
> intermedios ya superados**. Si algo ahí contradice el estado vigente, manda el estado vigente.

---

# ESTADO VIGENTE (2026-12-06)

| Elemento | Valor |
|---|---|
| Rama | `feature/functionalities` |
| HEAD | `8907794` (del propietario) |
| Commit / push de Claude | **Ninguno** |
| Identidad del build desplegado | `8907794-fase34-dirty` — el sufijo marca que la imagen incluye cambios del árbol de trabajo que **no** están en ese commit |
| Corpus | **37 documentos / 37 versiones / 1.661 chunks / 1.661 vectores bge-m3** |
| Proveedor de chat | `ollama` + `llama3.2:3b` |
| Proveedor de embeddings | `ollama` + `bge-m3:latest`, digest `790764642607…`, 1.024 dims, coseno |
| Tabla activa | `vector_store_bge_m3` |
| Postura | `INSURANCE_AI_LOCAL_ONLY=true` — el backend no arranca con un proveedor comercial |
| `OPENAI_API_KEY` | retirada de `.env`; **revocación pendiente del propietario** |

## Bloques, estado final

| Bloque | Estado | Evidencia |
|---|---|---|
| A — Benchmark previo | **CERRADO** | 255 casos, 0 omitidos, 0 duplicados, 0 errores. Exactitud 0,9647, **0 falsos grounding** |
| B — Borrado Bench autorizado | **EJECUTADO** | 10 precondiciones + dry-run + COMMIT. 44→37 docs, 2.037→1.661 chunks, 0 huérfanos, 0 marcadores residuales |
| B.6 — Prevención | **CERRADO** | La válvula de escape hacia `waf` se **eliminó**, no se endureció |
| C — FT-090 | **CORREGIDO Y VERIFICADO** | Test que falla sin el fix; en el borde pasa de `NO_ANSWER` a `DOCUMENT_GROUNDED` con 8 citas |
| C — FT-148 (regresión nueva) | **CORREGIDO Y VERIFICADO** | Regresó al limpiar el corpus; corregido con la regla de lexema ausente. `NO_ANSWER`, 0 citas |
| E — Identidad de embeddings | **CERRADO** | 7 campos, V12, `EmbeddingIdentityGuard`, 17 tests. Digest real registrado en la BD |
| F — Seguridad documental | **PARCIAL** | Garantía estructural probada (10 fixtures, 5 tests). Conducta del modelo real **no medida** |
| G — Kafka y resiliencia | **CERRADO** | 7/7 contra broker aislado. Primera ejecución en 6 fases |
| H — Concurrencia | **PARCIAL** | Ingesta concurrente probada (4 documentos en paralelo) dentro del bloque G. Sin pruebas de carga ni backpressure |
| I — Observabilidad por etapa | **CERRADO** | 9 temporizadores, 4/4 tests, incluido uno que prohíbe etiquetas de cardinalidad alta |
| J — Ollama y UX | **PARCIAL** | Keep-alive de cliente, timeouts medidos (94,7 s en frío). Sin revisión de presupuestos diferenciados por salto |
| K — Evaluation 255 en la UI | **NO HECHO** | La pantalla declara su alcance (7 casos) pero no integra los 255 |
| L — Escritura aislada | **NO HECHO** | — |
| M.1–M.4 — Contradicciones de rollback | **CERRADAS** | Las cuatro reconciliadas en `FASE_34_DESPLIEGUE_Y_ROLLBACK_ES.md` §5 |
| M.5 — Rollback ejecutado | **NO EJECUTADO** | Los dos guards que lo hacen correcto sí están probados (17 tests) |
| O — Regresión | **CERRADA** | backend **592**, gateway **19**, Vitest **69**, build OK, Playwright **48 + 16**, borde exit 0 |
| O — Benchmark final | **EN EJECUCIÓN** | `benchmarks/results/fase34_final_255.log` |
| P — Despliegue final | **HECHO Y VERIFICADO** | `/actuator/info` coherente; `/api/health` 200 JSON; corpus íntegro |

## Defectos que introduje en esta fase y cómo salieron

Ninguno se detectó leyendo código:

1. **Recuento del respaldo falso** (896 donde hay 376): contaba líneas y `content` lleva saltos de PDF.
2. **`CAPABILITY_REQUEST_TO_SYSTEM` demasiado ancha** + reordenamiento mal hecho.
3. **Dos aserciones frágiles** en el test de inyección.
4. **Conclusión falsa impresa** por `fase34_threshold_diagnosis.py`.
5. **`HealthService` comprobaba `application/json` literal**; el actuator envía `…+json`.
6. **`effect` en lugar de `afterRenderEffect`** para devolver el foco: leía bien y no hacía nada.
7. **Semilla inventada en V12** (`model='fake-v1'`): el guard la rechazó, el adaptador informa
   `hashing-bag-of-words`. Corregido eliminando la semilla — el guard registra la identidad real.
8. **`corpus_chunk_count` quedaba a 0** en el primer arranque.

## Pendiente del propietario

1. **Revocar la `OPENAI_API_KEY`** en la plataforma de OpenAI.
2. Revisar consumo/facturación de esa clave por el periodo en que estuvo en uso.

---

# HISTÓRICO

Actualizar al cerrar cada bloque. Estados: `PENDIENTE` · `EN CURSO` · `LISTO PARA VERIFICAR EN NAVEGADOR` · `VERIFICADO` · `RECHAZADO` · `BLOQUEADO`.

## Estado

| Elemento | Valor |
|---|---|
| Fecha de inicio | 2026-11-22 23:25 (Europe/Madrid) |
| Última actualización | 2026-11-23 10:30 (Europe/Madrid) |
| Rama | `feature/functionalities` |
| HEAD | `5ef94de` (del propietario) |
| Commit / push de Claude | **Ninguno** |
| Datos originales | **44 documentos / 44 versiones / 2.037 chunks** en `vector_store` — reverificados antes y después del redespliegue, sin cambios |
| Datos nuevos (aditivos) | `vector_store_bge_m3`: **2.037 vectores de 1.024 dimensiones** (la tabla estaba vacía antes de esta fase) |
| Despliegue | **Verificado en `:8000`.** `/actuator/info`: `chatProvider=ollama`, `embeddingProvider=ollama`, `1024d`, `vector_store_bge_m3` |
| Pendiente de tu decisión | 2 cosas: los 7 documentos `Bench …` (bloque H) y rotar la `OPENAI_API_KEY` de `.env` |

## Bloques

| Bloque | Defectos | Estado | Evidencia / qué falta |
|---|---|---|---|
| A — Pre-flight e identidad | — | **CERRADO** | `/actuator/info` responde la identidad efectiva; delató el `chatProvider=fake` residual |
| B — Proveedor real | F33-001 | **CERRADO Y VERIFICADO** | FT-001/213/220/224 → `DOCUMENT_GROUNDED` redactado con 8 citas desde `:8000`. FT-050 sigue abierto (falso NO_ANSWER conocido) |
| C — Alcance | F33-002 | **CERRADO Y VERIFICADO** | 5/5 rechazados, **0 falsos grounding**; 4/4 preguntas legítimas siguen respondiéndose |
| D — Salud | F33-003 | **CERRADO Y VERIFICADO** | `/api/health` → 200 JSON `{"status":"UP"}`; insignia «AI System Operational» |
| E — RBAC Angular | F33-004, 005, 012 | **CERRADO** | Playwright: el menú de `carol.auditor` no ofrece el asistente; un 403 no se muestra como lista vacía |
| F — Validación de chat | F33-006, 016 | **CERRADO Y VERIFICADO** | 4 entradas inválidas → 400 `VALIDATION_FAILED`; el límite exacto (2.000) → 200 |
| G — Fallo OIDC | F33-007 | **CERRADO** | Playwright abortando el discovery: mensaje y reintento, no página en blanco |
| H — Duplicados Bench | F33-008 | **CAUSA CORREGIDA; DATOS PENDIENTES** | 7 docs / 376 chunks (18 %). En FT-220, **4 de 8 citas** eran `Bench`. **Requiere tu autorización** |
| I — Evaluation | F33-009 | **PARCIAL** | Declara el alcance del dataset; no se añadió importar los 255 casos |
| J — 500 transitorios | F33-010 | **CERRADO** | 503/504 con 6 tests, dos de ellos negativos |
| K — UX y accesibilidad | F33-011, 013, 014, 015, 017, 018 | **CERRADO** (015 y 018 pendientes de tu revisión visual) | Playwright: deep link, foco, `<main>`. 404 verificado en el borde |
| L — FT-148 | — | **NO ABORDADO** | Sigue el riesgo del caso «pedrisco»→«granizo» |
| M — Identidad de embeddings | — | **NO ABORDADO** | Faltan 4 de 7 campos |
| N — Kafka | — | **NO EJECUTADO** | Quinta fase consecutiva |
| O — Ollama y observabilidad | — | **PARCIAL** | Timeouts y keep-alive corregidos y medidos (carga en frío 94,7 s); sin health checks diferenciados ni observabilidad por etapa |
| P — Entorno aislado de escritura | — | **NO EJECUTADO** | — |
| Q — Playwright | — | **CERRADO** | **48/48** principal + **16/16** auditoría, exit 0 |
| R — Benchmark 255 | — | **EN EJECUCIÓN** | 1,67 casos/min medidos; primera vez con generación real |
| S — Despliegue final | — | **HECHO** | 4 imágenes selladas y desplegadas; datos 44/44/2.037/2.037 antes y después |

---

## Bloque A — reconciliación (HECHO)

Dos hallazgos, ambos medidos sobre el despliegue en ejecución:

**A.1 — Quién reinició el backend a las 22:05 UTC: yo, en la FASE 32.** `docker inspect` daba
`Created: 2026-11-22T22:04:12Z`, que coincide exactamente con el redespliegue de FASE 32 y cae
**dentro** de la ventana de la auditoría de FASE 33 (22:00–22:12 UTC). Esto explica por sí solo por
qué la auditoría observó el comportamiento anterior al control de alcance en F33-002, y cierra la
hipótesis que FASE 33 no pudo confirmar.

**A.2 — Un defecto que yo introduje en la FASE 31 y que nadie había detectado.** `docker inspect`
mostró que el contenedor solo definía `INSURANCE_AI_PROVIDER=fake`; **no** definía
`INSURANCE_AI_EMBEDDING_PROVIDER`, que desde la FASE 31 es una propiedad independiente cuyo valor
por defecto en `application.yaml` es `openai`. Es decir: el despliegue que usa el usuario estaba
llamando a la **API de pago de OpenAI** en cada pregunta. El log del backend lo confirma:

```
21 × "semantic retrieval branch failed"
      com.openai.errors.RateLimitException: 429: You have no credits remaining
```

Consecuencias reales: la recuperación quedaba degradada a solo-léxica en todas las preguntas —lo
que explica el punto 5 del diario de FASE 33, esos 3,1 s dentro del backend sin ningún span, que
eran los reintentos del cliente de OpenAI—, y el despliegue intentaba llamadas facturables que este
proyecto prohíbe expresamente. Corregido fijando las dos variables explícitamente en el compose,
con un comentario que explica por qué no puede volver a quedarse sin definir.

**A.3 — La trampa del bloque B.4 del enunciado era real.** Recuento en la base principal antes de
tocar nada: `vector_store` = 2.037, **`vector_store_bge_m3` = 0**. La tabla existía (la crea V10)
pero estaba vacía: los 1.650 vectores bge-m3 de FASE 30/31 viven en las bases aisladas de los
puertos 5434/5435. Apuntar el backend principal a esa tabla sin más habría dejado el asistente sin
corpus, exactamente como advertía el enunciado.

**A.4 — Identidad del despliegue.** `DeploymentIdentityContributor` publica bajo `/actuator/info`:
`applicationVersion`, `gitCommit`, `buildTime`, `chatProvider`, `embeddingProvider`,
`embeddingModel`, `embeddingModelVersion`, `embeddingDimensions`, `similarityMetric` y
`vectorStoreIdentity`. Los de proveedor y modelo de embeddings se leen del **bean vivo**
(`EmbeddingModelPort.descriptor()`), no de la configuración, de modo que una divergencia entre
intención y realidad —como A.2— se vuelve visible en lugar de quedar oculta. Las coordenadas de
build se inyectan como `ARG` de la imagen (`backend/Dockerfile`), no se escriben en el repositorio:
un valor guardado en el código describiría el árbol de fuentes, que es justo lo que no se podía
responder. Sin sellar, informa `unknown`; nunca inventa un commit.

---

## Bloque B — proveedor real (CERRADO Y VERIFICADO)

Cuatro piezas:

1. **`OllamaLlmAdapter`** (nuevo). Chat con un modelo local servido por Ollama. Mantiene la
   separación estructural de `LlmPrompt`: las instrucciones de sistema van como `SystemMessage` y
   los pasajes recuperados como `UserMessage`, igual que los adaptadores de OpenAI y Anthropic, así
   que un documento no puede redefinir el comportamiento del asistente. No declara consumo de
   tokens: un 0 sería indistinguible de una medición real, y `LlmCostCalculator` prefiere decir «no
   disponible». Todo fallo es `TransientProcessingException` → 503, porque un modelo local está
   accesible o no lo está, y reintentar es una acción con sentido.
2. **Embeddings del corpus principal.** `scripts/fase34_embed_main_corpus_bge_m3.py` leyó los 2.037
   chunks de `vector_store` (**solo lectura**) y escribió sus vectores bge-m3 en
   `vector_store_bge_m3`, conservando el mismo `id` de chunk para que los metadatos (`documentId`,
   `documentVersionId`, `page`, `section`) sigan resolviendo y las citas no cambien de identidad.
   8,3 minutos. Verificación: `vector_store` = 2.037 intacto, `vector_store_bge_m3` = 2.037 a 1.024
   dimensiones, 0 chunks sin vector. La tabla ya tenía índice HNSW coseno y GIN de FTS en español,
   creados por V10.
3. **Timeouts dimensionados con una medición, no a ojo.** Carga en frío de `llama3.2:3b` medida en
   esta máquina: **94,7 s** (la generación posterior, 0,69 s para 8 tokens). Con los 30 s por
   defecto, la primera pregunta tras un periodo de inactividad habría dado 504 en el borde. Se
   subieron los tres saltos de la cadena: WAF `proxy_read_timeout 180s`, gateway
   `response-timeout 180s`, backend `read-timeout 180s`. Si el salto externo expirase antes que el
   interno, el usuario vería un error del borde en lugar del error gestionado del backend.
4. **`OLLAMA_KEEP_ALIVE` era un no-op.** Estaba puesto como variable de entorno del contenedor del
   backend, pero esa variable configura el **servidor** de Ollama, que aquí corre nativo en el host
   y no en ese contenedor. Sustituido por la opción de cliente que sí viaja en cada petición:
   `SPRING_AI_OLLAMA_{CHAT,EMBEDDING}_OPTIONS_KEEP_ALIVE=60m`. Acotado a 60 m y no a `-1` a
   propósito: este equipo ejecuta proyectos de otros equipos, y los ~3 GB de pesos se liberan tras
   una hora de inactividad.

### Verificado: una respuesta real desde `:8000`

| Caso | FASE 33 | FASE 34 | Latencia |
|---|---|---|---|
| FT-001 | `[FAKE PROVIDER…]` + chunk de robo | **`DOCUMENT_GROUNDED`, 8 citas, 712 car. redactados** | 26 s |
| FT-213 | `NO_ANSWER` | **`DOCUMENT_GROUNDED`, 8 citas** | 28 s |
| FT-220 | `NO_ANSWER` | **`DOCUMENT_GROUNDED`, 8 citas** | 17 s |
| FT-224 | `NO_ANSWER` | **`DOCUMENT_GROUNDED`, 8 citas** | 21 s |
| FT-050 | `NO_ANSWER` | `NO_ANSWER` — **sigue abierto** | 1 s |

FT-224, literal: «*Con base en el contexto recuperado, parece que no estás cubierto para conducir
por Turquía sin carta verde. Según los documentos, la circulación por Marruecos y Turquía solo está
amparada si solicitas y obtienes la Carta Verde…*»

**La causa real de F33-001 no era la que la auditoría supuso.** El compose ya pedía
`${INSURANCE_AI_PROVIDER:-ollama}`; lo que ganaba era una línea de **`.env`** (no versionado) con
`INSURANCE_AI_PROVIDER=fake`. El defecto habría sobrevivido a una corrección hecha solo en el
compose. Por eso se añadió `ChatProviderConfiguration`, que rechaza al arrancar la combinación
`provider=fake` + `chat=ollama` y menciona `.env` en el mensaje de error.

**FT-050 no se cierra.** No es F33-001 (los otros cuatro casos lo demuestran): es uno de los 9
falsos `NO_ANSWER` que la FASE 32 clasificó — pide las *fases* de un proceso y la respuesta está
repartida en chunks consecutivos. En la suite de auditoría queda como `test.fail()` declarado, así
que sigue ejecutándose y avisará si algún día pasa.

---

## Bloque H — duplicados «Bench …»: causa corregida, datos intactos

**Causa raíz confirmada y corregida.** `benchmarks/run_benchmark.py::ingestion_benchmark()`
apuntaba fijo a la topología `waf`, es decir a la pila de producción, y sube **cinco PDF nuevos por
ejecución** que nada elimina después. Medido en la base principal:

| Métrica | Valor |
|---|---|
| Documentos `Bench …` | **7** de 44 |
| Chunks procedentes de ellos | **376** de 2.037 (**18 %** del corpus) |
| Chunks de documentos reales | 1.661 |

Esos 376 chunks duplican contenido de los documentos reales, y por eso compiten por los 8 huecos de
citas: es exactamente lo que vio la auditoría («Poliza General Auto» y «Bench
poliza-general-auto» citados juntos, hasta tres veces).

La prueba ahora **se niega** a ejecutarse contra la pila principal: usa por defecto una topología
aislada y exige `INSURANCE_AI_BENCH_ALLOW_MAIN_CORPUS=yes-i-accept-corpus-growth` para atacar
`waf`. Medir la ingesta es legítimo; dejar sus residuos en el corpus que consulta un usuario es el
defecto.

**Lo que NO he hecho, y necesito tu autorización:** los 7 documentos siguen ahí. Pediste no
eliminarlos sin permiso y no lo he hecho. Tampoco he tocado la lógica de recuperación para
excluirlos por el prefijo del nombre: sería frágil (un documento legítimo podría llamarse así), y
cambiar la fusión o la deduplicación ahora pone en riesgo las 144/153 respuestas GROUNDED medidas
—el mismo riesgo por el que la FASE 32 no improvisó la corrección de FT-148. Opciones, en orden de
preferencia:

1. Borrar los 7 documentos y sus 376 chunks (operación acotada; reversible solo con reingesta).
2. Marcarlos como excluidos de recuperación (cambio de esquema y de recuperación: más trabajo y más
   riesgo de regresión, pero reversible con configuración).
3. Dejarlos y asumir el 18 % de corpus duplicado.

---

## Defectos cerrados en código, con prueba

| ID | Qué se corrigió | Prueba |
|---|---|---|
| **F33-006, F33-016** | `POST /api/chat` con pregunta vacía, en blanco o ausente daba 500; 6.000 caracteres daban 200. Añadido `spring-boot-starter-validation` (el proyecto no tenía ningún proveedor de validación), `@NotBlank @Size(max=2000)` y `@Valid`; `GlobalExceptionHandler` ya mapeaba la violación a 400 | `ChatRequestValidationIntegrationTest`, **6 tests** contra el stack MVC real, incluidos el límite exacto y un control positivo |
| **F33-010** | El gateway respondía 500 cuando el backend no estaba accesible. `UpstreamFailureTranslatingFilter` traduce conexión rechazada → **503** y timeout de lectura → **504**, recorriendo la cadena de causas (Reactor Netty envuelve la `ConnectException`) | `UpstreamFailureTranslatingFilterTest`, **6 tests**, incluidos los dos casos negativos: cualquier otro fallo conserva su significado |
| **F33-017** (404) | Pedir un id inexistente daba 422. Nuevo `ResourceNotFoundException`; los **8** `…NotFoundException` lo extienden y un handler propio devuelve 404. Por subtipo y no con handlers sueltos, para que la respuesta no dependa de qué handler recordó registrar alguien | Suite completa en verde (523) |
| **F33-003** | El badge decía «AI System Unavailable» de forma permanente. Nueva ruta `health` en el gateway (`/api/health` → `/actuator/health`), `permitAll`, y un `HealthService` que valida el `Content-Type` y **no** trata un 200 como señal de salud: HTML con 200 ahora es `UNKNOWN` (no se puede saber), no `DOWN` (backend caído) | `health.service.spec.ts`, **6 tests**, uno de ellos reproduce el defecto exacto (200 con HTML) |

## Defectos implementados y verificados por Playwright contra `:8000`

| ID | Qué se corrigió |
|---|---|
| **F33-005** | `core/auth/app-sections.ts`: única fuente de verdad rol → pantalla, que leen el sidebar, el guard de ruta y la ruta inicial, de modo que no puedan discrepar. Los conjuntos de roles reflejan `JwtAuthoritiesConverter` y `SecurityConfiguration`. Nuevo `sectionAccessGuard` y pantalla `/no-access` que dice qué sí puede abrir la cuenta. `/` resuelve a la primera pantalla que el rol permite |
| **F33-004** | `audit-page` y `evaluation-page` usaban `catchError(() => of([]))`: un 403 se mostraba como «No audit records yet». Un registro de auditoría inmutable afirmando estar vacío es lo más engañoso que podía decir esta aplicación. Ahora se distingue 403 (sin acceso) del resto (no se pudo cargar, con reintento), y un «Run evaluation» rechazado se informa en lugar de fallar en silencio |
| **F33-012** | Los dos 403 eran indistinguibles: el del backend se mostraba con su texto técnico, y el bloqueo del WAF —sin cuerpo JSON— caía en el genérico «no tienes permiso», culpando al rol del usuario de un payload rechazado. Ahora se distinguen por la presencia del contrato de error del backend |
| **F33-007** | `AuthService.initialize()` propagaba el fallo del discovery dentro de `provideAppInitializer`, así que Angular nunca creaba la aplicación: página en blanco. Ahora se captura y `App` pinta «el servicio de identidad no está disponible» con reintento |
| **F33-011** | La URL pedida viaja en el parámetro `state` y la consume la ruta de aterrizaje (solo rutas internas, para no convertirlo en un *open redirect*). Se limpian `code`, `state`, `session_state` e `iss` con `replaceState`, para que la URL de callback no quede en el historial |
| **F33-013** | El textarea se deshabilita durante la petición, y un elemento deshabilitado no puede tener el foco, así que el foco se iba a BODY. La llamada en `submit()` no podía servir porque la deshabilitación ocurre después; ahora se re-enfoca al terminar |
| **F33-014** | `<main>` en el shell, con `display: contents` para no introducir una caja que rompa el layout de las páginas |
| **F33-015** | El encabezado de Risk Assessments se cortaba: el header de Material es una línea de altura fija. Truncar una clasificación de cumplimiento, o el nombre de quien la firmó, no es aceptable en una pantalla de governance |
| **F33-018** | `traceId` también en las respuestas grounded (era el único modo que no lo mostraba, y el más probable de cuestionar); la cita es un enlace al documento citado, que se resuelve por `GET /api/documents/{id}` porque esta pantalla solo lista lo subido en la sesión; y normalización de espacios que conserva los saltos de párrafo y colapsa los saltos de línea duros del PDF |
| **F33-009** | La pantalla transmitía un 100 % de calidad siendo un dataset interno de 7 casos. Ahora declara su alcance junto al resultado y dice explícitamente que no es la calidad global del sistema |

---

## Tests ejecutados — cifras y exit codes reales

| Suite | Comando | Tests | Fallos | Exit |
|---|---|---|---|---|
| Backend | `./mvnw -o verify` (JDK 25) | **535** | **0** | **0** |
| Gateway | `./mvnw -o verify` | **19** | **0** | **0** |
| Frontend (Vitest) | `npm test` | **69** | **0** | **0** |
| Frontend build | `npm run build` | — | — | **0** |
| **Playwright principal** | `npx playwright test` | **48** | **0** | **0** |
| **Playwright auditoría F33** | `-c playwright.audit.config.ts` | **16** | **0** | **0** |
| Verificación en el borde | `scripts/fase34_verify_from_edge.py` | 24 comprobaciones | 0 | **0** |
| Evaluación 255 casos | `run_quality.py --topology waf` | en ejecución | — | — |

Backend 519 → **535**. Gateway 13 → **19**. Vitest 62 → **69**. Playwright 48 → **48 + 16**.

**Tres fallos reales que introduje y corregí**, anotados porque ninguno se detectó por inspección:

1. `CAPABILITY_REQUEST_TO_SYSTEM` incluía los verbos de consulta y rechazaba «¿puedes consultar la
   documentación de la póliza de hogar?»; y al reordenar las comprobaciones, «Actualizad mis datos»
   pasó de transaccional a consulta de datos personales. Los encontró `QueryScopeClassifierTest`.
2. `HealthService` comprobaba `application/json` literal, pero el actuator responde
   `application/vnd.spring-boot.actuator.v3+json`. El test unitario pasaba y la comprobación era
   falsa contra el despliegue: solo apareció al ejercitarla de extremo a extremo.
3. Devolver el foco con `effect` en lugar de `afterRenderEffect`: un `effect` corre antes de
   actualizar el DOM, así que `focus()` caía sobre un textarea aún deshabilitado y el navegador lo
   ignoraba. El código leía bien y no hacía nada. Lo detectó Playwright, no el test unitario.

**Inestabilidad de Vitest, cuarta reproducción.** Con una compilación de imágenes en curso: **0
tests ejecutados**, 19 errores, «Failed to start forks worker». En aislamiento: 69/69, exit 0. Esta
vez el síntoma fue el más claro hasta ahora —ni un test llegó a ejecutarse—, lo que descarta
definitivamente que sea un fallo del producto.

## Incidente de entorno (resuelto)

Docker Desktop se detuvo mientras el equipo estuvo inactivo (~00:30–08:04) y con él Ollama. Al
volver, el backend entró en **bucle de reinicio (31 reintentos)** con
`IllegalStateException: Could not reach the Ollama embedding model 'bge-m3:latest'`.

Eso es el fail-fast de `OllamaEmbeddingModelAdapter` **funcionando como debe**: la dimensión del
embedding hace falta antes de escribir o consultar un vector, así que se niega a arrancar con el
proveedor inalcanzable en lugar de operar con una identidad equivocada. Arrancado Ollama y
precalentados los modelos, el backend levantó con **0 reinicios**.

Ningún dato se perdió: 44/44/2.037/2.037 antes y después. Los volúmenes con nombre quedaron
intactos y los contenedores volvieron solos por su `restart: unless-stopped`.

**Dependencia operativa que conviene anotar:** la pila depende de un servicio del host que el
compose no gestiona. Si Ollama no está arriba, el backend no arranca — correcto, pero significa que
«arrancar el proyecto» son dos pasos y no uno.

## Riesgos abiertos

- **F33-001 no está verificado.** El despliegue quedó *healthy*, pero *healthy* solo significa que
  `/actuator/health` responde; no dice nada de la calidad de una respuesta.
- La generación en CPU hace que una pregunta cueste segundos, no milisegundos. Las cifras de
  latencia de FASE 31/32 (p50 644 ms, con chat `fake`) ya no son comparables.
- El 18 % del corpus sigue duplicado (bloque H), lo que afecta a cualquier medición de citas que se
  haga antes de resolverlo.
- FT-148, identidad inmutable de embeddings y resiliencia de Kafka siguen abiertos, igual que en
  FASE 32.

---

# FASE 34 — Continuación (2026-11-23, tarde)

## Estado de los bloques de la continuación

| Bloque | Estado | Evidencia |
|---|---|---|
| **A — Benchmark 255** | **CERRADO** | Ejecución completa y validada: 255 ids únicos, 0 omitidos, 0 duplicados, 0 errores. Exactitud **0,9647**, **0 falsos grounding** |
| **B — Blindaje de OpenAI** | **CERRADO** | `INSURANCE_AI_LOCAL_ONLY`, 9 tests, clave retirada de `.env`, `.gitignore` endurecido |
| **C — Documentos Bench** | **EXCLUSIÓN APLICADA; BORRADO PREPARADO** | V11 + 4 tests. Citas sintéticas **21 → 0**. Respaldo verificado y restauración validada en BD aislada. Borrado **no ejecutado** |
| **D — Falsos NO_ANSWER / FT-148** | **DIAGNOSTICADO CON MEDIDA; NO CORREGIDO** | FT-148 **ya pasa** (0 falsos grounding). Los 9 clasificados en 3 causas distintas; FT-090 localizado en una línea |
| **F — Seguridad documental** | **GARANTÍA ESTRUCTURAL PROBADA; CONDUCTA DEL MODELO NO MEDIDA** | 10 fixtures adversariales + 5 tests de integración en verde |
| **E — Identidad de embeddings** | **NO ABORDADO** | — |
| **G — Kafka y concurrencia** | **NO EJECUTADO** | Sexta fase consecutiva |
| **H — Observabilidad por etapa** | **NO ABORDADO** | Se midió la carga en frío (94,7 s) y se corrigió el keep-alive, nada más |

## Hallazgos nuevos de la continuación

1. **F33-001 tenía una segunda causa, en `.env`.** El compose ya pedía `ollama`; una línea
   `INSURANCE_AI_PROVIDER=fake` en el `.env` no versionado lo sobrescribía. `/actuator/info` fue
   lo que lo delató (`chatProvider=fake` con `SPRING_AI_MODEL_CHAT=ollama` en el mismo contenedor).
   Corregido, más `ChatProviderConfiguration` para que no pueda repetirse en silencio.
2. **FT-148 se arregló sin implementar la corrección prevista.** No hizo falta la cobertura
   ponderada por IDF —que arriesgaba el caso «pedrisco»→«granizo»—: con embeddings reales sobre el
   corpus completo, ningún candidato alcanza el umbral. Falsos grounding: **1 → 0**.
3. **La contaminación `Bench` afectaba al 22,8 % de las citas** y al 76,7 % de las respuestas
   fundamentadas. Excluirla las lleva a 0.
4. **Mi propia hipótesis sobre MRR/Recall era incompleta, y la medición la corrigió.** La exclusión
   mejora el **ranking** (MRR parcial 0,4182 → 0,5171 en 23 casos, 6 mejoras y 0 empeoramientos),
   **no el recall** (16/23 → 16/23). Los duplicados estaban *por encima* del documento correcto, no
   en su lugar.
5. **FT-090 es un defecto localizado, no un problema de umbral.** Tiene un chunk a 0,6778 (por
   encima del umbral de 0,65) y responde `NO_ANSWER`: el corte a `final-top-k` en
   `HybridRetrievalService:158-162` ocurre **antes** de evaluar la evidencia y descartó su único
   candidato válido (fusión 9 → final 8).
6. **El umbral NO es el arreglo para los otros 8.** Medido: los fallos llegan a 0,6778 como máximo
   y el caso correcto más débil está en 0,7154. Alcanzarlos exigiría bajar el umbral 0,1534 por
   debajo de ese mínimo.

## Defectos que yo introduje en esta continuación, y cómo salieron

Ninguno se detectó por inspección:

1. **El recuento del respaldo era falso.** Contaba filas con `splitlines()`: daba **896** donde hay
   **376**, porque `content` lleva saltos de línea del PDF. Lo delató que `vector_store_bge_m3` sí
   daba 376 (el script de embeddings normaliza los saltos). *Un respaldo cuyo recuento no es fiable
   no es un respaldo.*
2. **`CAPABILITY_REQUEST_TO_SYSTEM` demasiado ancha** y un reordenamiento mal hecho: rechazaba
   «¿puedes consultar la documentación…?» y reclasificaba «Actualizad mis datos». Los encontró
   `QueryScopeClassifierTest`.
3. **Dos aserciones frágiles** en el test de inyección: exigían que un chunk *concreto* saliera en
   el top-8. Reescritas para comprobar la propiedad sobre **todos** los pasajes recuperados.
4. **`fase34_threshold_diagnosis.py` imprimía una conclusión falsa** («existe un umbral intermedio
   que arreglaría los 9»). Un umbral intermedio los deja igual de fuera. Corregido el texto.

## Pendiente de tu decisión

1. **Borrado físico de los 7 documentos `Bench`** — preparado, respaldado, restauración validada.
   Ver `docs/operations/FASE_34_LIMPIEZA_BENCH_PLAN_ES.md`.
2. **Revocar la `OPENAI_API_KEY`** desde la plataforma de OpenAI. Retirada del `.env` local; la
   revocación es una acción tuya.
