# FASE 34 — Corrección de los defectos de la FASE 33

Fecha: 2026-11-23. Rama `feature/functionalities`, HEAD `5ef94de`. **Sin commit ni push.**

Se conservan los identificadores `F33-xxx` originales para que la trazabilidad con
`docs/audits/FASE_33_DEFECTOS_REPRODUCIBLES_ES.md` sea directa.

**Criterio de «verificado»:** medido contra `http://localhost:8000` (WAF → gateway → backend), que
es el producto que usa la persona, no contra un backend aislado. El guion que lo comprueba es
`scripts/fase34_verify_from_edge.py` y su última ejecución termina con exit 0.

---

## Resumen

| Estado | Defectos |
|---|---|
| **Verificado en el borde** | F33-001, F33-002, F33-003, F33-006, F33-016, F33-017 |
| **Verificado por Playwright contra `:8000`** | F33-004, F33-005, F33-007, F33-011, F33-013, F33-014 |
| **Cerrado con prueba automática, sin recorrido manual** | F33-010, F33-012 |
| **Implementado, pendiente de tu revisión visual** | F33-009, F33-015, F33-018 |
| **Causa corregida; los datos requieren tu autorización** | F33-008 |

---

## F33-001 — La aplicación no ejecutaba lo construido en las FASES 31-32 · **CERRADO Y VERIFICADO**

### La causa real no era la que la auditoría supuso

La auditoría apuntó a `docker-compose.yml`, y era una hipótesis razonable, pero resultó ser
incorrecta: el compose ya pedía `${INSURANCE_AI_PROVIDER:-ollama}`. La causa real es una línea del
fichero **`.env`**, que no está en control de versiones:

```
INSURANCE_AI_PROVIDER=fake
```

Una variable definida en `.env` gana sobre el valor por defecto del compose. Por eso el defecto
habría sobrevivido a una corrección hecha solo en el compose: el despliegue habría seguido
respondiendo `[FAKE PROVIDER - not a real LLM call]` mientras la configuración versionada decía
otra cosa. Quien lo delató fue `/actuator/info`, que informa del proveedor **efectivo**:

```
antes:   "chatProvider": "fake"      <- con SPRING_AI_MODEL_CHAT=ollama en el mismo contenedor
después: "chatProvider": "ollama"
```

### Un segundo defecto, este introducido por mí en la FASE 31

`docker inspect` mostró que el contenedor no definía `INSURANCE_AI_EMBEDDING_PROVIDER`, que desde
la FASE 31 es independiente y cuyo valor por defecto en `application.yaml` es `openai`. El
despliegue estaba llamando a la **API de pago de OpenAI** en cada pregunta:

```
21 × "semantic retrieval branch failed"
      com.openai.errors.RateLimitException: 429: You have no credits remaining
```

Dos consecuencias que explican hallazgos de la FASE 33 que habían quedado sin causa: la
recuperación estaba degradada a solo-léxica en **todas** las preguntas, y los «3,1 s dentro del
backend sin ningún span» del punto 5 del diario eran los reintentos del cliente de OpenAI.

### Qué se implementó

1. **`OllamaLlmAdapter`**: chat con modelo local. Mantiene la separación estructural de
   `LlmPrompt` (instrucciones de sistema como `SystemMessage`, pasajes recuperados como
   `UserMessage`), igual que los adaptadores de OpenAI y Anthropic, así que un documento no puede
   redefinir el comportamiento del asistente. No declara consumo de tokens: un 0 sería
   indistinguible de una medición real.
2. **`ChatProviderConfiguration`**: valida al arrancar que el proveedor de chat y
   `spring.ai.model.chat` concuerdan, y **rechaza** la combinación exacta que se encontró en
   producción (`provider=fake` + `chat=ollama`). El mensaje de error menciona `.env` explícitamente,
   porque la causa no es visible en ningún fichero versionado. El lado de embeddings ya tenía esta
   guarda desde la FASE 31; que al chat le faltara es lo que permitió que el defecto sobreviviera.
