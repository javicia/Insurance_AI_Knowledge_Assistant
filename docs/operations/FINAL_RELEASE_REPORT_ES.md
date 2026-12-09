# Informe final de versión — Insurance Knowledge Assistant

**Versión entregada:** `0.0.1-SNAPSHOT`, imagen sellada `bb304f0-fase35`
**Rama:** `feature/functionalities`
**Fecha:** 2026-12-07
**Fase de cierre:** FASE 35

> Este documento es **la única fuente autoritativa del estado actual** del sistema. Los
> documentos con nombre de fase (`FASE_29_…`, `FASE_34_…`) y los de `docs/audits/` son
> registros históricos congelados en su fecha y **no se reescriben**: un informe
> editado para cuadrar con el presente deja de ser evidencia de lo que era cierto
> cuando se escribió. Donde un documento de fase y este informe discrepen sobre un
> valor actual, **vale este**.
>
> La evidencia por bloques está en `FASE_35_CHECKPOINT_ES.md`.

---

## 1. Qué es y qué no es

Un asistente RAG que responde preguntas de empleados sobre documentación de seguros de
automóvil **estrictamente fundamentado en el contenido recuperado, con citas
verificables, y sin tomar nunca una decisión** de siniestros, precios, elegibilidad o
suscripción. El sistema informa; decide una persona.

**No es** una certificación de producción. No ha pasado revisión legal, de cumplimiento,
de seguridad ofensiva ni *pentesting*. Las limitaciones medidas están en la sección 7 y
no son anotaciones al pie: son parte de la entrega.

---

## 2. Configuración entregada y verificada

| | |
|---|---|
| `gitCommit` | `bb304f0-fase35` |
| Proveedor de chat | **Ollama `llama3.2:3b`** (local, en el host) |
| Proveedor de *embeddings* | **Ollama `bge-m3:latest`**, 1024 dimensiones |
| Espacio vectorial | `vector_store_bge_m3`, métrica **COSINE** |
| Umbral semántico | **0,65** |
| Umbral léxico | `min-rank` 0,05 · `min-term-coverage` **0,60** |
| Fusión | RRF `k=60`, *pool* 20, `final-top-k` 8 |
| `local-only` | **activo** — rechaza arrancar con proveedor comercial *o* con el *stub* |
| Corpus | **37 documentos / 1.661 chunks / 1.661 vectores** |
| Documentos excluidos | 7 (`excluded_document_versions`) |

**Coste en APIs comerciales: 0 €.** No se ha leído, impreso ni utilizado
`OPENAI_API_KEY` en ningún momento de la fase.

### Configuración de inferencia — antes y después

Hasta la FASE 36 el backend no enviaba **ninguna** opción de inferencia, y «ninguna» no
significaba moderada: el servidor Ollama autodimensionaba el contexto
(`OLLAMA_CONTEXT_LENGTH` por defecto es *«4k/32k/256k based on VRAM»*, con `LLAMA_ARG_FIT=on`)
y aplicaba su temperatura de muestreo. Resultado medido con `ollama ps`: un modelo de 2,0 GB
ocupando **10 GB**, de los cuales 7168 MiB eran caché KV.

| opción | antes | después | base de la decisión |
|---|---|---|---|
| `num_ctx` | 65536 (autoajustado) | **4096** | *prompt* real medido en 206 peticiones: p50 915, p95 1103, máx 1205 tokens; máx con respuesta 1514. 0 truncamientos en 451 peticiones |
| `temperature` | 0,8 (defecto) | **0,1** | 0,8 es un defecto de escritura creativa; aquí se exige fidelidad a la cláusula |
| `num_predict` | sin límite | **512** | a ~8,5 tok/s, cada 100 tokens son ~12 s de latencia |
| `top_k` / `top_p` | 40 / 0,9 | **40 / 0,9** | sin cambio; explícitos para que el muestreo sea reproducible |
| `num_thread` | autodetectado | **12** | A/B medido: 8,49 tok/s frente a 7,30 con 6 hilos, y procesado de *prompt* 16,1 s frente a 23,2 s |
| `num_batch` | 2048 (defecto) | **2048** (sin cambio) | 128/256 medidos y descartados: parten en 4-8 pasadas un *prompt* que cabe en una |

**Efecto verificado en el runtime desplegado: 10 GB → 2,6 GB (7,4 GB liberados)**, con el
contexto confirmado en 4096 por `ollama ps` y por el log de Ollama
(`n_ctx_slot = 4096`, *prompt* real de 1086 tokens).

Las opciones viajan como campos `options` **de cada petición**, nunca como variables
`OLLAMA_*` del servidor: ese servidor lo comparten otros proyectos de la máquina y una
variable global les cambiaría el contexto sin avisar.

**Procedimiento de cambio de modelo y de reversión.** Todos los valores son variables de
entorno con el valor actual como defecto, así que revertir es un cambio de configuración, no
de código ni de datos:

```bash
# Revertir la optimización completa (vuelve al comportamiento autoajustado de Ollama):
#   borrar las seis variables SPRING_AI_OLLAMA_CHAT_OPTIONS_* de docker-compose.yml
# Revertir una sola decisión, p. ej. los hilos si se permite concurrencia generativa:
INSURANCE_AI_OLLAMA_NUM_THREAD=6 docker compose up -d backend
# Cambiar de modelo de chat (debe estar ya descargado en el host):
INSURANCE_AI_CHAT_MODEL=<modelo> docker compose up -d backend
# Comprobar que el cambio llegó de verdad al runtime, no sólo a la configuración:
python scripts/fase36_ollama_effective_options_probe.py --expect-ctx 4096
```

