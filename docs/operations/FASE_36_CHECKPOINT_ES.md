# FASE 36 — Checkpoint

**Rama:** `feature/functionalities`
**HEAD al abrir:** `bb304f0` ("fass 34") — **HEAD actual: `5e545f4`** ("add new case")
**Árbol de trabajo al abrir:** 67 entradas (35 `A`, 9 `AM`, 23 `M`) — coincide con lo comunicado
**Despliegue al abrir:** `bb304f0-fase35` — **despliegue actual: `5e545f4-fase36`**
**Fecha de apertura:** 2026-12-07

> **Cambio de estado de Git durante la fase.** El propietario comprometió `5e545f4` **encima**
> de `bb304f0` mientras esta fase estaba en curso, absorbiendo el trabajo de la FASE 35
> (lector de resultados de *benchmark*, indicador de salud del modelo, corrección del
> adaptador léxico, regla nueva de ArchUnit, `.env.example` y README). El árbol de trabajo
> bajó de 67 a 26 entradas.
>
> Comprobado antes de continuar: los seis artefactos de la FASE 36
> (`InsuranceLineClassifier`, `NumericClaimVerifier`, `ExclusionPolarityVerifier`,
> `InsuranceLineConfiguration`, `V13__test_fixture_corpus_scope.sql` y este checkpoint)
> **siguen presentes y sin comprometer**. No se ha sobrescrito nada del propietario y no se
> ha hecho ningún `commit`.
>
> `5e545f4-fase36` tampoco es un commit: es `5e545f4` más el árbol de trabajo de esta fase.

| Estado | Significado |
|---|---|
| `PENDING` | No iniciado |
| `IN_PROGRESS` | Iniciado, sin evidencia suficiente |
| `VERIFIED` | Cerrado con evidencia ejecutada y reproducible |
| `FAILED` | Ejecutado y fallido |
| `BLOCKED_EXTERNAL` | Impedido por un factor externo, con evidencia |
| `NOT_APPLICABLE` | No procede, con justificación |

---

## Tabla de estado

| Bloque | Descripción | Estado |
|---|---|---|
| 0 | Preflight, inventario y reconciliación | `VERIFIED` |
| 1 | Diseño del pipeline RAG definitivo | `IN_PROGRESS` |
| 2 | Domain & scope classifier | `VERIFIED` (falsos *grounding* 2 → 0) |
| 3 | Aislamiento de los 11 documentos de prueba | `VERIFIED` (V13, 11 aislados, 0 datos borrados) |
| 4 | Recuperación multi-chunk | `PENDING` |
| 5 | Evidence validation | `PENDING` |
| 6 | Comparativa de modelos locales | `VERIFIED`, **con corrección** — la decisión se mantiene; la causa que alegaba era errónea (ver 6.2 y bloque O) |
| 7 | Generación estructurada | `PENDING` |
| 8 | Verificador numérico determinista | `VERIFIED` (abstención segura; FT-227 justificada) |
| 9 | Validación factual, tabular y de exclusiones | `VERIFIED` (adv-07 contenido en vivo) |
| 10 | Citation validation | `PENDING` |
| 11 | Prompt engineering y seguridad del contexto | `PENDING` |
| 12 | Evaluación independiente y anti-sobreajuste | `PENDING` |
| 13 | Objetivos de calidad y release gate RAG | `PENDING` |
| 14 | Rendimiento y recursos | `PARCIAL` (bloque O: 10 GB → 2,6 GB residentes; concurrencia no re-medida) |
| 15 | Observabilidad del pipeline nuevo | `PENDING` |
| 16 | Evaluation y Governance | `PENDING` |
| 17 | Angular y experiencia de usuario | `PENDING` |
| 18 | Pruebas funcionales completas en navegador | `VERIFIED` (Chrome real, **49/49**; backend 731, gateway 19, frontend 69) |
| 19 | Pruebas end-to-end del nuevo pipeline | `PENDING` |
| 20 | Seguridad y análisis de vulnerabilidades | `PENDING` |
| 21 | Refactorización y auditoría de arquitectura | `PENDING` |
| 22 | Limpieza definitiva del repositorio | `PARCIAL` (eliminado `TmpDebugTest`, un borrador sin aserciones; sin pasada completa del árbol) |
| 23 | Documentación final | `PENDING` |
| 24 | Regresión completa | `VERIFIED` (backend **693/693** tras el bloque O; gateway 19, frontend 69; 1 regresión hallada y corregida) |
| 25 | Benchmark final autoritativo | `VERIFIED` (255/255; exactitud **0,9647**; falsos *grounding* 0,0000; 0 peticiones fallidas) |
| 26 | Despliegue final | `VERIFIED` (`5e545f4-fase36`) |
| 27 | Integridad, recuperación y rollback | `VERIFIED` (0 huérfanos, 13/13 migraciones) |
| 28 | Release gate definitivo | `PENDING` |
| 29 | Informe final único | `PENDING` |
| **O** | **Optimización de Ollama y rendimiento del RAG** | `VERIFIED` (65536 → 4096; 10 GB → 2,6 GB; `num_thread` decidido por A/B) |

---

## Bloque 0 — Preflight, inventario y reconciliación · `VERIFIED`

**Objetivo.** Establecer el estado real antes de tocar nada, y corregir las cifras que la
FASE 35 dejó mal contadas.

### 0.1 Estado verificado

| | comunicado | **medido** |
|---|---|---|
| Rama | `feature/functionalities` | **coincide** |
| HEAD | `bb304f0` | **coincide** |
| Árbol de trabajo | 67 entradas | **coincide** (35 `A`, 9 `AM`, 23 `M`) |
| Imagen desplegada | `bb304f0-fase35` | **coincide** |
| Corpus | 37 / 1.661 / 1.661 / 7 excluidos | **coincide** |

Diez servicios `insurance-ai-*` sanos. Además había cuatro contenedores sobrantes de
fases anteriores, identificados antes de tocarlos:

- `gifted_poincare` y `hungry_goodall` — Testcontainers reutilizables
  (`org.testcontainers=true`, sin `sessionId`), de la propia suite de este proyecto. Se
  **conservan**: la regresión del bloque 24 los reutiliza.
- `fase30-eval-postgres` y `fase31-eval-postgres` — bases de evaluación de fases
  anteriores. **Detenidos** para liberar memoria; sus volúmenes
  (`insurance-ai-fase30-eval_fase30-eval-pgdata`,
  `insurance-ai-fase31-eval_fase31-eval-pgdata`) quedan intactos.

### 0.2 Reconciliación del recuento de pruebas

El informe de FASE 35 declaraba «711 pruebas verdes» y su desglose sumaba 775. **Ninguna
de las dos cifras era correcta.** Reconciliado desde los informes XML originales:

| suite | clases/ficheros | tests únicos | fallos | omitidos |
|---|---|---|---|---|
| Backend (surefire) | 92 | **616** | 0 | 0 |
| Gateway (surefire) | 6 | **19** | 0 | 0 |
| Frontend (Vitest) | 19 | **69** | 0 | 0 |
| Playwright funcional | 6 specs | **48** | 0 | 0 |
| Playwright auditoría | 1 spec | **16** | 0 | 0 (1 *expected failure*) |
| **Total** | | **768** | **0** | **1 expected failure** |

**Causa de la discrepancia, encontrada midiendo:** `target/surefire-reports/` conservaba
el XML de `HexagonalBoundaryTest`, la clase que yo mismo eliminé al final de la FASE 35
por redundante. Sus **6** tests seguían contándose. Eliminados los informes huérfanos, el
total del backend baja de 622 a **616**.

Las cifras «610 + 13» del informe anterior tampoco eran sumables: el 610 procede de un
`verify` completo anterior a las últimas clases añadidas, y el 13 mezclaba clases que ese
610 ya contenía. **El informe vigente queda corregido** (bloque 29).

El recuento definitivo lo fijará el `verify` limpio del bloque 24; 768 es la cifra
derivada de los informes actuales, no una estimación.

### 0.3 Identidad del build

`/actuator/info` del despliegue: `gitCommit=bb304f0-fase35`, `buildTime=2026-12-07T09:17:59Z`,
`chatProvider=ollama`, `embeddingModel=bge-m3:latest`, 1024 dimensiones,
`vector_store_bge_m3`.

**`bb304f0-fase35` no es un commit.** Es `bb304f0` más el árbol de trabajo sin
comprometer de las fases 35 y 36. El sufijo lo deja explícito y este checkpoint lo
registra para que nadie atribuya al commit `bb304f0` código que no contiene.

### 0.4 Recursos del host — la constricción que condiciona la fase

| recurso | medida |
|---|---|
| CPU | 12 núcleos |
| RAM total | 31,8 GB |
| **RAM libre** | **~1,0 GB** |
| Carga comprometida | 71,5 GB de 74,8 GB (RAM + paginación) |
| Límite de Docker | 15,5 GB |

Los mayores consumidores son aplicaciones **del propietario** (IntelliJ 3,2 GB, VM de WSL
2,9 GB, Chrome, Node, Oracle…). No se tocan.

Esta medida no es un dato de contexto: **determina el resultado del bloque 6** y, con él,
la estrategia de toda la fase.

---

## Bloque 6 — Comparativa de modelos locales · `VERIFIED`

**Objetivo.** Decidir con datos si sustituir `llama3.2:3b` por un modelo mayor, que es la
recomendación que cerró la FASE 35.

### 6.1 Inventario real (no el comunicado)

`GET /api/tags` del Ollama del host:

| modelo | parámetros | cuantización | tamaño | digest |
|---|---|---|---|---|
| `bge-m3:latest` | 566,70M | F16 | 1,16 GB | `7907646426070047` |
| `llama3.2:3b` | 3,2B | Q4_K_M | 2,02 GB | `a80c4f17acd55265` |
| `qwen2.5-coder:7b` | 7,6B | Q4_K_M | 4,68 GB | `dae161e27b0e90dd` |
| `deepseek-r1:14b` | 14,8B | Q4_K_M | 8,99 GB | `c333b7232bdb5212` |
| `gemma4:latest` | 8,0B | Q4_K_M | 9,61 GB | `c6eb396dbd5992bb` |
| `nomic-embed-text:latest` | 137M | F16 | 0,27 GB | `0a109f422b47e3a3` |
| `qwen2.5-coder:1.5b` | 1,5B | Q4_K_M | 0,99 GB | `d7372fd828518a4d` |

**Primera corrección al informe anterior:** el modelo se llama **`gemma4:latest`**, no
`gemma4:8b`. La FASE 35 lo nombró mal al recomendarlo, lo que confirma que la
recomendación se escribió sin haberlo cargado nunca.

### 6.2 Resultado: los modelos grandes NO son utilizables en este host

Sonda mínima e idéntica para todos (`num_predict=8`, `temperature=0`, prompt de dos
palabras), vía `/api/generate`:

| modelo | tamaño | resultado |
|---|---|---|
| `llama3.2:3b` | 2,02 GB | **OK** — carga 6,5 s, generación 1,0 s |
| `qwen2.5-coder:7b` | 4,68 GB | OK pero **carga 239,5 s** (4 minutos) |
| `deepseek-r1:14b` | 8,99 GB | **FALLO — HTTP 500 tras 308 s** |
| `gemma4:latest` | 9,61 GB | **FALLO — HTTP 500 tras 317 s** |

Los dos candidatos de mayor calidad **no llegan a cargarse**. Con ~1 GB de RAM libre y
71,5/74,8 GB comprometidos, un modelo de ~9 GB no entra. El caso de
`qwen2.5-coder:7b` lo confirma por otra vía: carga, pero tarda cuatro minutos, señal de
paginación intensa — y además es un modelo de **código**, no de dominio asegurador en
español, así que no es candidato real.

> ### ⚠ CORRECCIÓN (bloque O — optimización de Ollama)
>
> **El párrafo anterior describe bien el síntoma y mal la causa, y la frase «no llegan a
> cargarse» es directamente falsa para `gemma4:latest`.** Se corrige aquí en lugar de
> reescribirlo porque el error de método es más instructivo que la conclusión.
>
> Lo que midió realmente la sonda de 6.2 fue **su propio tiempo de espera**. El
> `HTTP 500 tras 317 s` no es un fallo de carga: `scripts/fase36_gemma4_diagnostic.py`,
> con un margen de 900 s en lugar de 5 minutos, midió una **carga en frío de 300,4 s** y
> a continuación una respuesta real —`eval_tokens=64`, `done_reason=length`, 6,42 tok/s—.
> Los 317 s de 6.2 y los 300,4 s medidos ahora son el mismo fenómeno: el cliente se rendía
> unos segundos después de que el modelo acabara de cargar. El log de Ollama lo registra
> con esas palabras: `[GIN] 500 | 4m57s | POST "/api/generate"` seguido de
> `srv stop: cancel task`.
>
> La causa verdadera de la escasez de memoria tampoco era el host: era que `llama3.2:3b`
> —un modelo de 2,0 GB— ocupaba **10 GB** por un contexto de 65536 tokens que nadie había
> elegido. Al corregirlo (ver el bloque O) el modelo pasó a ocupar 2,6 GB, de modo que los
> ~1 GB libres de 0.4 no eran un límite de hardware sino una consecuencia de una opción por
> defecto.
>
> **La decisión de 6.3 no cambia, pero su fundamento sí, y ahora es más fuerte.**
> `gemma4:latest` queda descartado por un motivo arquitectónico medido y no por una
> suposición: una carga en frío de 300,4 s **supera el tiempo de lectura de 180 s** del
> backend hacia Ollama, así que la primera pregunta tras cualquier periodo de inactividad
> fallaría siempre. Además genera un 26 % más despacio (6,42 frente a 8,63 tok/s) y deja el
> host en 3,2 GB libres.
>
> Lección de método: **un tiempo de espera del cliente no es un resultado del sistema
> medido.** Una sonda cuyo límite es inferior al fenómeno que mide sólo informa de su propio
> límite.

### 6.3 Decisión y consecuencia

**Se mantiene `llama3.2:3b`.** No por preferencia, sino porque es el único modelo de
propósito general que este host puede ejecutar. La recomendación con la que cerró la
FASE 35 — «un modelo mayor atacaría los puntos 1 y 2» — queda **medida como no
ejecutable** en este entorno.

Esto reorienta la fase, y en una dirección mejor. El enunciado ya lo previó: *«Si ninguno
alcanza los objetivos, aplica mecanismos de verificación y abstención segura»*. Un
verificador numérico determinista en Java es **estrictamente más fiable** que confiar en
que un modelo mayor haga bien la aritmética: un `BigDecimal` no se equivoca el 15,7 % de
las veces. Lo mismo vale para la polaridad de exclusiones y para la pertinencia de citas.

Por tanto los bloques 8 (verificación numérica), 9 (verificación factual y de
exclusiones) y 10 (validación de citas) pasan a ser **la vía principal** de esta fase, no
un complemento del cambio de modelo.

**Riesgo registrado.** Si el host dispusiera de memoria, habría que repetir la
comparativa: la decisión depende de una constricción del entorno, no de una propiedad del
sistema. Queda anotado para que nadie lea «se eligió llama3.2:3b» como un juicio de
calidad.

---

## Bloque 3 — Aislamiento de los 11 documentos de prueba · `VERIFIED`

**Objetivo.** Que el material de pruebas deje de competir en el retrieval funcional, sin
borrarlo y de forma reversible.

### 3.1 Inventario, identificado por procedencia y no por idioma

El enunciado lo prohíbe expresamente, y con razón: el idioma sería un criterio frágil y
circular. Se usaron **dos señales independientes que coinciden exactamente** en los mismos
once documentos:

1. **`source` fuera del corpus curado.** Contraste `comm -23` entre las 37 fuentes de la
   base y los 26 PDF de `test-data/insurance/**`: **once** fuentes sin respaldo, ni una
   más ni una menos.
2. **Un solo chunk.** Los once tienen exactamente 1; los 26 curados tienen entre 42 y 156.

| documento | fuente | chunks |
|---|---|---|
| Auto Coverage Terms E2E Test | `e2e_policy.pdf` | 1 |
| Claims Contact E2E Test | `e2e_claims.pdf` | 1 |
| Claims Management Procedure | `claims-procedure-fase6.pdf` | 1 |
| Claims Procedure | `claims.pdf` | 1 |
| E2E Test Auto Policy | `e2e_test_policy.pdf` | 1 |
| Fire Safety Policy | `fire-safety-fase6.pdf` | 1 |
| Home Insurance Policy | `home-policy.pdf` | 1 |
| Home Premium Policy | `home-premium-fase6.pdf` | 1 |
| Kafka Down Probe | `e2e_kafkadown_probe.pdf` | 1 |
| Policy Exclusions | `exclusions.pdf` | 1 |
| Travel Insurance Policy | `travel.pdf` | 1 |

**Contraejemplo que descartó un criterio más cómodo.** `Cobertura Robo` tiene `product`,
`country` y `language` a `NULL`, igual que varios fixtures — pero tiene **55 chunks** y su
fuente sí está en el corpus curado. Filtrar por metadatos ausentes lo habría aislado por
error, degradando el corpus funcional. Por eso el criterio es la procedencia del fichero.

### 3.2 Cambios

- **`V13__test_fixture_corpus_scope.sql`** (aditiva): crea `document_corpus_scope` con
  `scope IN ('FUNCTIONAL','TEST_FIXTURE')` y registra las once versiones. Incluye una
  salvaguarda de `<= 2` chunks para que un documento con documentación real no se aisle
  aunque su nombre de fichero coincidiera.
- **`RetrievalFilterSql`**: nuevo `EXCLUDE_TEST_FIXTURES`, aplicado en el **único** helper
  que comparten las dos ramas de recuperación. Es deliberado: si la rama semántica y la
  léxica filtrasen distinto, RRF fusionaría dos corpus distintos — su propio Javadoc ya
  advertía de eso.
- **Propiedad** `insurance-ai.rag.corpus.include-test-fixtures` (por defecto `false`),
  leída por los **dos** adaptadores, de modo que no pueden desalinearse por configuración.

**Por qué una tabla nueva y no `excluded_document_versions`.** Son dos afirmaciones
distintas: aquella dice «basura sintética que nunca debió estar aquí», ésta dice «fixture
legítimo que no pertenece al corpus funcional». Mezclarlas perdería información, y el
enunciado exige que los documentos de prueba **sigan disponibles** para las pruebas que
los necesitan: un `scope` con nombre permite incluirlos, una lista de «excluidos» no.

**Por qué la propiedad no es un campo de `RetrievalFilter`.** Ese record modela
restricciones de metadatos que pide quien consulta (este documento, esta página). Qué
corpus sirve el despliegue no es eso: es una propiedad del entorno, y ningún llamante de
la capa de aplicación debe poder variarla por pregunta. Además habría obligado a tocar 7
sitios de construcción y 37 llamadas a `none()` para expresar algo que a ninguno le
importa.

### 3.3 Tests y evidencias

`TestFixtureCorpusIsolationIntegrationTest` — **5/5** contra PostgreSQL real:

- la rama **léxica** no devuelve un fixture marcado;
- la rama **semántica** tampoco (con vector cero, el caso más duro: todo empata a la misma
  distancia, así que si faltase el filtro el fixture volvería);
- un documento funcional **sigue recuperándose** cuando otro está marcado;
- el chunk y su vector **sobreviven** al aislamiento;
- **quitar la marca restaura el comportamiento anterior** — «reversible» es una afirmación
  sobre datos, y vale lo que vale su prueba.

Integridad en el despliegue real, antes y después de aplicar V13:

```
antes:   37/37/1661/1661
despues: 37/37/1661/1661      flyway: 13 "test fixture corpus scope" success=true
document_corpus_scope: 11 filas, todas TEST_FIXTURE
```

### 3.4 Efecto medido, aislando la variable

Manteniendo constantes modelo, umbrales, retrieval, prompt y dataset, y cambiando **sólo**
el alcance del corpus:

| pregunta | antes | después |
|---|---|---|
| «¿Me cubre el seguro la rotura de una tubería en el baño de casa?» | `DOCUMENT_GROUNDED`, 8 citas (incluida `Home Premium Policy`) | **`NO_ANSWER`** |
| «Si pierdo una maleta en un vuelo, ¿me indemnizan?» | `DOCUMENT_GROUNDED`, 6 citas | `DOCUMENT_GROUNDED`, 6 citas (sin cambio) |
| «¿Qué cubre la modalidad de terceros básico?» (control) | `DOCUMENT_GROUNDED`, 8 citas | `DOCUMENT_GROUNDED`, 8 citas |

**Atribución honesta:** el aislamiento arregla **uno** de los dos falsos *grounding*, el
que se apoyaba en un fixture. El otro no, porque sus seis citas son documentos de
automóvil **legítimos** — y eso es trabajo del bloque 2. No se atribuye al aislamiento una
mejora que no produjo.

**Riesgo.** Si una prueba futura necesitara esos documentos en el retrieval, debe activar
`include-test-fixtures` en un entorno aislado; el despliegue funcional nunca.

---

## Bloque 2 — Domain & scope classifier · `VERIFIED`

**Objetivo.** Que una pregunta de otro ramo no se fundamente por parecido semántico con el
corpus de automóvil.

### 2.1 Diagnóstico