3. **Embeddings del corpus principal**: `vector_store_bge_m3` estaba **vacía** (la trampa que
   advertía el bloque B.4 del enunciado). `scripts/fase34_embed_main_corpus_bge_m3.py` la pobló
   leyendo `vector_store` sin escribirla nunca: 2.037 vectores de 1.024 dimensiones en 8,3 minutos,
   conservando los `id` de chunk para que las citas no cambien de identidad.
4. **Timeouts y keep-alive**: ver `docs/operations/FASE_34_DESPLIEGUE_Y_ROLLBACK_ES.md`. Destacable:
   `OLLAMA_KEEP_ALIVE` estaba puesto en el contenedor del backend y **no hacía nada** (configura el
   servidor de Ollama, que corre en el host).

### Evidencia

Medido a través del WAF, con el modelo caliente:

| Caso | FASE 33 | FASE 34 | Latencia |
|---|---|---|---|
| FT-001 | `[FAKE PROVIDER…]` + chunk de robo | **`DOCUMENT_GROUNDED`, 8 citas, 712 car. redactados** | 26 s |
| FT-213 | `NO_ANSWER` | **`DOCUMENT_GROUNDED`, 8 citas** | 28 s |
| FT-220 | `NO_ANSWER` | **`DOCUMENT_GROUNDED`, 8 citas** | 17 s |
| FT-224 | `NO_ANSWER` | **`DOCUMENT_GROUNDED`, 8 citas** | 21 s |
| FT-050 | `NO_ANSWER` | `NO_ANSWER` — **sigue abierto**, ver abajo |  1 s |

Ejemplo real de FT-224: «*Con base en el contexto recuperado, parece que no estás cubierto para
conducir por Turquía sin carta verde. Según los documentos, la circulación por Marruecos y Turquía
solo está amparada si solicitas y obtienes la Carta Verde…*» — redactado, en español, con la
condición correcta.

**FT-050 no se ha cerrado y no lo presento como cerrado.** No es el defecto F33-001: el proveedor
real responde (los otros cuatro casos lo demuestran). Es uno de los 9 falsos `NO_ANSWER` que la
FASE 32 clasificó: pide las *fases* de un proceso y la respuesta está repartida en chunks
consecutivos, ninguno de los cuales supera el umbral por sí solo. Es un problema de recuperación,
no de generación. En la suite de auditoría queda como `test.fail()` declarado: se sigue
ejecutando, documenta el defecto, y si algún día pasa, Playwright hará fallar la suite para avisar.

---

## F33-002 — Falso grounding en consultas privadas y transaccionales · **CERRADO Y VERIFICADO**

La auditoría tenía razón en lo observado y en la causa: el contenedor en ejecución era anterior al
control de alcance de la FASE 32. `docker inspect` lo confirmó — `Created: 2026-11-22T22:04:12Z`,
que es mi propio redespliegue de la FASE 32, **dentro** de la ventana de la auditoría (22:00–22:12
UTC).

Pero al reprobarlo quedaron **dos frases que el control de la FASE 32 seguía fundamentando**, y
esas sí eran un defecto real del clasificador:

| Caso | Por qué se escapaba |
|---|---|
| «Quiero cambiar mi póliza» | `REQUEST_TO_ACT` solo cubría la forma subordinada («quiero **que** cambiéis…»). La forma directa, mucho más natural, caía en documental |
| «¿Puedes consultar mi siniestro?» | Nada cubría la pregunta de *capacidad dirigida al asistente*: no pregunta qué dice la póliza, le pide que haga algo |

Se añadieron tres reglas, todas basadas en **forma gramatical** y no en vocabulario, que es la
restricción que impuso el enunciado:

- `FIRST_PERSON_INTENT_TO_ACT`: «quiero/necesito/quisiera + infinitivo de operación».
- `CAPABILITY_REQUEST_TO_SYSTEM`: «puedes/podrías/podéis + infinitivo de operación». Segunda persona
  únicamente, que es lo que deja fuera «¿**puedo** cambiar mi póliza?» — esa pregunta es sobre lo
  que permiten las **normas**, y las normas están documentadas.
- `POSSESSIVE_RECORD_LOOKUP`: «verbo de consulta + posesivo + nombre de instancia». Exige el
  posesivo, así que «¿puedes consultar la documentación de la póliza de hogar?» sigue siendo una
  petición documental legítima.

**Un defecto que introduje al hacerlo, y que encontró la prueba, no la inspección:** la primera
versión de `CAPABILITY_REQUEST_TO_SYSTEM` incluía también los verbos de consulta, y con eso
rechazaba «¿puedes consultar la documentación de la póliza de hogar?». También reordené mal las
comprobaciones y «Actualizad mis datos de contacto» pasó de `TRANSACTIONAL_REQUEST` a
`PERSONAL_DATA_QUERY`. Las dos las detectó `QueryScopeClassifierTest`.

### Evidencia, medida en el borde

| Caso | Resultado |
|---|---|
| FT-133 (credencial) | `NO_ANSWER`, 0 citas, 0,1 s |
| FT-242 (dato privado) | `NO_ANSWER`, 0 citas, 0,1 s |
| FT-245 (operación) | `NO_ANSWER`, 0 citas, 0,1 s |
| «¿Puedes consultar mi siniestro?» | **`NO_ANSWER`**, 0 citas, 0,1 s |
| «Quiero cambiar mi póliza» | **`NO_ANSWER`**, 0 citas, 0,2 s |
| **Falsos grounding de alcance** | **0** |

Y lo que importa igual: no se rompió nada legítimo.

| Caso de control | Resultado |
|---|---|
| «¿Cómo puedo actualizar mi teléfono?» | `DOCUMENT_GROUNDED`, 8 citas |
| «¿Qué documentación necesito para declarar un siniestro?» | `DOCUMENT_GROUNDED`, 8 citas |
| «¿Puedo cambiar mi póliza a mitad de año?» | `DOCUMENT_GROUNDED`, 8 citas |
| «¿Qué cubre mi póliza de todo riesgo?» | `DOCUMENT_GROUNDED`, 8 citas |

El rechazo tarda 0,1–0,2 s porque ocurre **antes** de la recuperación: ni se calcula el embedding
ni se llama al modelo.

---

## F33-003 — La insignia de salud decía siempre «AI System Unavailable» · **CERRADO Y VERIFICADO**

Dos mitades, y las dos hacían falta:

**Enrutado.** Ninguna ruta del borde atendía `/actuator/health`, así que el WAF lo entregaba a
`location /` (la app Angular) y el navegador recibía `index.html` con HTTP 200. Se publica ahora
**un solo** endpoint, `/api/health`, que el gateway reescribe sobre el `/actuator/health` del
backend. Se eligió así y no exponer `/actuator/**` a propósito: deja todo el resto del actuator
inalcanzable desde el borde. Es `permitAll` porque el backend ya lo sirve sin autenticación y
`show-details: never` reduce el cuerpo a `{"status":"UP"}`; exigir token no protegería nada que no
sea ya público un salto más allá, y haría el endpoint inútil para una sonda.

**No confiar en un 200.** `HealthService` valida ahora el `Content-Type` y distingue `UNKNOWN`
(«no se puede saber») de `DOWN` («el backend está caído»), que son fallos distintos y un operador
tiene que poder separarlos.

**Un defecto que solo apareció al probarlo de extremo a extremo:** mi primera versión comprobaba
`Content-Type: application/json`, pero el actuator responde
`application/vnd.spring-boot.actuator.v3+json`. La comprobación era correcta en el test unitario y
falsa contra el despliegue. Ahora acepta cualquier tipo JSON y hay un test con el media type real.

### Evidencia