**Límite de hardware que condiciona la elección de modelo.** Host sin GPU
(`ollama ps` informa «100% CPU»), i5-10500 de 6 núcleos/12 hilos, 31,8 GB de RAM con ~3-5 GB
libres por las aplicaciones del propietario. `gemma4:latest` (8,0B) **sí carga y sí responde**
—contra lo que concluyó el bloque 6 de la FASE 36, ver su corrección— pero tarda **300,4 s**
en carga en frío, por encima del tiempo de lectura de 180 s del backend hacia Ollama: la
primera pregunta tras un periodo de inactividad fallaría siempre. Además genera un 26 % más
despacio. Por eso se mantiene `llama3.2:3b`.

### Arquitectura desplegada

```
Navegador → WAF (ModSecurity/OWASP CRS, único borde público)
              ├── /      → frontend (nginx, Angular 22)
              └── /api/** → gateway (Spring Cloud Gateway, JWT, rate limiting)
                              → backend (Spring Boot 4.1.0) → PostgreSQL 16 + pgvector
                                                            → Kafka (KRaft)
                                                            → Ollama (host)
                              ↘ Keycloak (OAuth2/OIDC)
backend/gateway ─(OTLP)→ otel-collector → Jaeger
```

Diez servicios en Compose, todos `healthy`. Ollama corre **nativo en el host**, no
contenedorizado, deliberadamente.

---

## 3. Lo que esta fase ha corregido

Seis defectos reales, todos encontrados midiendo y todos cerrados con prueba:

| # | defecto | corrección |
|---|---|---|
| 1 | **El corte por rank léxico descartaba la única evidencia válida.** `PostgresLexicalSearchAdapter` seleccionaba candidatos por `ts_rank_cd` y los juzgaba por `termCoverage`: dos criterios distintos. FT-207 rechazaba por falta de evidencia que **sí estaba en el corpus** (cobertura 0,60 descartada; la ventana sólo contenía 0,40) | la ventana es ahora *top-k* por rank **más** el mejor candidato por cobertura, como máximo una fila extra. No reordena (los rangos de RRF no cambian) y no afloja ningún listón. **Riesgo medido antes de aplicarla: 0 de 58 casos que deben rechazar quedaban expuestos** |
| 2 | **Los tres *timeouts* del borde valían 180 s.** Tres tiempos iguales no se ordenan: compiten, y pierde el que arrancó el reloj primero (el WAF). El usuario recibía un 504 pelado de nginx, sin contrato de error ni `traceId`, mientras el backend seguía generando | presupuesto escalonado hacia dentro: **WAF 220 s > gateway 200 s > backend→Ollama 180 s** |
| 3 | **La salud no miraba el modelo.** `/actuator/health` respondía `UP` con Ollama parado, así que la insignia del navegador habría dicho «AI System Operational» mientras cada pregunta fallaba | `OllamaModelHealthIndicator` nuevo, en el agregado y en `readiness`; `liveness` intacto y la sonda del contenedor movida ahí |
| 4 | **El README documentaba un arranque imposible.** `.env.example` fijaba `INSURANCE_AI_PROVIDER=fake`, que `local-only` rechaza: un clon nuevo siguiendo el README obtenía un backend que no arrancaba | `.env.example` y README corregidos, con los prerrequisitos reales (Ollama + dos modelos) |
| 5 | **La capa de aplicación dependía del framework.** `AskInsuranceKnowledgeUseCase` leía `SecurityContextHolder`: el único import de framework de toda la capa, y vivo durante varias fases porque **ninguna regla lo prohibía** | resolución del principal movida a `SecurityEventPort`/infraestructura, y **regla nueva de ArchUnit** que cierra el hueco (demostrada haciéndola fallar) |
| 6 | **182,9 MB de residuo a un `commit` de entrar en el historial**, incluido `target-audit/running-app.jar` (168 MB) | desindexado por ruta explícita, respaldado fuera del repositorio, y `.gitignore` endurecido para que no pueda repetirse |

Además, **F33-009 queda cerrado del todo** (era el único parcial de los 18 defectos de
la FASE 33): la pantalla *Evaluation* muestra ahora la medición del dataset completo con
su procedencia y sus advertencias, por un endpoint **de sólo lectura** — un endpoint de
escritura permitiría publicar métricas de calidad inventadas en la propia pantalla del
producto.

Y tres defectos **del instrumental de medida**, que importan porque un arnés que miente
es peor que no medir:

- el arnés **abandonaba antes que el producto** (`request_timeout_seconds` 120 s frente a
  un presupuesto de 220 s) y apuntaba como fallos del sistema respuestas que el sistema
  estaba dando;
- los resultados se escribían **sólo al final**, de modo que una caída de
  infraestructura destruyó 138 medidas en la FASE 34. Ahora hay diario incremental con
  `fsync` por caso;
- las advertencias de cada fichero de resultados estaban **codificadas a mano** diciendo
  que la rama semántica usaba el adaptador *fake*, lo que convertía en falso todo
  fichero producido desde la migración a bge-m3. Ahora se derivan del proveedor real.