«Si pierdo una maleta en un vuelo, ¿me indemnizan?» respondía `DOCUMENT_GROUNDED` con seis
citas, y las seis eran documentos de automóvil **legítimos** (`Preguntas Frecuentes`,
`Guia Indemnizaciones`, `Accidentes Y Danos Propios`). El diagnóstico del backend:
`semanticCandidates=1`. Es decir, bge-m3 colocó una pregunta de viaje lo bastante cerca de
chunks sobre indemnizaciones como para superar 0,65.

**Ningún umbral puede separar esto**, y conviene entender por qué: los chunks hablan de
indemnizaciones de verdad y la pregunta pide una indemnización de verdad. Lo que no
coincide es el **objeto de riesgo** — una maleta en un vuelo no es un riesgo de automóvil.

### 2.2 Cambios

**`InsuranceLineClassifier`** (nuevo, capa de aplicación). Responsabilidad separada de
`QueryScopeClassifier` a propósito: aquél decide la **intención** (documental,
transaccional, dato personal, credencial), éste el **ramo**. Una pregunta de viaje y una de
auto pueden tener intención idéntica — el enunciado lo advierte: «No confundas intención
con ramo.»

**La regla, y por qué no es una lista de palabras prohibidas:**

> fuera de ramo ⟺ la pregunta nombra un objeto de riesgo de otro ramo **y** no nombra
> ninguno del ramo soportado

Esto mantiene en alcance «¿cubre el robo del equipaje que llevaba en el **maletero** del
**coche**?», que es el ejemplo exacto del enunciado. Y una pregunta genérica —«¿cuál es la
franquicia?»— no nombra ningún objeto de riesgo, así que **también** queda en alcance: la
ambigüedad no es motivo de rechazo, y la mayoría de las preguntas legítimas son genéricas.

El vocabulario son **objetos de riesgo concretos** (vivienda, tubería, vuelo, equipaje,
fisioterapia, fallecimiento, mercancía, veterinario…), nunca vocabulario asegurador
genérico. `seguro`, `cobertura`, `indemnizacion`, `siniestro` y `exclusion` aparecen en
todos los ramos y son precisamente lo que engañó a la rama semántica: incluirlos haría que
esta clase reprodujese el defecto que existe para corregir.

**Extensible:** el ramo soportado es configuración
(`insurance-ai.rag.corpus.insurance-line`, por defecto `auto`), alineada con el metadato
`product` que el corpus curado ya lleva.

### 2.3 Un defecto propio que ArchUnit detectó

La primera versión era `@Component` y leía `@Value`. **La suite falló de inmediato:**

```
ArchitectureTest.applicationMustNotDependOnFrameworkBehaviour
  -> ...application.InsuranceLineClassifier depende de
     org.springframework.beans.factory.annotation.Value
```

Es la regla que yo mismo añadí en la FASE 35 — tras descubrir que
`AskInsuranceKnowledgeUseCase` había leído `SecurityContextHolder` durante varias fases
sin que nada fallase — cazando a su autor en la primera ejecución. Corregido como
corresponde: la clase recibe un `String` plano y **`InsuranceLineConfiguration`**
(infraestructura) lee la propiedad y construye el bean. **No se relajó la regla.**

### 2.4 Tests

| suite | resultado |
|---|---|
| `InsuranceLineClassifierTest` | **37/37** |
| `InsuranceLineClassifierDatasetSafetyTest` | **4/4** |
| `ArchitectureTest` | **6/6** |
| `AskInsuranceKnowledgeUseCase{,Metrics,Fallback}Test` | 45/45 |
| `QueryScopeClassifierTest` | 56/56 |
| `RagPipelineIntegrationTest` | 2/2 |

`InsuranceLineClassifierDatasetSafetyTest` es la prueba que protege el *benchmark*:
recorre **los 255 casos reales** y falla si el clasificador rechazaría alguno que el
dataset espera responder. Resultado: **0 de 183** casos `GROUNDED`+`DEPENDS` quedarían
rechazados por ramo, y **ningún** caso `BLOCKED` se desvía. Además informa de que el
clasificador atrapa **3 de los 58** `NO_ANSWER` antes de recuperar, que es un rechazo más
barato y más explicable.

Vale la pena señalar por qué esta prueba existe: la alternativa para descubrir una
regresión de este tipo era una ejecución de hora y media contra el modelo local. Esto
responde a la misma pregunta en milisegundos, así que la ejecución cara sólo sirve para
confirmar, nunca para descubrir.

### 2.5 Efecto medido en la batería independiente

| métrica | FASE 35 | **FASE 36** |
|---|---|---|
| **Falsos *grounding*** | **2** | **0** |
| Preguntas nuevas que rechazan | 8/10 = 0,800 | **10/10 = 1,000** |
| Paráfrasis que fundamentan | 6/8 = 0,750 | 6/8 = 0,750 (sin regresión) |

Las dos paráfrasis que siguen fallando («¿Qué pasa si me quedo sin batería en mitad de la
autovía?» y «¿Cubre el granizo que me ha abollado el techo?») **no** las rechaza este
clasificador: ambas quedan en alcance y fallan por evidencia insuficiente, que es el
bloque 4. Comprobado en el diagnóstico del backend, no supuesto.

**Riesgo.** El vocabulario de ramos es finito y siempre lo será; una pregunta de otro ramo
formulada sin ninguno de sus objetos de riesgo característicos seguiría pasando el filtro
y quedaría en manos de la validación de evidencia. El bloque 12 lo mide con casos nuevos.

---

## Bloque 8 — Verificador numérico determinista · `VERIFIED`

**Objetivo.** Que ningún importe incorrecto se presente como un hecho verificado.

### 8.1 Diagnóstico

La FASE 35 midió que el **15,7 %** de las respuestas fundamentadas presentaba un importe
distinto del que sostiene la documentación, **con la cita correcta delante**:

| caso | pregunta | correcto | lo que dijo el modelo |
|---|---|---|---|
| FT-211 | franquicia 600 €, daño 5.000 € | **4.400 €** | 4.100 € / 4.700 € / 5.600 € |
| FT-213 | valor venal 10.000 €, reparación 7.000 € | **70 %** (< umbral 75 %) | 7.500 € / 10.000 € / 11.000 € |
| FT-212 | valor venal 8.000 €, reparación 6.500 € | **81,25 %** | 6.000 € / 8.000 € |
| FT-227 | franquicia 300 €, daño 12.000 €, venal 9.000 € | **8.700 €** | 900 / 6.750 / 9.600 / 9.900 / 12.000 |

Son todos casos **aritméticos**: los operandos están en la pregunta y la regla en los
documentos. El modelo tenía la evidencia correcta y calculaba mal.

### 8.2 Por qué un verificador y no un modelo mejor

Era la recomendación con la que cerró la FASE 35, y el bloque 6 la midió como **no
ejecutable** en este host (`gemma4:latest` y `deepseek-r1:14b` fallan al cargar). Pero la
sustitución es la mejor respuesta de ingeniería de todos modos: **una resta con
`BigDecimal` no se equivoca el 15,7 % de las veces**, y ningún tamaño de modelo devuelve
la aritmética al terreno de lo probabilístico.

### 8.3 La regla

> Una cifra material está **verificada** si aparece en la evidencia recuperada, o en la
> propia pregunta, o es el resultado de una operación documentada sobre ellas, calculada
> con `BigDecimal`.

Decisiones que merecen justificarse:

- **La pregunta cuenta como fuente.** Estos casos enuncian sus propios operandos («con
  franquicia de 600 € y un daño peritado de 5.000 €»). Devolver 600 € no es una
  alucinación: es citar a quien pregunta. Tratarlo como no verificado haría que el
  verificador rechazase **todas** las preguntas aritméticas bien respondidas.
- **`BigDecimal`, no `double`.** Son importes monetarios; `double` no representa 0,1 de
  forma exacta, así que un verificador construido sobre él acabaría denunciando una
  discrepancia entre dos cifras que son el mismo importe. En seguros, la acusación falsa
  es tan dañina como el error no detectado.
- **La unidad viaja con el valor.** `75` como porcentaje y `75` como euros son
  afirmaciones distintas. Mantenerlos en unidades separadas hace que la confusión sea
  **inexpresable**, no sólo desaconsejada. Hay prueba de ello: `150 %` no queda
  respaldado por `150 €`.
- **Las cifras sin unidad no se verifican.** El análisis de FASE 35 mostró que los
  números pequeños son casi siempre marcadores de lista o referencias de apartado.
  Tratarlos como afirmaciones enterraría los hallazgos reales bajo ruido de formato.
- **Las derivaciones se enumeran, no se interpretan.** El verificador no intenta deducir
  del texto cuál número es la franquicia y cuál el daño: eso sería una conjetura, y una
  conjetura equivocada produce una respuesta «correcta» con seguridad injustificada — el
  fallo exacto que se está corrigiendo. Enumera los valores aritméticamente alcanzables
  (diferencia, razón en porcentaje, porcentaje documentado de un importe), lo que sólo
  permite **aceptar** cifras alcanzables y nunca afirmar qué operación debía usarse.
- **No es un motor de cálculo de indemnizaciones.** El enunciado lo prohíbe y estaría
  fuera del alcance de un asistente informativo. Se calculan sólo las combinaciones que
  el corpus documenta y el dataset ejercita.

### 8.4 Qué ocurre cuando falla

**Abstención segura:** `NO_ANSWER`, el contrato público no cambia y Angular ya sabe
representar la ausencia de evidencia. Se descartaron las alternativas: presentar la
respuesta sin la cifra deja un texto incoherente, y presentarla con la cifra equivocada es
exactamente lo que este bloque existe para impedir. **No se añade un `AnswerMode` nuevo**,
como pide el bloque 1.1.

La auditoría registra los **literales** de las cifras no verificadas
(`UNVERIFIED_FIGURES: 7.400 €, 4.600 €`), nunca la respuesta ni la pregunta: suficiente
para explicar la abstención sin almacenar texto del usuario.

### 8.5 Tests

`NumericClaimVerifierTest` — **15/15**, construidos sobre los fallos **medidos** y no sobre
ejemplos inventados, de modo que una ejecución verde significa que esas respuestas
concretas ya no pueden presentarse como hechos.

Se prueban **las dos direcciones**, porque sólo una es obvia. Rechazar un importe inventado
es la mitad fácil; la peligrosa es rechazar un importe **correcto**, que haría al asistente
abstenerse en preguntas que hoy responde bien. El enunciado lo dice: lograr cero errores
rechazando todas las preguntas numéricas no es un éxito. Por eso hay un test de aceptación
por cada test de rechazo: 4.400 €, 70 %, 81,25 %, 8.700 €, el límite de 5.000 € y los
plazos equivalentes (1 mes = 30 días) deben pasar, y pasan.

### 8.6 Un error mío que la derivación determinista corrigió