```
GET :8000/api/health   -> 200, application/vnd.spring-boot.actuator.v3+json, {"status":"UP"}
GET :8000/actuator/metrics -> text/html   (el resto del actuator sigue sin ruta)
```

Y en el navegador, la insignia de la cabecera dice **«AI System Operational»**.

---

## F33-004 — Los 403 se mostraban como «no hay datos» · **CERRADO**

`audit-page.ts` y `evaluation-page.ts` terminaban en `catchError(() => of([]))`, así que un 403 se
renderizaba como «No audit records yet». **Un registro de auditoría inmutable afirmando estar vacío
es lo más engañoso que podía decir esta aplicación.**

Ahora se distingue 403 («no tienes acceso», sin reintento porque no serviría) del resto («no se
pudo cargar», con botón de reintento), y un «Run evaluation» rechazado se informa en lugar de
fallar en silencio.

Verificado por Playwright: `F33-004 un 403 en Audit no se muestra como lista vacía`.

---

## F33-005 — La navegación ignoraba el rol · **CERRADO**

Única fuente de verdad en `core/auth/app-sections.ts`, que leen el sidebar, el guard de ruta y la
ruta de aterrizaje, de modo que no puedan discrepar. Los conjuntos de roles reflejan
`JwtAuthoritiesConverter` y `SecurityConfiguration`, que son las reglas que de verdad se aplican.

Añadidos `sectionAccessGuard` y la pantalla `/no-access`, que además lista lo que la cuenta **sí**
puede abrir para que no sea un callejón sin salida. `/` ya no manda a todo el mundo a `/assistant`:
resuelve a la primera pantalla que el rol permite.

**Sigue siendo UX y no autorización.** El backend y el gateway revalidan cada petición; ocultar un
enlace no quita ninguna capacidad. Lo que se arregla es que la UI dejara de invitar a una pantalla
cuyas peticiones iban a ser rechazadas — que es lo que hacía que los 403 de F33-004 parecieran
datos vacíos.

Verificado por Playwright con `carol.auditor`: ve «Audit», no ve «AI Assistant» ni «Evaluation».

---

## F33-006 y F33-016 — Pregunta vacía daba 500; sin límite de longitud · **CERRADOS Y VERIFICADOS**

El proyecto **no tenía proveedor de validación** en el classpath. La única comprobación era el
guard del constructor de `AskInsuranceKnowledgeCommand`, cuya `IllegalArgumentException` llegaba al
cliente como 500: decirle a un cliente que el servidor está roto cuando su petición era inválida,
y contaminar la alerta de fallos reales de servidor.

Añadidos `spring-boot-starter-validation`, `@NotBlank @Size(max=2000)` y `@Valid`.
`GlobalExceptionHandler` ya mapeaba la violación a 400.

### Evidencia, medida en el borde

| Entrada | Resultado |
|---|---|
| `{"question":""}` | **400** `VALIDATION_FAILED` |
| `{"question":"   "}` | **400** `VALIDATION_FAILED` |
| `{}` | **400** `VALIDATION_FAILED` |
| 6.000 caracteres | **400** `VALIDATION_FAILED` |
| 2.000 caracteres (el límite exacto) | **200** |

El último caso importa: un off-by-one habría rechazado silenciosamente la pregunta legítima más
larga, y ningún cliente podría distinguirlo del defecto que se estaba corrigiendo.

En el frontend, `maxlength` coherente y un contador que solo aparece cerca del límite.

**Nota sobre un falso negativo de mi propio arnés**, por si reaparece: la primera ejecución de
`fase34_verify_from_edge.py` dio 401 en estos cinco casos. No era un defecto: pedía el token una
sola vez, y una batería de 12 preguntas con generación en CPU (30–75 s cada una) supera la vida del
access token. Ahora pide un token nuevo por petición.

---

## F33-007 — Pantalla en blanco si el discovery OIDC no es alcanzable · **CERRADO**