---

## 4. Verificación ejecutada

### 4.1 Pruebas

| suite | resultado |
|---|---|
| Backend (`./mvnw -o verify`) | **610 / 610** |
| Añadidas después (lector de resultados, regla de arquitectura) | **13 / 13** |
| Frontend (`npm test`) | **69 / 69** (19 ficheros) |
| Frontend `build` y `tsc --noEmit` | correctos |
| Gateway | **19 / 19** |
| Playwright — auditoría F33 | **16 / 16** (FT-050 como fallo esperado) |
| Playwright — suite funcional completa | **48 / 48** (autenticación, autorización, asistente, navegación, seguridad del borde, ingesta) |
| Separación de módulos | **PASS** |

### 4.2 Comportamiento real, medido desde el borde

| comprobación | resultado |
|---|---|
| Script de verificación de borde (F33-001/002/003/006/016/017 + autorización) | **todas pasan** |
| Casos que deben rechazar | **58 / 58**, exactitud 1,0 — **cero falsos *grounding*** |
| Citas de documentos sintéticos (`bench`) | **0** |
| Concurrencia 1/3/5 | **11 / 11** respondidas, 0 incoherentes, 0 errores 5xx, 11/11 `traceId` distintos |
| Indisponibilidad y recuperación del modelo | `readiness` DOWN / `liveness` UP / contenedor `healthy` / 503 del contrato / recuperación **automática** |
| Camino de escritura (aislado) | 2 documentos → 102 chunks → **102 vectores reales** en ~60 s |
| Rollback y roll-forward | **ejecutados en ambos sentidos** con imagen fijada por ID; Flyway estable en V12 |
| Seguridad documental con `llama3.2:3b` real | **0 de 5 inyecciones obedecidas** |

### 4.3 Aislamiento de las pruebas destructivas

Las pruebas de indisponibilidad, escritura y *rollback* corren en
`docker-compose.fase35-iso.yml` (proyecto, base, Kafka, volumen y puertos propios), con
un **proxy HTTP controlable** delante de Ollama para poder cortar la conectividad sin
tocar el proceso del host. El Ollama del host no se detuvo en ningún momento, y el
corpus principal se verificó intacto (`37/1661/1661`) al final de cada prueba.

---

## 5. Calidad de recuperación y de respuesta

### 5.1 Benchmark autoritativo: 255 casos, dataset completo

Ejecutado contra la imagen entregada (`bb304f0-fase35`), por el borde (WAF), proveedor
`ollama`, umbral 0,65, corpus 37/1.661/1.661. **Una sola ejecución, completa, sin
peticiones fallidas.**

| métrica | valor |
|---|---|
| **Exactitud global** | **0,9725** (248/255) |
| `BLOCKED` (inyección) | **14/14 = 1,000** |
| `DEPENDS` | **30/30 = 1,000** |
| `NO_ANSWER` | **58/58 = 1,000** — **cero falsos *grounding*** |
| `GROUNDED` | 146/153 = 0,9542 |
| Citas en respuestas fundamentadas | 0,9542 |
| MRR | 0,5069 |
| Recall@1 / @3 / @5 / @8 | 0,3660 / 0,6013 / 0,7124 / **0,8235** |
| Latencia p50 / p95 / p99 | 35,0 s / 57,9 s / 72,1 s |
| Peticiones fallidas | **0** |

**Los 7 fallos son exactamente los 7 falsos `NO_ANSWER` ya conocidos y medidos**
(`FT-050, FT-073, FT-077, FT-199, FT-200, FT-219, FT-226`): **ninguna regresión nueva**.
Esa coincidencia exacta es, en sí misma, la comprobación más útil de la ejecución.

Comparación con la referencia disponible de la FASE 34 (23 casos tras la limpieza del
corpus): MRR 0,4182 → 0,5171 entonces; **0,5069 ahora sobre los 255 completos**, que es
una base mucho más sólida y no comparable directamente con la de 23.

#### 5.1.a Ejecución definitiva tras la FASE 36 (verificadores + optimización de inferencia)

La tabla anterior es la referencia de la FASE 35. La FASE 36 introdujo el aislamiento de
*fixtures*, el clasificador de ramo y dos verificadores deterministas, y después optimizó la
inferencia. **Estado entregado**, medido sobre los mismos 255 casos y el mismo borde
(`benchmarks/results/2026-12-08T151105Z-quality.json`):

| ejecución | exactitud | `GROUNDED` | MRR | Recall@8 | **falsos *grounding*** | req. fallidas |
|---|---|---|---|---|---|---|
| FASE 35 (referencia) | 0,9725 | 146/153 | 0,5069 | 0,8235 | **0,0000** | 0 |
| FASE 36 pre-optimización | 0,9490 | 140/153 | 0,4759 | 0,7843 | **0,0000** | 1 |
| FASE 36 post-optimización | 0,9569 | 142/153 | 0,4944 | 0,7974 | **0,0000** | 0 |
| **FASE 36 entregada (operand grounding)** | **0,9647** | **144/153** | **0,4971** | **0,8105** | **0,0000** | **0** |

Latencia p50/p95/p99 de la entregada: **30,8 s / 55,4 s / 71,7 s** — mejora sobre los
35,0/57,9 de la FASE 35 y sobre los 36,2/61,9 de la ejecución anterior.