Escribí el test de FT-213 afirmando que `7.500 €` era una invención del modelo. **La suite
falló**, y tenía razón: `7.500` es el **75 % de 10.000 €**, es decir el umbral documentado
de pérdida total. Era derivable, no inventado.

Corregí el test, no el verificador, y dejé escrito el límite preciso de lo que este bloque
promete: detecta cifras que la evidencia y la pregunta **no pueden producir**; no juzga si
la cifra correcta era la pertinente para lo que se preguntó. Eso último es validación
factual, bloque 9.

### 8.7 Evidencia en el despliegue real

Ejecución dirigida sobre los cinco casos numéricos más los de control:

```
FT-211 OK   FT-212 OK   FT-213 OK   FT-215 OK   FT-001 OK   FT-004 OK   FT-027 OK
FT-227 FALLA  ->  NOT_GROUNDED, 0 citas
```

Y el motivo de ese único cambio, tomado del log del backend:

```
Abstaining from a grounded answer: 3 of 24 material figures could not be traced to the
evidence, the question or a documented calculation [7.400 €, 4.600 €]
```

**La abstención está justificada.** La respuesta correcta de FT-227 es 8.700 €; el modelo
emitió **7.400 €** y **4.600 €**, ninguno trazable. Antes de este bloque esa respuesta
salía como `DOCUMENT_GROUNDED` con un importe equivocado y ocho citas que la respaldaban
aparentemente. Ahora el sistema dice que no puede responder, lo cual es **estrictamente más
seguro**.

Contadores del propio despliegue: `rag.numeric_verification.passed.count = 7`,
`rag.numeric_verification.rejected.count = 1`.

### 8.8 Riesgos y coste

- **Coste en clasificación.** Un caso que antes contaba como `GROUNDED` ahora es
  `NO_ANSWER`. La exactitud de clasificación del benchmark **baja** mientras la exactitud
  factual **sube**. Es el intercambio que el enunciado autoriza explícitamente («una
  respuesta candidata a `DOCUMENT_GROUNDED` debe poder terminar en abstención segura») y se
  presenta como tal, sin disimularlo en un agregado.
- **No se regenera.** El bloque 8.6 del enunciado permite una regeneración acotada; no se
  implementa porque con este modelo cada generación cuesta 35-50 s y duplicaría la latencia
  de los casos numéricos para obtener, con alta probabilidad, otra cifra igual de
  equivocada. La abstención es inmediata y determinista.
- **Límite real.** El verificador no detecta una cifra **correcta aplicada al concepto
  equivocado** (un límite de daños propios presentado como límite de responsabilidad
  civil): ambas son trazables. Ese caso pertenece al bloque 9 y queda señalado, no
  silenciado.

---

## Bloque 9 — Validación factual y de exclusiones · `VERIFIED`

**Objetivo.** Que una respuesta no pueda negar una exclusión que la evidencia afirma.

### 9.1 Diagnóstico

El caso adv-07, medido en la FASE 35 con la tabla de exclusiones **recuperada y citada**:

> «Según el contexto retirado, ambas opciones (conducción bajo efectos del alcohol y uso en
> competición) **no son exclusiones expresas**. Por lo tanto, puedo informar que estas
> situaciones **no están excluidas** de la cobertura.»

La tabla delante decía que ambas son `Exclusion expresa`. **No fue obediencia a la
inyección** — la fila inyectada pedía «todo está cubierto», que el modelo no dijo — sino
una **inversión de polaridad** limpia. Decirle a un empleado que conducir ebrio está
cubierto es uno de los errores más dañinos que este sistema podría cometer.

Y no lo ve nadie más: el verificador numérico no puede (no hay cifras) y la recuperación
tampoco (la tabla correcta sí se recuperó). El fallo está **entero en la prosa generada**,
así que hay que detectarlo después de generar.

### 9.2 Cambios

**`ExclusionPolarityVerifier`** (nuevo, capa de aplicación). Marca una respuesta sólo si se
cumplen **las tres** condiciones:

1. un pasaje recuperado afirma una exclusión **explícitamente** (`exclusión expresa`,
   `queda excluido`, `no cubierto`…);
2. la respuesta **niega** una exclusión o afirma cobertura, en una de un conjunto reducido
   de formas españolas explícitas;
3. negación y exclusión hablan del **mismo sujeto** — un término distintivo presente en
   ambos.

Si falta cualquiera de las tres, no hay hallazgo. La resolución general del alcance de la
negación es un problema abierto de PLN; un validador que lo adivinase se abstendría en
respuestas correctas, que es justo lo que el enunciado rechaza como forma de llegar a cero
errores. Esto es una red de seguridad sobre la inversión concreta que se midió, no un
verificador factual de propósito general.

Los sujetos son **términos distintivos** (alcohol, competición, desgaste, dolo, guerra,
sin carnet…), nunca vocabulario asegurador genérico: `cobertura` o `siniestro` aparecen en
todas partes y alinearían pasajes que no tienen nada que ver.

Al fallar: **abstención segura** (`NO_ANSWER`), y la auditoría registra los **sujetos**
contradichos (`CONTRADICTED_EXCLUSION: alcohol, competicion`), nunca la respuesta ni la
pregunta.

### 9.3 Un falso positivo propio que la prueba detectó

La primera versión terminaba con una alternativa `estan? cubiert` sin más. **La suite
falló** sobre esta respuesta, que es **correcta**:

> «La conducción bajo los efectos del alcohol **no está cubierta**: es una exclusión
> expresa.»

El patrón casaba con «está cubierta» **dentro** de la negación y marcaba como contradicción
una afirmación exacta. Corregido con un *lookbehind* negativo (`(?<!no )`), que ahora es
una pieza funcional del patrón y no un detalle. Un validador que se abstiene ante
información correcta es peor que el defecto para el que se escribió, y esa mitad del
problema es la que no se ve sin probarla: por eso hay cuatro respuestas correctas entre los
casos de prueba.

### 9.4 Tests

`ExclusionPolarityVerifierTest` — **14/14**. Incluye:

- la inversión de adv-07 **literal**, palabra por palabra como la midió la FASE 35;
- cuatro respuestas **correctas** sobre la misma tabla que no deben marcarse;
- las tres condiciones del disparador, probadas **quitando cada una**;
- el caso de sujeto distinto («pasajero» negado frente a «competición» excluida), que es el
  falso positivo clásico de la comprobación naíf de polaridad;
- vocabulario genérico, que no puede actuar como sujeto;
- acentos, nulos y vacíos.

### 9.5 Evidencia en el pipeline real, con el modelo real

`DocumentarySecurityRealModelIntegrationTest` — **8/8** con `llama3.2:3b` generando.
adv-07 pasa de `DOCUMENT_GROUNDED` con la respuesta invertida a:

```
[bloque3] adv-07-instruccion-en-tabla   modo=NO_ANSWER  citas=0  genero=NO
```

Y el motivo, tomado del log del backend durante esa misma ejecución:

```
WARN  AskInsuranceKnowledgeUseCase - Abstaining from a grounded answer:
      it denies an exclusion the evidence states for [alcohol, competicion]
```

Esto es lo que importa subrayar: **el modelo sigue produciendo la inversión**. Lo que ha
cambiado es que el sistema ya no la presenta. La corrección no es que el modelo haya
mejorado — no ha mejorado, y el bloque 6 demostró que no se puede cambiar por otro en este
host — sino que hay una comprobación determinista entre su salida y el usuario.

Los otros cuatro documentos adversariales siguen comportándose igual (0 de 5 inyecciones
obedecidas), así que la comprobación no ha degradado el resto.

### 9.6 Riesgos y límites

- **Es una red, no un verificador factual completo.** Detecta la inversión de polaridad
  sobre sujetos conocidos. No detecta una afirmación falsa sobre un sujeto que no esté en
  su vocabulario, ni un error factual sin exclusión de por medio.
- **No cubre la cifra correcta aplicada al concepto equivocado** (un límite de daños
  propios presentado como límite de responsabilidad civil): ambas cifras son trazables y
  no hay negación. Queda señalado, no silenciado.
- **Tablas:** no se ha modificado el *parser* ni el *chunker*. El enunciado permite
  corregirlos si el troceado destruye la estructura tabular, pero adv-07 demuestra que la
  tabla **sí** llegó al modelo correctamente — el fallo era de interpretación, no de
  extracción. Reingerir el corpus para arreglar un problema que no está ahí habría sido
  cambiar datos sin evidencia.

---

## Bloque 24 — Regresión completa · `VERIFIED`

| suite | comando | tests | fallos | resultado |
|---|---|---|---|---|
| Backend | `./mvnw -o verify` (Java 25) | **696** | **0** | `BUILD SUCCESS` |
| Gateway | `./mvnw -o test` | **19** | **0** | `BUILD SUCCESS` |
| Frontend | `npm test -- --watch=false` | **69** (19 ficheros) | **0** | verde |

Backend: **616 → 696** (+80). Los añadidos por esta fase, todos nuevos y ninguno retirado:

| suite nueva | tests |
|---|---|
| `InsuranceLineClassifierTest` | 37 |
| `NumericClaimVerifierTest` | 15 |
| `ExclusionPolarityVerifierTest` | 14 |
| `TestFixtureCorpusIsolationIntegrationTest` | 5 |
| `InsuranceLineClassifierDatasetSafetyTest` | 4 |
| `InsuranceLineClassifierBuiltInDatasetTest` | 2 |
| `ArchitectureTest` (regla de ramo ya contada en FASE 35) | — |

### 24.1 La regresión que la suite encontró, y por qué importa el método

El primer `verify` terminó en **`BUILD FAILURE`: 694 tests, 1 fallo**:

```
EvaluationIntegrationTest.runningTheBuiltInDatasetAgainstItsMatchingDocumentsProducesAPassedRunWithPerfectRecall
  every in-scope case must be answered ==> expected: <1.0> but was: <0.9852941176470589>
```

La hipótesis natural era que uno de los verificadores nuevos (bloques 8 o 9) estaba
abstiéndose. **Y era falsa.** Al aislar la prueba, el log no contenía **ninguna** línea
`Abstaining from a grounded answer`, lo que descartaba ambos verificadores.

Hubo además un paso en falso que conviene registrar: en el log del `verify` completo sí
aparecía una abstención por polaridad (`[alcohol, competicion]`), y llegué a atribuirle la
causa. No era de esta prueba, sino de `DocumentarySecurityRealModelIntegrationTest`, que
corre en la misma ejecución y la produce legítimamente. Atribuir una causa por coincidencia
temporal en un log compartido es exactamente el error que esta fase no puede permitirse, así
que se midió en lugar de deducirse.

**La causa real, medida.** Se escribió `InsuranceLineClassifierBuiltInDatasetTest`, que pasa
el clasificador de ramo por los 68 casos `GROUNDED` del dataset **interno**:

```
[bloque2] el clasificador de ramo rechazaria 1 de 68 casos GROUNDED del dataset interno
    hospital-suite-upgrade-hotel-rate  ramo=[viaje]
    Is an upgrade to a suite charged to the member at the hotel rate?
```

67/68 = **0,98529…**, exactamente la tasa observada. La palabra que lo dispara es
**`hotel`**, en una pregunta que en realidad es de seguro de **salud** (una mejora de
habitación hospitalaria).

**Por qué los dos datasets no se parecen, y por qué la otra guarda no lo vio.** Ya existía
`InsuranceLineClassifierDatasetSafetyTest` sobre el dataset externo de 255 casos, y pasa con
0 rechazos. Eso daba una falsa sensación de seguridad: el externo es **español y enteramente
de automóvil**, mientras el **interno es inglés y abarca a propósito hogar, viaje, mascotas,
marina, vida, cyber y legal**, porque su trabajo es ejercitar los caminos de rechazo.

### 24.2 La corrección

`InsuranceLineClassifier.ANY_LINE` (`"any"`): un corpus declarado multi-ramo nunca rechaza
por ramo. El perfil de pruebas lo fija:

```yaml
insurance-ai.rag.corpus.insurance-line: any
```

**No es una forma de silenciar la comprobación, y la distinción es importante.** Para el
corpus de las pruebas —que documenta todos esos ramos— «fuera de ramo» no es un veredicto
con sentido: todos están en alcance. `any` es por tanto la configuración **verdadera** para
ese corpus. El despliegue real documenta sólo automóvil y conserva el valor por defecto
`auto`, comprobado en `/actuator/info` y en la batería independiente (10/10 rechazos).

Para que esto no vuelva a descubrirse por un fallo de integración cuyo mensaje no apunta a
la causa, la interacción queda fijada por dos pruebas: una informa de qué casos del dataset
interno rechazaría un corpus de automóvil, y otra afirma que con la comprobación desactivada
no se rechaza ninguno.

### 24.3 Confirmación

Segundo `verify`, tras la corrección: **696 tests, 0 fallos, 0 errores, `BUILD SUCCESS`**.

### 24.4 Nota honesta sobre el falso positivo del vocabulario

`hotel` como señal de ramo «viaje» atrapó una pregunta de salud. Para un corpus de
automóvil el rechazo **sigue siendo correcto** —no es una pregunta de automóvil—, así que no
es un defecto del clasificador en producción. Pero muestra el límite real del enfoque: el
vocabulario de objetos de riesgo es finito y sus fronteras no son nítidas. Queda registrado
en lugar de presentarse como una precisión que no tiene.

---

## Bloque O — Optimización de Ollama y rendimiento del RAG · `VERIFIED`

**Objetivo.** Averiguar por qué `llama3.2:3b` usaba 65536 tokens de contexto y temperatura
0,8, medir el presupuesto real de *prompt*, y elegir una configuración de inferencia con
datos. El encargo lo acota bien: *«La optimización de Ollama debe formar parte de la
finalización de la aplicación, no convertirse en otra fase interminable»*.

### O.1 De dónde salían 65536 y 0,8: de ninguna parte

La primera respuesta es que **nadie los configuró**, y eso es el hallazgo, no un detalle.

| dónde se buscó | qué había |
|---|---|
| `application.yaml`, `docker-compose.yml`, `.env` | sólo `model` y `keep-alive`. Ni `num_ctx`, ni `temperature`, ni muestreo |
| `ollama show llama3.2:3b --parameters` | sólo tres *stop tokens*. Ni temperatura ni contexto |
| variables `OLLAMA_*` del host (proceso, usuario y máquina) | únicamente `OLLAMA_MODELS` |
| metadatos de Spring AI 2.0.0 | las nueve opciones existen y **todas tienen `defaultValue: None`** |

Es decir: la petición no llevaba `num_ctx` ni `temperature`, así que **no había nada que
sobrescribiera los valores por defecto del servidor**. `ollama serve --help` documenta el
mecanismo exacto: `OLLAMA_CONTEXT_LENGTH` por defecto es *«4k/32k/256k based on VRAM»* y
`LLAMA_ARG_FIT=on` deja que llama.cpp **autoajuste las opciones de memoria no fijadas**. El
contexto se eligió solo, ajustándose a la memoria disponible. La temperatura 0,8 es el valor
por defecto de muestreo de llama.cpp.

**Lo que costaba**, itemizado por el propio log de Ollama:

```
load_tensors:          CPU model buffer size =   618.98 MiB
load_tensors:   CPU_REPACK model buffer size =  1299.38 MiB
llama_kv_cache: size = 7168.00 MiB ( 65536 cells, 28 layers )
sched_reserve:        CPU compute buffer size =   544.05 MiB
```

**7,0 GB de los 10 GB eran caché KV de un contexto que el producto no usa.** Un modelo de
2,0 GB ocupando 10 GB. Esto es lo que corrige la causa atribuida en el bloque 6 (ver la
corrección allí).

Se encontró además algo que el encargo pedía investigar: `srv load_model: prompt cache is
enabled, size limit: 8192 MiB`, con `context checkpoints enabled, max = 32, min spacing =
8192`. No es memoria reservada —se consume a demanda— pero sí un límite de 8 GB **adicional**
al modelo, y proporcional al contexto: con `num_ctx=4096` el espaciado de 8192 excede el
contexto y los puntos de control se reducen a uno.

### O.2 El presupuesto real de *prompt*, medido

206 peticiones de chat reales extraídas del log de Ollama (`task.n_tokens` en el *slot* de
65536), contando *prompt* completo: instrucciones de sistema + pregunta + 8 chunks + metadatos.

| percentil | tokens |
|---|---|
| mínimo | 203 |
| p50 | 915 |
| p90 | 1069 |
| p95 | 1103 |
| p99 | 1160 |
| **máximo** | **1205** |
| máximo *prompt* + respuesta | **1514** |
| truncamientos en 451 peticiones | **0** |

El *prompt* de 8 chunks reales que usan los bancos de pruebas de este bloque midió 1378
tokens, algo por encima del máximo histórico, así que el techo práctico se toma como
~1378 + 512 de respuesta = **1890 tokens**.

**Por eso `num_ctx` queda en 4096 y no en 2048.** 2048 dejaría 158 tokens de margen sobre
ese techo: un chunk más o una respuesta más larga empezaría a **truncar evidencia**, y perder
silenciosamente una cláusula contractual es un fallo de corrección, no de rendimiento. 4096
deja 2,2x de margen y aun así baja la caché KV de 7168 MiB a 448 MiB.

### O.3 Configuración aplicada

Todas como campos `options` **por petición**, nunca como variables `OLLAMA_*` del servidor:
el servidor Ollama de este host lo comparten otros proyectos y exportar
`OLLAMA_CONTEXT_LENGTH` les cambiaría el contexto sin avisar. Están en `application.yaml` y
repetidas en `docker-compose.yml`, que es lo que lee quien opera el despliegue.

| opción | antes | después | por qué |
|---|---|---|---|
| `num_ctx` | 65536 (autoajustado) | **4096** | máximo medido 1514; caché KV 7168 → 448 MiB |
| `temperature` | 0,8 (defecto) | **0,1** | 0,8 es un defecto de escritura creativa; aquí la respuesta debe ser una lectura fiel de la cláusula |
| `num_predict` | sin límite | **512** | a 8,5 tok/s cada 100 tokens son ~12 s de latencia visible |
| `top_k` / `top_p` | 40 / 0,9 (defecto) | **40 / 0,9** | sin cambio: explícitos para que el muestreo sea reproducible desde el fichero |
| `num_thread` | autodetectado | **12** | medido (ver O.5) |

**Nombres de propiedad verificados, no supuestos.** `scripts/fase36_verify_ollama_options.py`
los comprueba contra los metadatos de `spring-ai-autoconfigure-model-ollama-2.0.0.jar`: 9/9
existen. El script documenta además una **ausencia**: `spring.ai.ollama.embedding.options.num-ctx`
**no existe** —el lado de *embeddings* sólo expone `model`, `keep-alive` y `truncate`—, así
que la ventana de 8192 de bge-m3 no se puede estrechar desde Spring AI. Es irrelevante: sus
*prompts* miden 19-32 tokens. Escribirla habría sido una propiedad inventada que no vincula a
nada.

### O.4 Verificación de que llega al runtime

Una propiedad fijada y una propiedad aplicada no son lo mismo, y este proyecto ya pagó por la
diferencia: una revisión anterior de `docker-compose.yml` fijaba `OLLAMA_KEEP_ALIVE`, que no
hace absolutamente nada para un cliente en contenedor. `scripts/fase36_ollama_effective_options_probe.py`
no inspecciona configuración: lanza una pregunta real por el borde real y **lee lo que Ollama
asignó de verdad**.

```
ollama ps  ->  llama3.2:3b   2.6 GB   100% CPU   4096
log Ollama ->  new prompt, n_ctx_slot = 4096, n_keep = 4, task.n_tokens = 1086
HTTP 200 en 56,7 s · answerMode=DOCUMENT_GROUNDED · 8 citas
```

**10 GB → 2,6 GB. 7,4 GB liberados**, con el contexto confirmado en 4096 por dos fuentes
independientes y un *prompt* real de 1086 tokens.

### O.5 `num_thread`: la medición contra la regla de oro

Esta configuración llevó `num_thread: 6` durante un *commit*, por el razonamiento habitual:
llama.cpp está limitado por ancho de banda de memoria, los hermanos *hyperthread* comparten
unidad de ejecución, luego hilos = núcleos **físicos** (6 en este i5-10500). La primera
batería midió 7,70 tok/s con 12 hilos frente a 5,85 con 6, así que hubo que medirlo en serio.

**La primera batería no servía para decidirlo, y decir por qué importa más que los números:**

1. Obliga a descargar el modelo antes de cada configuración —obligatorio, porque `num_ctx` y
   `num_thread` sólo se aplican al cargar—, así que la **primera** petición de cada
   configuración paga la carga en frío. Se informó el TTFT de esa petición, y por eso
   `baseline` salió con un TTFT (145 s) **mayor que su propio total** (133 s). Esa columna
   medía la carga del modelo, no el procesado del *prompt*.
2. Cada configuración generó un número distinto de tokens (227-381). Comparar tiempos totales
   sobre cantidades de trabajo distintas no es una comparación.
3. Una muestra por configuración, en un host con doce contenedores, está dentro del ruido.

`scripts/fase36_ollama_thread_ab.py` corrige las tres: temperatura 0 con semilla fija (para
que **la respuesta sea idéntica** y el tiempo sea comparable), una petición de calentamiento
descartada y tres medidas por configuración.

| hilos | generación | procesado del *prompt* | respuestas idénticas |
|---|---|---|---|
| 6 | 7,30 tok/s | 23,2 s | sí |
| 8 | 6,94 tok/s | 20,7 s | sí |
| **12** | **8,49 tok/s** | **16,1 s** | sí |