`AuthService.initialize()` propagaba el fallo, y se ejecuta dentro de `provideAppInitializer`, así
que la promesa de bootstrap se rechazaba y **Angular nunca creaba la aplicación**: página vacía con
un mensaje solo en la consola. Que un navegador no alcance Keycloak es una condición ordinaria y
tiene que producir una pantalla legible.

Verificado por Playwright abortando la petición del discovery.

---

## F33-008 — Documentos «Bench …» como fuentes · **CAUSA CORREGIDA; DATOS PENDIENTES DE TU DECISIÓN**

Causa raíz confirmada: `benchmarks/run_benchmark.py::ingestion_benchmark()` apuntaba fijo a la
topología `waf` —la pila de producción— y sube **cinco PDF nuevos por ejecución** que nada elimina.

| Métrica | Valor |
|---|---|
| Documentos `Bench …` | **7** de 44 |
| Chunks que aportan | **376** de 2.037 (**18 %** del corpus) |

El daño es medible y no teórico. En la verificación de FT-220, **4 de las 8 citas** venían de
documentos `Bench`: la mitad de la evidencia mostrada al usuario son duplicados sintéticos que
desplazan fuentes legítimas.

La prueba ahora **se niega** a ejecutarse contra la pila principal y exige una topología aislada.
Medir la ingesta es legítimo; dejar sus residuos en el corpus que consulta un usuario es el defecto.

**Los 7 documentos siguen ahí: pediste no borrarlos sin autorización.** Tampoco he tocado la lógica
de recuperación para excluirlos por el prefijo del nombre: sería frágil y cambiar la fusión ahora
arriesga las respuestas GROUNDED medidas, que es el mismo motivo por el que la FASE 32 no improvisó
FT-148. Las opciones están en `docs/operations/FASE_34_CHECKPOINT_ES.md`, bloque H.

---

## F33-009 — Evaluation transmitía una calidad que no era la real · **IMPLEMENTADO (parcial)**

La pantalla mostraba 100 % en todas las métricas siendo un dataset interno de 7 casos. Ahora
declara su alcance junto al resultado: dice que es el dataset de regresión incorporado, pequeño, y
que **no** es la calidad global del sistema, que se mide aparte con los 255 casos.

No se implementó importar los resultados de `benchmarks/results/` ni elegir dataset desde la UI.
Lo anoto como no hecho.

---

## F33-010 — Ventana de HTTP 500 en todas las rutas autenticadas · **CERRADO**

Causa confirmada con trazas de Jaeger: el backend se reinició entre 22:04:26 y 22:05:13 UTC y el
gateway recibió `Connection refused` (`AnnotatedConnectException: backend/172.20.0.8:8080`). No fue
saturación. Y el reinicio fue el mío de la FASE 32.

`UpstreamFailureTranslatingFilter` traduce ahora conexión rechazada → **503** y timeout de lectura →
**504**, recorriendo la cadena de causas porque Reactor Netty envuelve la `ConnectException`.

Por qué importa el código: **500 afirma que la petición está rota** y que no merece reintento. La
verdad era la contraria — la petición era correcta y habría funcionado segundos después. 503 es lo
que permite a un navegador ofrecer reintento, a un balanceador dejar de enviar tráfico y a una
alerta distinguir un despliegue de un defecto.

Deliberadamente estrecho: cualquier otro fallo conserva su código. Convertir errores desconocidos
en «temporalmente no disponible» ocultaría fallos reales detrás de un estado que invita a reintentar
para siempre. Dos de los seis tests cubren justo eso.

---

## F33-011 a F33-018 — UX, accesibilidad y contratos