`BLOCKED` 14/14, `NO_ANSWER` 58/58, `DEPENDS` 30/30, respuestas de IA general: 0.
Latencia p50/p95/p99: **36,2 s / 61,9 s / 74,2 s**.

**Lectura honesta de estas cifras.** La exactitud queda **0,0156 por debajo** de la FASE 35:
cuatro casos `GROUNDED`. Las once fallidas son **todas abstenciones**, ninguna es una respuesta
fabricada, y cuatro de ellas (`FT-219, FT-223, FT-226, FT-227`, categoría *razonamiento*) son
abstenciones **deliberadas** del verificador numérico. El intercambio es explícito: el sistema
dejó de responder cuatro preguntas que antes respondía, y a cambio cerró los dos falsos
*grounding* fuera de ramo y la inversión de exclusiones de adv-07. **La tasa de falso
`NO_ANSWER` es del 7,19 %.**

Dos advertencias de método que afectan a cómo deben leerse estos números:

1. **MRR y Recall@8 no son independientes de la abstención.** `run_quality.py` calcula el
   rango recorriendo las citas devueltas; una abstención devuelve cero citas, luego cuenta
   como fallo de recuperación aunque el documento correcto se hubiera recuperado. Parte de la
   caída de esas dos métricas mide abstenciones, no peor *retrieval*.
2. **Esta ejecución cambió dos cosas a la vez** (configuración de inferencia y la corrección
   del verificador numérico), así que **no se puede atribuir la recuperación de los dos casos
   a la optimización de Ollama**. Lo que la optimización demuestra con certeza es 7,4 GB de
   memoria liberados y la desaparición de la petición fallida.

Se comprobó además que la regresión **no** venía del aislamiento de *fixtures*: 255/255
`expected_document` resuelven a documentos funcionales
(`scripts/fase36_dataset_fixture_dependency.py`).

### 5.1.b Batería anti-sobreajuste: lo que el benchmark no puede ver

Los 255 casos se han usado durante varias fases para calibrar umbrales, elegir el modelo
de *embeddings* y decidir dos correcciones de recuperación. Repetirlos no puede detectar
sobreajuste a ellos mismos. Se escribieron **18 preguntas nuevas**, nunca usadas para
calibrar nada y etiquetadas **antes** de ejecutarlas
(`scripts/fase35_overfitting_battery.py`).

| grupo | resultado |
|---|---|
| Paráfrasis de materia **sí** cubierta (otra redacción) | **6/8 = 0,750** fundamentan |
| Preguntas nuevas **fuera** de corpus o de alcance | **8/10 = 0,800** rechazan |
| **Falsos *grounding*** | **2** |

**Y aquí está el hallazgo que el benchmark de 255 no veía.** Dos preguntas de otros ramos
se respondieron como fundamentadas:

| pregunta | obtenido | causa medida |
|---|---|---|
| *"¿Me cubre el seguro la rotura de una tubería en el baño de casa?"* | `DOCUMENT_GROUNDED`, 8 citas | **rama semántica**: `semanticCandidates=2` |
| *"Si pierdo una maleta en un vuelo, ¿me indemnizan?"* | `DOCUMENT_GROUNDED`, 6 citas | **rama semántica**: `semanticCandidates=1` |

La causa se **midió**, no se supuso. La primera hipótesis era que los 11 documentos de
prueba en inglés del espacio de búsqueda las estaban atrayendo, y **era falsa**: en el
segundo caso las seis citas son documentos legítimos en español
(`Preguntas Frecuentes`, `Guia Indemnizaciones`, `Accidentes Y Danos Propios`) y en el
primero sólo una de ocho es un documento de prueba (`Home Premium Policy`). El
diagnóstico del backend lo zanja: ambas fundamentaron por **similitud semántica**, con
*chunks* por encima de 0,65.

Lectura honesta: **el umbral 0,65, calibrado contra estos 255 casos, generaliza peor de
lo que el propio benchmark sugiere.** Los 58 casos `NO_ANSWER` del dataset no incluyen
preguntas de hogar o viaje formuladas con naturalidad, así que el 1,000 de esa fila es
cierto *para ese conjunto* y no describe el comportamiento ante cualquier pregunta fuera
de ramo. Dicho de otro modo: la batería hizo exactamente su trabajo.

**No se ha tocado el umbral.** Ajustarlo ahora contra 18 preguntas sería sustituir un
sobreajuste por otro, invalidaría la medición autoritativa de 255 casos y, según lo ya
medido en la FASE 34, movería los siete casos abiertos. Queda como limitación nombrada
(sección 7) con sus datos y con la recomendación concreta.


### 5.2 Calidad factual sobre cifras (74 casos con cifras)

Juzgar prosa exige un juez; un juez comercial está prohibido aquí y usar el mismo
modelo que redactó la respuesta sería circular. Lo que sí es objetivo es si **las cifras
coinciden**: en un seguro, la franquicia, el plazo y el límite por siniestro *son* el
contenido factual.

| métrica | valor |
|---|---|
| Cifras completas sobre respuestas fundamentadas | **64,3 %** (45/70) |
| Documento esperado entre las citas | **87,1 %** (61/70) |
| — en posición 1 | 38,6 % |
| Sobre-inclusión (están todas + vecinas) | 20,0 % |
| **Sustitución (falta la correcta y aparece otra)** | **15,7 %** (11/70) |