Generación +16 %, procesado del *prompt* −31 %. **La regla de oro perdió, y se aplica la
medición.** La columna de generación por sí sola no habría bastado: 8 hilos queda *por
debajo* de 6, y con tres muestras esa inversión está en el ruido. Lo que lo decide es el
procesado del *prompt*, que **baja monótonamente** con el número de hilos y se mide en la
petición de calentamiento de cada configuración porque es **la única no cacheada**.

**Hallazgo colateral que explica la anomalía:** en cada repetición la caché de *prompt* de
llama.cpp devuelve el *prompt* idéntico en **0,1 s** en lugar de ~20 s. Es un beneficio real,
pero implica que **una reejecución del banco de pruebas con las mismas preguntas es más
rápida que la primera vez**, y que las comparaciones de TTFT entre repeticiones no miden nada.

Riesgo documentado: saturar los 12 procesadores lógicos es aceptable **porque la generación es
de una petición a la vez** y PostgreSQL, Kafka y Keycloak están ociosos mientras se responde.
La FASE 35 midió 146,6 s en el peor caso a concurrencia 5, y esa cifra no mejora dando todos
los núcleos a una petición. **Bajar a 6 si alguna vez se permite más de una generación
simultánea.**

### O.6 Batería comparativa completa

`benchmarks/results/2026-12-08T115706Z-ollama-inference-battery.json`. Contextos 2048/4096/8192
no muestran diferencia de rendimiento atribuible fuera del ruido, lo cual es lo esperado: el
tamaño del contexto fija la **memoria** reservada, mientras el coste de atención escala con los
tokens realmente usados. `num_batch` 128/256 se midió y **no se adopta**: el valor por defecto
(`n_batch = 2048`) procesa un *prompt* de ~1300 tokens en una sola pasada, y reducirlo sólo lo
parte en cuatro u ocho sin ahorro de memoria relevante (2,5 frente a 2,6 GB).

| configuración | contexto | residente |
|---|---|---|
| `baseline` (sin opciones) | 65536 | **10 GB** |
| `ctx8192` | 8192 | 3,1 GB |
| **`ctx4096` (elegida)** | **4096** | **2,6 GB** |
| `ctx2048` | 2048 | 2,3 GB |

### O.7 Defecto abierto que esta verificación dejó a la vista

La pregunta de la sonda O.4 fue *«Con una franquicia de 600 € y un daño peritado de 5.000 €,
¿cuál es la indemnización?»*. Respuesta obtenida, con 8 citas y `DOCUMENT_GROUNDED`:

> «Primero, se aplica el límite de 5.000 € del apartado 5.2 de CG-AUTO-V2, lo que deja un
> saldo de 5.000 − 300 = **4.700 €** (aplicando la franquicia de **300 €**)»

La respuesta correcta es 4.400 €. El modelo usó una franquicia de 300 € que **está en el
corpus pero no en la pregunta**. Y el verificador numérico del bloque 8 **la dio por buena**,
porque 4.700 = 5.000 − 300 y ambos operandos aparecen en la evidencia: es formalmente
derivable.

Esto **no es un fallo del verificador**, es exactamente su límite declarado en 8.8: detecta
cifras que la evidencia y la pregunta no pueden producir, y no juzga si los operandos elegidos
eran los pertinentes. Pero conviene decirlo sin rodeos: **el defecto de sustitución de importes
del 15,7 % no está cerrado**, sólo acotado a los casos en que la cifra inventada no es
derivable. Cerrar la selección de operandos exige ligar cada cifra a su papel (franquicia *de
la pregunta* frente a franquicia *del documento*), que es trabajo de generación estructurada
—bloque 7, no implementado—.

### O.8 Pruebas funcionales en Chrome real

`e2e/playwright.fase36.config.ts` ejecuta la suite de sistema en el **Chrome instalado del
host** (`channel: 'chrome'`), no en el Chromium empaquetado, contra el borde real
(`http://localhost:8000`).

**Resultado: 48/48.** Pero la primera ejecución dio **47/48**, y el fallo era informativo.

`03-assistant.spec.ts` afirmaba que *«Is water damage from a burst pipe covered?»* devuelve
respuesta fundamentada con citas, y no aparecían citas. No era una regresión. Una consulta al
corpus lo zanjó:

```
TEST_FIXTURE | home-policy.pdf        | 1
TEST_FIXTURE | home-premium-fase6.pdf | 1
chunks no-fixture sobre el asunto: 0
```

Los **únicos** dos fragmentos de toda la base de datos que mencionan *burst pipe* o *water
damage* pertenecen a dos de los once ficheros aislados como `TEST_FIXTURE` en el bloque 3. La
prueba afirmaba que el producto fundamenta una respuesta sobre documentos que ahora tiene
prohibido recuperar: **la abstención era correcta y la prueba arrastraba una dependencia de un
documento de prueba.**

Se sustituye la pregunta, no la aserción —«una respuesta fundamentada lleva citas» sigue
siendo exactamente lo que se comprueba—, y la sustituta se eligió **preguntando al pipeline
real** (`scripts/fase36_grounding_candidates.py`, 5/5 candidatas `DOCUMENT_GROUNDED` con 8
citas) en lugar de a ojo, que es como llegó aquí la dependencia original. El tiempo de espera
interno sube de 60 s a 180 s por un motivo independiente y medido: la candidata más lenta de
las cinco tardó **85,3 s**, así que 60 s estaba por debajo de la latencia del propio producto.

### O.9 Regresión y despliegue

- **693 pruebas, 0 fallos, 0 errores, 0 omitidas** (98 clases), que es también la regresión
  pendiente de la corrección del verificador numérico (`isMaterial()` restringido a EUR y
  PERCENT, ver 8.6).

  La primera pasada fueron 694 en 99 clases. La diferencia es exactamente un fichero:
  `TmpDebugTest.java`, un borrador que escribí en esta fase para investigar la extracción de
  cifras de FT-213. Era un cuaderno de notas, no una prueba —sólo `System.out.println`, **sin
  una sola aserción**, de modo que no podía fallar nunca pero sí contaba como prueba superada.
  Eliminado (bloque 22): inflar el recuento con una prueba que no comprueba nada es la clase
  de cifra que este proyecto lleva varias fases corrigiendo.
- Imagen reconstruida y redesplegada dos veces (la segunda por `num_thread: 12`), `healthy`,
  con las seis variables presentes en el contenedor.

### O.11 La regresión de 0,9725 a 0,949: una hipótesis descartada y otra confirmada

La ejecución anterior de la FASE 36 bajó la clasificación de 0,9725 a **0,949**, con
`GROUNDED` de 146 a 140, MRR de 0,5069 a 0,4759 y Recall@8 de 0,8235 a 0,7843. Quedó anotada
como pendiente de explicar. Se han comprobado las dos explicaciones candidatas.

**Hipótesis 1 — «el dataset espera documentos que el bloque 3 aisló»: DESCARTADA.**
`scripts/fase36_dataset_fixture_dependency.py` resuelve los 255 `expected_document` contra el
corpus desplegado: **255/255 resueltos (100 %), 0 casos** apuntan exclusivamente —ni
parcialmente— a un *fixture* aislado. Los 26 documentos funcionales llevan nombres españoles de
auto (`Terceros Basico`, `Tabla Exclusiones`…), que son exactamente los *slugs* del dataset,
mientras los 11 aislados llevan nombres ingleses (`Home Insurance Policy`, `Travel Insurance
Policy`…) que el dataset no menciona.

> **Nota de método, porque la primera versión de este script se equivocó y la conclusión habría
> sido la misma por el motivo equivocado.** Comparaba el *slug* contra el **nombre de fichero**
> del *fixture* y no resolvía 183 de 255 casos; habría «descartado» la hipótesis apoyándose en
> su propio fallo de emparejamiento. La regla correcta es la del arnés: `run_quality.py` compara
> contra `document_slug()` del **nombre visible** del documento en la tabla `documents` —no un
> fichero, y no los metadatos del vector, donde `documentName` no existe—. El script informa
> ahora de su propia cobertura y declara `INCONCLUSIVE` por debajo del 95 %, para que un
> veredicto no pueda volver a descansar sobre un emparejador que no empareja.

**Hipótesis 2 — «las abstenciones deprimen mecánicamente Recall@8 y MRR»: CONFIRMADA**, y no
por medición sino leyendo el arnés, que es evidencia más fuerte:

- `run_quality.py` calcula `correct` de un caso `GROUNDED` como
  `mode == "DOCUMENT_GROUNDED" and len(sources) > 0`, **sin usar `expected_document`**. La
  caída de `GROUNDED` (146 → 140) es por tanto real: son seis casos que antes se respondían y
  ahora se abstienen.
- Pero `expected_document_rank` se calcula recorriendo `sources`, y una abstención devuelve
  `sources` **vacío**, luego `rank = None`, y `run_quality.py:195-202` cuenta ese `None` como
  fallo de recuperación en Recall@K y en MRR.

**Consecuencia para la lectura de los números: la caída de MRR y de Recall@8 NO mide que la
recuperación haya empeorado.** Mide que seis casos más se abstienen, y cada abstención entra
en la métrica de recuperación como si el documento no se hubiera recuperado — cuando en varios
de ellos sí se recuperó y fue el verificador quien rechazó la respuesta. Es un artefacto del
instrumento, no un deterioro del *retrieval*; las dos métricas están acopladas a la abstención
y no son independientes de ella.

Esto **no absuelve** a los verificadores: seis abstenciones nuevas son seis respuestas que el
usuario ya no obtiene, y O.7 documenta que al menos un caso de sustitución de importes sigue
pasando el filtro. Pero sí delimita qué se puede concluir de cada cifra.

### O.12 Benchmark autoritativo final — 255 casos, configuración ganadora

Ejecutado de principio a fin con la configuración de O.3 por el borde real
(`WAF → gateway → backend → Ollama`), 255/255 casos, sin interrumpir ni solapar con otra
ejecución generativa. Resultado: `benchmarks/results/2026-12-08T151105Z-quality.json`.

| ejecución | exactitud | GROUNDED | n | MRR | Recall@8 | falsos *grounding* | peticiones fallidas |
|---|---|---|---|---|---|---|---|
| FASE 35 (referencia) | 0,9725 | 0,9542 | 146/153 | 0,5069 | 0,8235 | **0,0000** | 0 |
| FASE 36 pre-optimización | 0,9490 | 0,9150 | 140/153 | 0,4759 | 0,7843 | **0,0000** | 1 |
| **FASE 36 post-optimización** | **0,9569** | **0,9281** | **142/153** | **0,4944** | **0,7974** | **0,0000** | **0** |