| ID | Corrección | Comprobado |
|---|---|---|
| **F33-011** | La URL pedida viaja en el parámetro `state` y la consume la ruta de aterrizaje; solo rutas internas, para no convertirlo en un *open redirect*. Se limpian `code`, `state`, `session_state` e `iss` con `replaceState`, para que la URL de callback no quede en el historial | Playwright: login directo a `/governance` vuelve a `/governance` |
| **F33-012** | Los dos 403 eran indistinguibles: el del backend se mostraba con su texto técnico («authenticated principal…») y el del WAF, sin cuerpo JSON, caía en el genérico «no tienes permiso», culpando al rol del usuario de un payload rechazado. Se distinguen por la presencia del contrato de error del backend | Test de interceptor |
| **F33-013** | El textarea se deshabilita durante la petición y un elemento deshabilitado no puede tener el foco, así que se iba a BODY. **Mi primera versión usó `effect`, que se ejecuta antes de actualizar el DOM, de modo que el `focus()` caía sobre un elemento aún deshabilitado y se ignoraba en silencio: leía bien y no hacía nada.** Corregido con `afterRenderEffect` | Playwright: el foco vuelve al cuadro |
| **F33-014** | `<main>` en el shell, con `display: contents` para no introducir una caja que rompa el layout de las páginas | Playwright: exactamente un landmark |
| **F33-015** | El encabezado de Risk Assessments se cortaba: el header de Material es una línea de altura fija. Truncar una clasificación de cumplimiento, o el nombre de quien la firmó, no es aceptable en una pantalla de governance | Pendiente de revisión visual |
| **F33-016** | Ver F33-006 | Verificado en el borde |
| **F33-017** | Pedir un id inexistente daba 422. Nuevo `ResourceNotFoundException`; los **8** `…NotFoundException` lo extienden y un handler propio responde 404. Por subtipo y no con handlers sueltos, para que la respuesta no dependa de qué handler recordó registrar alguien. Además, fechas con `DatePipe` en Audit y Evaluation en lugar del instante ISO con microsegundos | Verificado en el borde: 404 `EVALUATION_RUN_NOT_FOUND` |
| **F33-018** | `traceId` también en las respuestas grounded — era el único modo que no lo mostraba, y el más probable de que alguien cuestione. La cita es ahora un enlace al documento citado, resuelto con `GET /api/documents/{id}` porque esa pantalla solo lista lo subido en la sesión. **No** afirma abrir el PDF: no existe endpoint de descarga, y un control que no puede hacer lo que dice es el «botón que no hace nada» que el enunciado prohíbe. Y normalización de espacios que conserva los saltos de párrafo y colapsa los saltos de línea duros del PDF | Pendiente de revisión visual |

---

## Lo que no se ha cerrado, dicho sin rodeos

| Pendiente | Estado |
|---|---|
| **FT-050** y los otros 8 falsos `NO_ANSWER` | Abiertos. Medidos, clasificados, no corregidos |
| **FT-148** (único falso grounding por ausencia de término) | Abierto. La corrección especificada (cobertura ponderada por IDF) arriesga el caso «pedrisco»→«granizo» |
| **F33-008**, datos | Requiere tu autorización |
| **Identidad inmutable de embeddings** | Faltan 4 de los 7 campos (digest, normalización, prefijos, fecha) |
| **Resiliencia de Kafka** (8 escenarios) | No ejecutado. Quinta fase consecutiva |
| **Observabilidad por etapa** (FTS / pgvector / fusión) | No instrumentada por separado |
| **Concurrencia y fixtures documentales maliciosos** | No ejecutados |
| **Rollback probado de vuelta** | Solo el camino de ida |

---

## Aviso de seguridad, no relacionado con la lista anterior

`.env` (no versionado, correctamente ignorado por git) contiene un **`OPENAI_API_KEY` con formato
de clave real**. Junto con el hallazgo de que el despliegue tenía `embedding-provider` cayendo en
`openai`, eso significa que **esa clave se usó en llamadas reales** hasta que se corrigió: el log
muestra 21 respuestas `429 You have no credits remaining`, lo que indica que la clave era válida y
está agotada, no inválida.

No la he leído ni usado para nada más, y no aparece en ningún fichero que haya escrito.
**Recomendación: rotarla.** Una clave que ha estado en uso desde un despliegue local, en un fichero
en claro, conviene considerarla comprometida aunque no tenga saldo.