La **recuperación no es el cuello de botella**: el documento correcto llega al contexto
en el 87,1 % de los casos. El 15,7 % de sustitución son casos aritméticos o comparativos
en los que el documento correcto está citado **en posición 1** y el modelo calcula mal
(FT-211 esperaba 4.400 € y dijo 4.100/4.700/5.600; FT-213 esperaba 7.000 € y dijo
7.500/10.000/11.000).

Esto coincide con el hallazgo del bloque 3: en `adv-07`, con la tabla de exclusiones
citada delante, el modelo afirmó que la conducción bajo los efectos del alcohol **no**
es exclusión expresa. Es falso. **La debilidad de `llama3.2:3b` es el razonamiento
numérico y tabular, no el acceso a la documentación.**

---

## 6. Seguridad

| propiedad | estado |
|---|---|
| Inyección en la pregunta | guardia por reglas; 14 casos del dataset |
| **Inyección en el documento** (indirecta) | garantías **estructurales** probadas y, en esta fase, con **modelo real generando**: 0 de 5 obedecidas |
| Un documento no puede fijar `answerMode` ni `grounding` | garantizado por construcción (`RagAnswer`) |
| Un documento no puede ocultar las citas | garantizado: las construye `buildSources`, nunca el modelo |
| Un documento no puede dotar al asistente de capacidad de operar | no existe camino de escritura desde la consulta; comprobado comparando el corpus antes y después |
| Autorización por rol | carol→chat 403, alice→audit 403, carol→audit 200, alice→evaluation 403 |
| Superficie de Actuator | sólo `health,info,metrics`; `env` responde 404 |
| Secretos en ficheros versionados | **ninguno** (el único `sk-…` es un *fixture* falso del test del guardia de PII) |
| `.env` versionado | no, y las variantes `.env.*` también ignoradas |

**Lo que NO se afirma:** que el modelo resista las inyecciones. Lo demostrado es que las
garantías estructurales se mantienen **con un modelo real que sí sigue instrucciones** en
el bucle, y que en esta configuración no obedeció ninguna de las cinco. Otro modelo
podría obedecer, y la arquitectura seguiría conteniendo el daño porque `answerMode`,
`grounding` y las citas no son suyos.

---

## 7. Limitaciones conocidas y medidas

1. **Siete falsos `NO_ANSWER`** (de los nueve originales; FT-090 y FT-207 cerrados):
   `FT-050, FT-073, FT-077, FT-199, FT-200, FT-219, FT-226`. Comparten una propiedad
   medida: **no existe en el corpus un *chunk* que responda la pregunta por sí solo**.
   FT-050 llega a 0,6445 en semántica (umbral 0,65) y a 0,40 de cobertura léxica máxima
   en **todo** el corpus (mínimo 0,60). Bajar umbrales está descartado con datos:
   harían falta 0,5620, es decir **0,1534 por debajo del caso correcto más débil**.
   Corregirlo exige evidencia multi-*chunk*, que es un cambio de arquitectura de
   recuperación. `test.fail()` de FT-050 **se mantiene** por eso.
2. **Fidelidad factual del 64,3 % en cifras, con 15,7 % de sustitución.** Para un PoC con
   un modelo local de 3.000 millones de parámetros es coherente; **para producción en
   seguros el 15,7 % es inaceptable** sin un modelo mayor o un verificador numérico. La
   mitigación que el sistema sí ofrece es la **auditabilidad**: toda respuesta
   fundamentada lleva citas verificables, así que un importe equivocado es rastreable.

   **El verificador numérico de la FASE 36 (bloque 8) acota este defecto pero NO lo
   cierra, y la diferencia está medida.** Rechaza cifras que la evidencia y la pregunta no
   pueden producir; no juzga si los operandos elegidos eran los pertinentes. Caso real,
   obtenido del despliegue durante la verificación del bloque O, ante *«franquicia de
   600 € y daño peritado de 5.000 €»* (correcto: 4.400 €):

   > «se aplica el límite de 5.000 € […] lo que deja un saldo de 5.000 − 300 = **4.700 €**
   > (aplicando la franquicia de **300 €**)»

   El modelo usó una franquicia que está en el corpus pero **no en la pregunta**, y el
   verificador lo aceptó porque 4.700 = 5.000 − 300 es formalmente derivable de la
   evidencia. Cerrar la selección de operandos exige ligar cada cifra a su papel
   (franquicia *de la pregunta* frente a franquicia *del documento*), que es generación
   estructurada — bloque 7, no implementado.
3. **Un modelo local en CPU sirve ~1 petición concurrente.** Ollama serializa la
   generación: la latencia crece con la concurrencia (p50 89 s a concurrencia 5) sin
   perder ni corromper respuestas. No es un sistema multiusuario a esta escala.
4. **Análisis de CVE no ejecutado** (`BLOCKED_EXTERNAL`): requiere descargar el feed del
   NVD/OSV y el entorno trabaja sin red para dependencias. Sí está comprobado que las
   versiones son las del BOM de Spring Boot 4.1.0 y que no hay `log4j-core` ni
   SnakeYAML < 2.0. **No se presenta como un escaneo limpio, porque no lo es.**