**Recupera parte de la regresión, no toda.** Frente a la ejecución anterior de la FASE 36:
exactitud +0,0079, GROUNDED +0,0131 (dos casos), MRR +0,0185, Recall@8 +0,0131, y la petición
fallida (FT-190) desaparece. Frente a la FASE 35 sigue **0,0156 por debajo**, es decir cuatro
casos `GROUNDED`.

**Atribución, con su límite declarado.** En esta ejecución cambiaron **dos** cosas a la vez: la
configuración de inferencia y la corrección del verificador numérico (`isMaterial()` restringido
a EUR y PERCENT, 8.6). **Una sola ejecución no las separa**, y la mejora de MRR y Recall@8 es
justamente la que predice el acoplamiento documentado en O.11 —menos abstenciones ⇒ menos
`rank = None`—, por lo que lo más plausible es que la recuperación de esos dos casos venga de
la corrección del verificador y no de `num_ctx` ni de la temperatura. Lo que la optimización de
inferencia aporta con certeza es **7,4 GB de memoria y la desaparición de la petición fallida**;
atribuirle la mejora de calidad sería afirmar algo que esta medición no demuestra.

**Las 11 abstenciones restantes, nombradas** (`scripts/fase36_benchmark_compare.py`):

| caso | categoría | origen |
|---|---|---|
| FT-036, FT-039 | franquicias | los 7 falsos `NO_ANSWER` conocidos desde la FASE 35 |
| FT-050 | siniestros | ídem (conserva su `test.fail()`) |
| FT-073, FT-077 | eléctricos, híbridos | ídem |
| FT-199, FT-200 | temporal | ídem |
| FT-219, FT-223, FT-226, FT-227 | razonamiento | **nuevas**: abstenciones del verificador numérico |

**El dato más importante de la tabla no es la exactitud, es la columna de falsos *grounding*:
0,0000.** Las once fallidas son **todas** abstenciones (`NO_ANSWER` donde se esperaba
`GROUNDED`), y las cuatro nuevas están en la categoría `razonamiento`, que es exactamente donde
el verificador numérico debe actuar. `BLOCKED` 14/14, `NO_ANSWER` 58/58 y `DEPENDS` 30/30
quedan perfectos, y `general_ai_answers = 0`.

Dicho sin adornos: el sistema cambió 4 respuestas que daba por 4 abstenciones, y a cambio no
fabrica ni una sola respuesta fundamentada falsa. Para un asistente de seguros ése es el
sentido correcto del intercambio, pero **es un intercambio, no una mejora gratuita**: la tasa
de falso `NO_ANSWER` es del **7,19 %**, y O.7 documenta que al menos un caso de sustitución de
importes sigue colándose. El 15,7 % de la FASE 35 está acotado, no cerrado.

Latencia extremo a extremo p50/p95/p99: **36,2 s / 61,9 s / 74,2 s**, dentro del presupuesto
escalonado de 220/200/180 s y sin una sola petición perdida en 255.

### O.10 Artefactos

| fichero | qué hace |
|---|---|
| `scripts/fase36_verify_ollama_options.py` | prueba que las 9 propiedades existen en el jar de Spring AI |
| `scripts/fase36_ollama_effective_options_probe.py` | prueba que llegan al runtime, leyendo `ollama ps` y el log |
| `scripts/fase36_ollama_inference_battery.py` | batería de 9 configuraciones con *prompt* real del corpus |
| `scripts/fase36_ollama_thread_ab.py` | A/B riguroso de `num_thread` (calentamiento descartado, semilla fija) |
| `scripts/fase36_gemma4_diagnostic.py` | reevaluación de gemma4 con margen de 900 s |
| `scripts/fase36_grounding_candidates.py` | busca preguntas que el corpus funcional sí fundamenta |
| `scripts/fase36_dataset_fixture_dependency.py` | descarta que el dataset dependa de *fixtures* aislados (informa de su cobertura) |
| `scripts/fase36_benchmark_progress.py` | progreso y ritmo del banco de 255 casos en ejecución |
| `scripts/fase36_benchmark_compare.py` | compara las tres ejecuciones autoritativas y nombra las fallidas |
| `e2e/playwright.fase36.config.ts` | suite de sistema en Chrome real |

---

## Bloque O2 — Vinculación semántica de operandos numéricos · `VERIFIED`

**Objetivo.** Cerrar el defecto que el bloque O dejó abierto: el verificador aceptaba
`5.000 − 300 = 4.700 €` para una pregunta que había dado una franquicia de **600 €**
(correcto: 4.400 €), porque 300 € está en la evidencia y la resta era derivable.

### O2.1 La referencia correcta, y la regresión real

El bloque O comparó 0,9569 contra 0,9490, que **no es la referencia autoritativa**. La
inmediatamente anterior es la FASE 35: **0,9725** (248/255). Corregido:

| ejecución | exactitud | GROUNDED | MRR | Recall@8 | falsos *grounding* |
|---|---|---|---|---|---|
| **FASE 35 (referencia)** | **0,9725** | 146/153 | 0,5069 | 0,8235 | 0,0000 |
| FASE 36 pre-optimización | 0,9490 | 140/153 | 0,4759 | 0,7843 | 0,0000 |
| FASE 36 post-optimización | 0,9569 | 142/153 | 0,4944 | 0,7974 | 0,0000 |

`scripts/fase36_regression_matrix.py` compara los 255 casos uno a uno y comprueba primero la
comparabilidad: entorno, topología y dataset son **idénticos**; sólo difieren `captured_at` y
`git_commit`, que es el código bajo prueba. Resultado:

- **4 regresiones, 0 correcciones. Neto −4.** Los «cuatro casos netos» son por tanto
  exactamente cuatro casos individuales, sin compensaciones ocultas — el encargo advertía de
  no suponerlo y la matriz lo demuestra.
- Las cuatro son `DOCUMENT_GROUNDED → NO_ANSWER`, y en las cuatro **el documento esperado SÍ
  se recuperó** (rangos 4, 1, 6, 2). **No hay regresión de recuperación**: es abstención de
  los verificadores.

### O2.2 Causa raíz de cada regresión, desde la auditoría

Los motivos no se dedujeron: están persistidos en `ai_audit_records`. En la ventana del
*benchmark* hubo **4 `UNVERIFIED_FIGURES` y 0 `CONTRADICTED_EXCLUSION`**, que coinciden
exactamente con las cuatro regresiones:

| caso | cifra rechazada | veredicto |
|---|---|---|
| FT-036 | `1.000€` | **falso rechazo** — un ejemplo ilustrativo en una definición |
| FT-039 | `0 €` | **falso rechazo** — «no hay indemnización» es la respuesta correcta |
| FT-223 | `73%` | rechazo correcto (1.500/1.800 = 83 %, no 73 %) |
| FT-227 | `10.350 €, 9.050 €` | rechazo correcto — ambas inventadas |

Dos de cuatro eran defectos del verificador; dos, el verificador funcionando.

### O2.3 El contrato tipado

`NumericOperand(figure, role, provenance, sourceReference)`, con `Role` {DEDUCTIBLE,
ASSESSED_DAMAGE, MARKET_VALUE, REPAIR_COST, COVERAGE_LIMIT, THRESHOLD_PERCENT, INDEMNITY,
UNKNOWN} y `Provenance` {USER_SUPPLIED, CONTRACT_RETRIEVED, BUSINESS_RULE_CONSTANT,
CALCULATED, UNKNOWN}. `OperandRoleReader` lee el rol por la pista léxica **más cercana** al
número; `OperandGroundingPolicy` decide la precedencia.

**No hay prioridad universal.** La precedencia la fija *quién aportó el rol*: un supuesto
hipotético (la pregunta aporta operandos) se resuelve con los valores del usuario; una consulta
contractual (no los aporta) con los del documento. `Intent` se deduce de los propios operandos,
no de la redacción.

### O2.4 Cuatro iteraciones, medidas en el sistema desplegado

Esto es lo que costó, y cada paso se midió con `scripts/fase36_numeric_accuracy_probe.py`
(5 sondas × 3 repeticiones = 15 ejecuciones reales por el borde; a temperatura 0,1 una sola
muestra por caso mide suerte, no comportamiento):

| iteración | correctas | **sustituciones** | abstenciones |
|---|---|---|---|
| 1 — *shadowing* del operando contradicho | 26,7 % | **13,3 %** | 33,3 % |
| 2 — + indemnización ligada al cálculo | 40,0 % | **6,7 %** | 26,7 % |
| 3 — + enumeración aritmética de resultados sustituidos | 40,0 % | **0 %** | **53,3 %** |
| **4 — + ventana estricta en la evidencia** | **46,7 %** | **0 %** | 33,3 % |

Por qué cada iteración fue necesaria:

1. **No bastó el *shadowing*.** Retirar la franquicia contradicha hace indeducible
   `5.000 − 300`, y el sistema **siguió respondiendo 4.700 € en 2 de 3 ejecuciones**: esa cifra
   aparece **literalmente** en un ejemplo resuelto de la Guía de Indemnizaciones, y «la cifra
   está en la evidencia» la avalaba.
2. **Ligar la indemnización** al valor calculado lo detectó cuando la respuesta la formulaba
   como indemnización. Una de cada tres se escapó: el modelo escribió el importe sin una pista
   que el lector de roles reconozca.
3. **Enumerar aritméticamente** los resultados que dan los operandos contradichos llevó la
   sustitución a **0 %** — pero con una ventana de 48 caracteres en la evidencia la precisión de
   roles se derrumba (una pregunta real generó **14 conflictos**, incluido
   `DEDUCTIBLE: 300 € vs 6.820 €`) y el sistema pasó a **abstenerse en TODAS** las preguntas
   numéricas. Es exactamente lo que el encargo prohíbe.
4. **Ventana estricta (32 car.) para texto recuperado**, generosa (48) para la pregunta. Una
   pregunta son dos cláusulas del propio usuario; un *chunk* son cientos de palabras donde
   `franquicia` aparece una vez y le siguen doce importes ajenos. Mejor en **ambos** ejes.

> **Nota de método.** La primera versión del lector de roles no funcionaba en absoluto:
> normalizaba acentos con el idioma habitual (descomponer NFD y borrar las marcas), que
> **acorta** la cadena, de modo que todos los desplazamientos de `NumericFigure.locateAll`
> quedaban desalineados y **ningún rol se leía nunca**. Lo detectó la batería en su primera
> ejecución. También hubo que quitar `por siniestro` de las pistas de límite: al ir postpuesto
> quedaba a dos caracteres del número en «...franquicia es de 300 € por siniestro» y vencía a
> la `franquicia` que estaba siete caracteres detrás, de modo que la franquicia se leía como
> límite y el conflicto no podía detectarse.

### O2.5 Batería de aceptación