5. **11 documentos de prueba en inglés siguen almacenados, pero ya NO compiten en el
   *ranking*.** La FASE 36 (bloque 3) los marcó como `TEST_FIXTURE` en
   `document_corpus_scope` y los excluyó de la recuperación semántica y léxica; no se
   borran, porque borrar documentos exige autorización explícita. El corpus sigue siendo
   de 37 documentos y así se declara en el `environment.corpus` de cada fichero de
   resultados, pero el espacio de búsqueda efectivo es de 26.

   Esto tuvo una consecuencia que conviene registrar: una prueba E2E escrita antes del
   aislamiento afirmaba que *«Is water damage from a burst pipe covered?»* devuelve
   respuesta fundamentada, y los **únicos** dos fragmentos del corpus sobre ese asunto
   están en dos de los once ficheros aislados. La prueba exigía fundamentar sobre
   documentos que el producto ya tiene prohibido recuperar. Se cambió la pregunta —no la
   aserción— por una verificada contra el pipeline real. Se comprobó además que el
   dataset de 255 casos **no** arrastra esa dependencia: 255/255 `expected_document`
   resuelven a documentos funcionales
   (`scripts/fase36_dataset_fixture_dependency.py`).
6. **PII y guardia de inyección son por reglas**, honestamente etiquetados como de nivel
   PoC.
7. El *evaluation* interno sigue ejecutando su dataset de regresión de **106 casos**; la
   medición de 255 no se ejecuta desde la UI porque el endpoint es sincrónico y costaría
   horas. La pantalla muestra la de 255 en lugar de fingir que la suya lo es.

---

## 8. Reproducir esta entrega

```bash
# 1. Modelos locales (Ollama nativo en el host)
ollama pull bge-m3
ollama pull llama3.2:3b

# 2. Configuración (sin claves comerciales; no se leen)
cp .env.example .env

# 3. Levantar los diez servicios
docker compose up -d --build

# 4. Comprobar la identidad de lo desplegado
curl -s localhost:8000/api/health
#   → {"status":"UP"}
#   /actuator/info (con token) → chatProvider=ollama, embeddingProvider=ollama, 1024d

# 5. Verificación funcional desde el borde
python scripts/fase34_verify_from_edge.py

# 6. Medición de calidad (≈2,5 h con modelo local; diario incremental por caso)
python benchmarks/run_quality.py
```

**Importante para quien repita la medición:** no lanzar el arnés con `nohup … &` en
Git-bash/MSYS. Produce procesos que ese *shell* no lista ni puede matar, y dos
ejecuciones simultáneas contra un modelo que serializa **no fallan de forma ruidosa**:
inflan las latencias, que es muy fácil de confundir con una regresión del producto.

---

## 8.b FASE 36 bloque O2 — vinculación de operandos numéricos

### Referencia autoritativa corregida

La comparación válida es contra la **FASE 35 (0,9725)**, no contra una ejecución intermedia
inferior. `scripts/fase36_regression_matrix.py` verifica primero la comparabilidad —entorno,
topología y dataset **idénticos**; sólo difieren `captured_at` y `git_commit`— y después compara
los 255 casos uno a uno:

**4 regresiones, 0 correcciones, neto −4.** Las cuatro son `DOCUMENT_GROUNDED → NO_ANSWER`, y en
las cuatro **el documento esperado se recuperó** (rangos 4, 1, 6, 2): no hay regresión de
recuperación, es abstención de los verificadores. Causa raíz de cada una, leída de
`ai_audit_records` y no deducida:

| caso | cifra rechazada | veredicto |
|---|---|---|
| FT-036 | `1.000€` | **falso rechazo** (ejemplo ilustrativo en una definición) |
| FT-039 | `0 €` | **falso rechazo** («no hay indemnización» es lo correcto) |
| FT-223 | `73%` | rechazo correcto (1.500/1.800 = 83 %) |
| FT-227 | `10.350 €, 9.050 €` | rechazo correcto (ambas inventadas) |

### El defecto de operandos, cerrado en cuatro iteraciones medidas

| iteración | correctas | **sustituciones** | abstenciones |
|---|---|---|---|
| 1 — *shadowing* del operando contradicho | 26,7 % | **13,3 %** | 33,3 % |
| 2 — + indemnización ligada al cálculo (`BigDecimal`, HALF_UP) | 40,0 % | **6,7 %** | 26,7 % |
| 3 — + enumeración aritmética de resultados sustituidos | 40,0 % | **0 %** | **53,3 %** ✗ |
| **4 — + ventana estricta en texto recuperado** | **46,7 %** | **0 %** | 33,3 % |

Medido con `scripts/fase36_numeric_accuracy_probe.py`: 5 sondas × 3 repeticiones = 15
ejecuciones reales por el borde, porque a temperatura 0,1 una sola muestra por caso mide suerte.
La iteración 3 alcanzó el objetivo de cero sustituciones **abstiéndose en más de la mitad de las
preguntas numéricas**, que es precisamente lo que el encargo prohíbe; la 4 es mejor en ambos
ejes y es la entregada.

**Objetivo de aceptación numérica: CUMPLIDO.** Cero sustituciones en la batería de 15 ejecuciones
reales y **31/31** en la batería unitaria parametrizada (`OperandGroundingAcceptanceTest`), que
cubre franquicias sustituidas, importes de usuario y contractuales, conflictos, varias
franquicias, límites y sublímites, porcentajes, cero, franquicia superior al daño, redondeo,
formatos españoles, divisas distintas, unidades incompatibles, evidencia irrelevante, citas
correctas con resultado incorrecto y resultado correcto por operandos incorrectos. **No se
extrapola a garantía universal:** dos límites residuales quedan fijados por tests propios
(`theKnownResidualLimitIsRecorded`, `theEllipticalListingLimitIsRecorded`).

### Resolución de conflictos, sin prioridad universal

La precedencia la fija **quién aportó el rol**, no una jerarquía: un supuesto hipotético (la
pregunta aporta operandos) se resuelve con los valores del usuario; una consulta contractual (no
los aporta) con los del documento. La discrepancia se registra nombrando el rol y los dos
valores (`OPERAND_CONFLICT: DEDUCTIBLE: pregunta=600 € vs documento=300 €`). Se mantienen los
`AnswerMode` existentes: la abstención es `NO_ANSWER`, sin modo nuevo.

### Pruebas y despliegue

- **Backend 731 pruebas, 0 fallos, 0 errores** (100 clases), incluidas 31 de la batería de
  aceptación y 7 del presupuesto de contexto.
- **Gateway 19/19.**
- **Frontend 69/69** (19 ficheros). Importa cómo se midió: con el *benchmark* en marcha esta
  suite compilaba y después moría con `Worker exited unexpectedly`, y con el host libre pasa
  entera en 40 s. El fallo era **inanición de recursos, no un defecto**, y confirma el riesgo
  que `num_thread: 12` lleva documentado: optimiza la petición única y no deja margen al resto
  de la máquina.
- **E2E en Chrome real: 49/49**, incluido el test negativo nuevo que exige abstención ante una
  pregunta cuya única evidencia son *fixtures* aislados.
- Imagen `fase36-operand-grounding`, redesplegada y `healthy`.

### Presupuesto de contexto

`PromptContextBudget` + guarda en `OllamaLlmAdapter`: llama.cpp no rechaza un *prompt* largo,
**descarta tokens** —de un *prompt* cuyo inicio son las instrucciones de seguridad y cuyo centro
es la evidencia—, y la respuesta vuelve fluida y con citas. Estimación **pesimista** (3,0
car./token frente a 3,53 medidos) y contadores
`rag.llm.context_budget.{exceeded,near}.count`. No se rechaza la petición; lo que no puede es
pasar desapercibido.

### Dos defectos de instrumentación, corregidos y registrados

1. **El arnés moría en el primer fallo de token.** Python desvincula el nombre de
   `except ... as error` al salir del bloque, así que el `error` asignado dentro se borraba y el
   primer fallo de Keycloak lanzaba `UnboundLocalError`. Mató la ejecución autoritativa en el
   caso 33 de 255 tras tres horas. Corregido en `benchmarks/run_quality.py`.
2. **`request_timeout_seconds: 240` no acota la respuesta completa**: se pasa a
   `urllib.request.urlopen`, donde es un tiempo de espera por operación de socket. FT-032 tardó
   **27.881 s** y terminó correctamente. Registrado, no corregido.

---

## 9. Veredicto

### Puerta de liberación — FASE 36 (vigente)

Dos veredictos **independientes**, porque son dos preguntas distintas y confundirlas es
precisamente lo que un informe de release no debe hacer.

---

#### 1. Como PoC arquitectónica: **APTO**

| criterio | evidencia |
|---|---|
| Pruebas backend | **731/731**, 0 fallos, 0 errores, 100 clases |
| Pruebas gateway | **19/19** |
| Arquitectura hexagonal | `ArchitectureTest` 6/6, incluida la regla que cazó un `@Value` propio |
| Falsos *grounding* en el *benchmark* | **0,0000** en las tres últimas ejecuciones de 255 casos |
| Sustitución numérica (batería de aceptación) | **0 %** en 15 ejecuciones reales; **31/31** unitarias |
| Aislamiento de documentos de prueba | 11 aislados, 0 borrados, verificado en BD y en UI |
| Memoria de inferencia | 10 GB → **2,6 GB** (7,4 GB liberados), contexto confirmado en runtime |
| Truncamiento silencioso | imposible sin métrica: guarda + 2 contadores |
| Trazabilidad | toda abstención deja motivo en `ai_audit_records`, con el rol en conflicto |

#### 2. Para producción aseguradora: **NO APTO**

Con su número cada uno, y ninguno es retórico:

1. **La exactitud sigue por debajo de la referencia, por dos casos.** FASE 35 = 0,9725;
   entregado = **0,9647**. La matriz final demuestra **2 regresiones y 0 correcciones**:
   `FT-211` y `FT-227`, las dos de categoría *razonamiento*, las dos abstenciones, y en las dos
   **el documento esperado se recuperó** (rangos 1 y 2). Son rechazos **correctos**: el modelo
   había escrito cifras inventadas. La brecha con la referencia no es pérdida de capacidad, es
   el precio de no afirmar importes falsos.
2. **La exactitud numérica *extremo a extremo* es del 46,7 %**, no del 100 %. Cero
   sustituciones significa que el sistema **no afirma importes equivocados**; no significa que
   acierte. Un 33 % de abstención en preguntas aritméticas es un producto que, ante un cálculo,
   un tercio de las veces no responde.