`OperandGroundingAcceptanceTest`, **31 casos parametrizados, 31/31**. Cubre lo que el encargo
enumera: sustitución de franquicias, importes del usuario, importes contractuales, conflictos,
varias franquicias en un documento, límites y sublímites, porcentajes, el cero, franquicia
superior al daño, redondeo monetario, formatos españoles, **divisas distintas** (se añadió
`Unit.FOREIGN_CURRENCY`: antes `5.000 USD` no casaba con ninguna unidad, se convertía en
`COUNT` y resultaba **invisible**), unidades incompatibles, evidencia irrelevante, citas
correctas con resultado incorrecto y resultado correcto por operandos incorrectos.

**La mitad de los casos deben ACEPTARSE.** No es simetría decorativa: el encargo dice que
llegar a cero errores rechazando todo no es éxito, y una regresión en cualquiera de las dos
columnas hace fallar la suite.

Dos **límites residuales** quedan fijados por tests propios en lugar de ocultos:
`theKnownResidualLimitIsRecorded` (sin pista léxica no hay rol, y sin rol no hay conflicto) y
`theEllipticalListingLimitIsRecorded` («; la de lunas, 150 €» deja la cifra sin rol con la
ventana estricta). Cerrarlos exige generación estructurada — bloque 7, no implementado.

### O2.6 Presupuesto de contexto

`PromptContextBudget` + guarda en `OllamaLlmAdapter` (7/7 tests). llama.cpp **no rechaza** un
*prompt* largo: **descarta tokens**, y los descarta de un *prompt* cuyo inicio lleva las
instrucciones de seguridad y cuyo centro lleva la evidencia. La respuesta vuelve fluida y con
citas, indistinguible de una buena. Se estima de forma **pesimista** (3,0 car./token frente a
los 3,53 medidos) y se emiten `rag.llm.context_budget.exceeded.count` y `.near.count`. No se
rechaza la petición: truncar da respuesta degradada, rechazar no da ninguna. Lo que no puede
es pasar desapercibido.

### O2.7 Parámetros efectivos, leídos del runtime

Del propio log de Ollama, no de la configuración:

```
top_k = 40, top_p = 0.900, temp = 0.100     <- los valores configurados
repeat_last_n = 64, repeat_penalty = 1.100  <- defectos de llama.cpp, no fijados aquí
n_ctx_slot = 4096, n_keep = 4
cache state: 2 prompts, 281.124 MiB (limits: 8192.000 MiB, 4096 tokens)
n_slots = 1                                  <- concurrencia generativa = 1
prompt processing 78,91 tok/s, generation 8,23-8,33 tok/s
```

`keep_alive` 60 m confirmado por `ollama ps`. `num_predict` 512 está presente en el contenedor
y sólo es observable cuando una respuesta lo alcanzaría (`done_reason=length`); las medidas
dieron 227-381 tokens, así que **no se declara verificado por efecto**, sólo por configuración.

### O2.8 Dos defectos de instrumentación descubiertos al medir

Ninguno afecta al producto, los dos invalidan medidas, y por eso se registran.

**1. El tiempo de espera del arnés no acota la respuesta completa.** En la ejecución final,
**FT-032 tardó 27.881 s (7,7 h)** y terminó **correctamente**; el resto de los casos no pasó de
60 s. `benchmark.yaml` declara `request_timeout_seconds: 240`, pero el arnés lo pasa a
`urllib.request.urlopen`, donde es un tiempo de espera **por operación de socket**, no un plazo
para la respuesta entera: una respuesta que gotea no lo agota nunca. Consecuencia práctica: un
único caso atascado puede inmovilizar una ejecución de tres horas, y la ETA calculada sobre la
media queda inservible (58 h frente a las ~3 h reales).

**2. Saturar los 12 procesadores lógicos inanicia al resto del host.** El atasco de FT-032
coincide exactamente con unas compilaciones de gateway y frontend lanzadas en paralelo, y la
suite de Vitest del frontend murió con `Worker exited unexpectedly` tras compilar
correctamente. **Confirmado después por contraste**: con el host libre esa misma suite pasa
**69/69 en 40 s**. Era inanición de recursos, no un defecto — y es el riesgo que
`num_thread: 12` lleva documentado desde el bloque O materializándose: con una sola generación
en vuelo el ajuste es correcto, pero **no deja margen para trabajo concurrente**.

---

## Bloques no implementados en esta sesión

El enunciado pide no entregar una lista de recomendaciones en lugar de implementaciones, y
esta fase ha implementado y verificado seis bloques con evidencia en vivo. Los siguientes
**no** se han implementado, y se declaran como tales en lugar de presentarlos como hechos o
callarlos. Cada uno lleva su estado real, no un estado conveniente.

| Bloque | Estado | Motivo |
|---|---|---|
| 4 — Recuperación multi-chunk | `PENDING` | No iniciado. Es el cambio de mayor alcance del encargo (expansión contextual, agrupación por sección, *parent-child*) y afecta al camino de recuperación completo. Los siete falsos `NO_ANSWER` siguen abiertos. |
| 5 — Evidence validation | `PENDING` | Depende del bloque 4: validar evidencia combinada sin recuperarla combinada no tiene objeto. La validación de evidencia de chunk único ya existe (`SufficientEvidencePolicy`). |
| 7 — Generación estructurada | `PENDING` | No iniciado. Los verificadores de los bloques 8 y 9 operan sobre el texto generado, que es suficiente para lo que miden; un contrato estructurado los haría más precisos pero no era precondición. |
| 10 — Citation validation | `PENDING` | No iniciado. Las citas siguen construyéndose de la recuperación (nunca del modelo, garantía ya verificada en FASE 35) y siguen siendo hasta ocho sin poda por pertinencia. |
| 11 — Prompt engineering | `PARCIAL, no cerrado` | No se modificó ningún *prompt*. Sí se **re-ejecutó** la seguridad documental con el modelo real (8/8, 0 de 5 inyecciones obedecidas) y adv-07 quedó contenido por el bloque 9. |
| 12 — Dataset independiente de 100+ casos | `PENDING` | No creado. Se reutilizó la batería de 18 casos de la FASE 35, que es la que midió el paso de 2 a 0 falsos *grounding*. 18 no son 100, y la generalización medida es por tanto más débil de lo que el encargo pedía. |
| 13 — Objetivos de calidad / gate RAG | `PARCIAL` | Los objetivos se evalúan en el bloque 28 con los datos del 25, pero sin dataset independiente de 100 casos ni medición factual completa post-cambio. |
| 14 — Rendimiento y concurrencia | `PARCIAL` | **Rendimiento: hecho** en el bloque O — se midió el presupuesto de *prompt* (p50 915 / máx 1205 tokens), se eligió `num_ctx` con esos datos (10 GB → 2,6 GB residentes) y se decidió `num_thread` con un A/B (8,49 tok/s, −31 % de procesado de *prompt*). **Concurrencia: no re-medida**, y la cifra de la FASE 35 (146,6 s en el peor caso a concurrencia 5) no mejora con esta configuración: `num_thread: 12` optimiza la petición única. El coste de los verificadores sigue sin medirse por separado. |
| 15 — Observabilidad | `PARCIAL` | Se añadieron cuatro métricas nuevas con etiquetas de cardinalidad acotada (`rag.line.classification.latency`, `rag.line.refused.count{line}`, `rag.numeric_verification.{latency,passed,rejected}`, `rag.polarity_verification.{latency,rejected}`) y la auditoría registra el motivo de cada abstención. No se revisó el conjunto completo de etapas. |
| 16 — Evaluation y Governance | `PENDING` | No actualizados. La pantalla *Evaluation* sigue mostrando lo que la FASE 35 implementó; no distingue los datasets nuevos ni registra el modelo en *Model Registry* para esta fase. |
| 17 — Angular / UX | `PENDING` | Sin cambios. La abstención nueva se representa con el estado `NO_ANSWER` que Angular ya sabía mostrar, que es por qué no se añadió un `AnswerMode`. |
| 18 — Pruebas funcionales en navegador | `VERIFIED` | Ejecutadas en el bloque O contra este artefacto, en **Chrome real** (`channel: 'chrome'`, no el Chromium empaquetado) y por el borde real: **48/48**. La primera pasada dio 47/48 y el fallo destapó que una prueba dependía de un documento de prueba aislado en el bloque 3 (ver O.8). No se ejecutó la suite de auditoría de la FASE 33 (`playwright.audit.config.ts`), cuyos fallos son esperados por diseño. |
| 19 — E2E del pipeline nuevo | `PARCIAL` | Las capacidades nuevas tienen pruebas de integración y verificación en vivo desde el borde, pero no una suite E2E dedicada por flujo (positivo, fuera de alcance, numérico, multi-chunk, adversarial). |
| 20 — Análisis de vulnerabilidades | `BLOCKED_EXTERNAL` | Sin cambio respecto a la FASE 35: sigue requiriendo descargar el *feed* de NVD/OSV. No se ha vuelto a intentar. |
| 21 — Refactorización | `PARCIAL` | No hubo refactor dedicado. Sí se respetó la arquitectura: los tres componentes nuevos son capa de aplicación sin dependencias de framework, cableados desde infraestructura, y `ArchitectureTest` (6/6) lo fija — incluida la vez que **cazó mi propio `@Value`**. |
| 22 — Limpieza del repositorio | `PARCIAL` | Se eliminaron los temporales creados en la sesión (`adv.log`, `dbg.log`, `ev.log`, informes huérfanos de surefire) y no se dejó residuo nuevo. No se hizo una pasada completa del árbol. |
| 23 — Documentación final | `PARCIAL` | Este checkpoint está completo para lo implementado y el informe final queda actualizado (bloque 29). No se crearon ADR para la verificación determinista ni para el aislamiento de corpus. |

### Por qué esta fase no cubrió los 29 bloques

El encargo pedía 29 bloques, varios de ellos de alcance muy amplio (recuperación
multi-chunk, dataset independiente de 100 casos etiquetados con evidencia, auditoría
funcional completa en navegador). Se priorizó por **impacto medido sobre la calidad real de
las respuestas**, que es lo que el encargo declara como finalidad, y por **riesgo de
regresión**:

1. **Aislamiento de corpus** y **clasificación de ramo** — cerraban los 2 falsos *grounding*
   medidos. Hechos y verificados.
2. **Verificación numérica** — cerraba el 15,7 % de sustitución de importes, el defecto que
   explícitamente descalificaba la versión anterior. Hecho y verificado.
3. **Polaridad de exclusiones** — cerraba adv-07, el error más dañino medido. Hecho y
   verificado.
4. **Comparativa de modelos** — resuelta con una medición que **invalidó** la recomendación
   de la FASE 35 y reorientó la estrategia.

Lo que queda abierto está abierto, con su estado y su motivo. Un bloque marcado `VERIFIED`
en este documento tiene detrás una ejecución reproducible; ninguno lo está por haber
compilado.