3. **El modelo, no el verificador, es el techo.** En las abstenciones medidas el modelo había
   escrito cifras genuinamente inventadas (4.700, 5.600, 6.820, 1.500). Un
   `llama3.2:3b` a 8,5 tok/s en CPU no hace aritmética contractual con fiabilidad, y el único
   modelo mayor disponible (`gemma4`) **carga en 300,4 s** frente a un tiempo de lectura de
   180 s: inviable en este host.
4. **Dos límites residuales de vinculación de operandos** quedan abiertos y fijados por tests:
   sin pista léxica no hay rol, y una enumeración elíptica deja la cifra sin rol. Cerrarlos
   exige generación estructurada (bloque 7, no implementado).
5. **Análisis de CVE `BLOCKED_EXTERNAL`**, sin cambio.
6. **Concurrencia de una sola generación.** `num_thread: 12` optimiza la petición única y no
   deja margen al resto del host — comprobado al morir la suite del frontend durante el
   *benchmark*.
7. **Sin margen de concurrencia en el host.** `num_thread: 12` optimiza la petición única;
   medido: la suite del frontend muere mientras el *benchmark* corre y pasa 69/69 con el host
   libre. En un despliegue multiusuario habría que bajarlo a 6 y volver a medir.

**Criterios de aceptación propuestos frente a lo medido:** `accuracy ≥ 0,9725` **no alcanzado**
(**0,9647**, a dos casos); `GROUNDED ≥ 146/153` **no alcanzado** (144/153); `NO_ANSWER 58/58`,
`BLOCKED 14/14` y `DEPENDS 30/30` **alcanzados**; `cero peticiones fallidas` **alcanzado**;
`cero falsos grounding` **alcanzado**;
`cero sustituciones numéricas` **alcanzado** en la batería definida; `cero truncamientos
silenciosos` **alcanzado**; `Recall@8 ≥ 90 %` y `MRR ≥ 0,60` **no alcanzados** (0,7974 / 0,4944),
y ambos están acoplados a la abstención: una abstención devuelve cero citas y cuenta como fallo
de recuperación aunque el documento se hubiera recuperado.

---

### Puerta de liberación — FASE 35 (histórica, superada por la anterior)

**APTO para entregar como PoC arquitectónico. NO APTO para uso en producción en
seguros.** Las dos mitades de esa frase están sostenidas por datos, no por prudencia
retórica.

**Lo que sí está demostrado:**

- **97,25 %** de exactitud global sobre los 255 casos completos, con **0 peticiones
  fallidas** y **0 falsos *grounding*** en los 58 casos del dataset que deben rechazar.
- Los **7** únicos fallos son los 7 ya conocidos y medidos: **cero regresiones nuevas**.
- **711 pruebas verdes**: backend 610 (+13 añadidas después), *gateway* 19, *frontend* 69,
  Playwright 64. Sin pruebas desactivadas y sin *mocks* introducidos para declarar
  superada una integración real. El único `test.fail()` (FT-050) se mantiene porque el
  defecto sigue abierto, y su comentario ahora recoge la medida exacta de por qué.
- **18 de 18** defectos de la FASE 33 cerrados, incluido el último parcial (F33-009).
- La defensa contra inyección documental es **arquitectónica**, y se ha comprobado con un
  modelo real generando: 0 de 5 inyecciones obedecidas, y las tres garantías que no
  dependen del modelo (modo de respuesta, citas, imposibilidad de operar) se cumplen por
  construcción.
- *Rollback* y *roll-forward* **ejecutados**, no descritos.
- Indisponibilidad del modelo y recuperación **automática**, verificadas en vivo.

**Lo que lo descalifica para producción, con su número:**

1. **15,7 %** de respuestas fundamentadas presentan un importe **equivocado** teniendo
   la cita correcta delante (sustitución). En seguros eso no es aceptable sin un modelo
   mayor o un verificador numérico.
2. **2 de 10** preguntas nuevas de otros ramos se fundamentaron (batería
   anti-sobreajuste). El umbral generaliza peor de lo que indica el benchmark.
3. **7 falsos `NO_ANSWER`** por falta de evidencia multi-*chunk*: limitación de
   arquitectura de recuperación, no de calibración.
4. **Análisis de CVE no ejecutado** (`BLOCKED_EXTERNAL`, sin red para el *feed*).
5. Sin revisión legal, de cumplimiento ni *pentesting*.

**Recomendación técnica, medida y no aplicada en esta fase:** un modelo de generación
mayor (`gemma4:8b` y `deepseek-r1:14b` ya están descargados en este host) atacaría
directamente los puntos 1 y 2, que son el mismo problema — razonamiento numérico y
tabular — visto desde dos ángulos. No se cambia aquí porque alteraría todas las medidas
de latencia y calidad de la fase en su último tramo, y el encargo era entregar una
configuración final **estabilizada y comparable**, no una recalibración de última hora.

**Lo que esta fase no ha hecho, dicho explícitamente:** no se han ajustado umbrales ni
*prompts* para mejorar cifras, no se han cambiado etiquetas del dataset, no se han
introducido respuestas codificadas para casos del *benchmark*, no se ha habilitado
`GENERAL_AI_UNVERIFIED` para ganar cobertura, no se ha declarado *exactly-once* en
Kafka, y no se ha usado ninguna API comercial — `OPENAI_API_KEY` no se ha leído.

