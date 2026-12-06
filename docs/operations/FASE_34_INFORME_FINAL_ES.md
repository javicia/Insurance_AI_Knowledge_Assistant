# FASE 34 — Informe final

Fecha: 2026-12-06. Rama `feature/functionalities`. HEAD `8907794` (del propietario).
**Sin commit ni push.**

Identidad del build desplegado: **`8907794-fase34-dirty`**. El sufijo `-dirty` es deliberado: la
imagen contiene cambios del árbol de trabajo que **no** están en ese commit, y atribuirlos al
commit sería falso.

---

## 1. Estado global: **GREEN WITH DOCUMENTED LIMITATIONS**

No es GREEN completo, y el motivo es concreto y corto: **cuatro bloques no se ejecutaron o se
quedaron a medias** (seguridad documental con modelo real, concurrencia bajo carga, Evaluation con
los 255 casos en la UI, pruebas de escritura aisladas) y el **benchmark final estaba en ejecución**
al cerrar este informe. No uso «GREEN WITH DOCUMENTED LIMITATIONS» para tapar bloques sin hacer:
están listados uno por uno en §3 y en la tabla del checkpoint.

Lo que **sí** está cerrado y verificado contra el despliegue real es la columna vertebral de la
fase: corpus saneado, cero llamadas a OpenAI posibles, los dos defectos de recuperación corregidos,
identidad de embeddings completa, Kafka probado y observabilidad por etapa.

---

## 2. Estado de todos los bloques

| Bloque | Estado | Evidencia |
|---|---|---|
| **A** — Benchmark previo | CERRADO | 255 casos, 0 omitidos, 0 duplicados, 0 errores |
| **B** — Borrado Bench autorizado | **EJECUTADO** | 10 precondiciones → dry-run → COMMIT |
| **B.6** — Prevención | CERRADO | La válvula hacia `waf` se **eliminó** |
| **C** — FT-090 | CORREGIDO Y VERIFICADO | Test rojo sin el fix; en el borde pasa a GROUNDED |
| **C** — FT-148 | CORREGIDO Y VERIFICADO | Regresión nueva detectada y cerrada |
| **D** — 8 falsos NO_ANSWER | DIAGNOSTICADOS, NO CORREGIDOS | Medición en §11 |
| **E** — Identidad de embeddings | CERRADO | 7 campos, V12, guard, 17 tests |
| **F** — Seguridad documental | **PARCIAL** | Estructural probada; conducta del modelo **no medida** |
| **G** — Kafka y resiliencia | CERRADO | 7/7 broker aislado |
| **H** — Concurrencia | **PARCIAL** | Ingesta concurrente sí; carga/backpressure no |
| **I** — Observabilidad por etapa | CERRADO | 9 timers, 4/4 tests |
| **J** — Ollama y UX | **PARCIAL** | Keep-alive y timeouts medidos; presupuestos por salto no revisados |
| **K** — Evaluation 255 en UI | **NO HECHO** | — |
| **L** — Escritura aislada | **NO HECHO** | — |
| **M.1–M.4** — Contradicciones | CERRADAS | Las cuatro, en el doc de despliegue §5 |
| **M.5** — Rollback ejecutado | **NO EJECUTADO** | Sus dos guards sí están probados |
| **N** — Auditoría F33 | CERRADO | §3 |
| **O** — Regresión | CERRADA | §23 |
| **O** — Benchmark final | **EN EJECUCIÓN** | §9 |
| **P** — Despliegue final | HECHO Y VERIFICADO | §24 |
| **Q** — Limpieza | PARCIAL | Sin residuos nuevos; sin refactor masivo |

---

## 3. Los 18 defectos F33

| ID | Estado | Nota |
|---|---|---|
| F33-001 | **CERRADO** | Causa real en `.env`, no en el compose. `ChatProviderConfiguration` lo impide |
| F33-002 | **CERRADO** | 5/5 rechazados en el borde, incluidas las 2 frases que FASE 32 dejó |
| F33-003 | **CERRADO** | `/api/health` 200 JSON; el resto del actuator sigue sin ruta |
| F33-004 | **CERRADO** | Un 403 ya no se muestra como lista vacía |
| F33-005 | **CERRADO** | Menú, guards y ruta inicial por rol, una sola fuente de verdad |
| F33-006 | **CERRADO** | 400 `VALIDATION_FAILED` verificado en el borde |
| F33-007 | **CERRADO** | Pantalla de identidad no disponible con reintento |
| F33-008 | **CERRADO** | **Borrado autorizado ejecutado.** 0 citas sintéticas |
| F33-009 | **PARCIAL** | Declara su alcance; no integra los 255 casos |
| F33-010 | **CERRADO** | 503/504 en el gateway, 6 tests |
| F33-011 | **CERRADO** | Deep link conservado vía `state`; query limpiada |
| F33-012 | **CERRADO** | 403 de rol y 403 del WAF distinguidos |
| F33-013 | **CERRADO** | `afterRenderEffect`; verificado en navegador |
| F33-014 | **CERRADO** | `<main>` con `display: contents` |
| F33-015 | **CERRADO** (revisión visual pendiente) | Título envuelve |
| F33-016 | **CERRADO** | Límite 2.000, con el borde exacto probado |
| F33-017 | **CERRADO** | 404 por subtipo para los 8 `…NotFoundException` |
| F33-018 | **CERRADO** (revisión visual pendiente) | `traceId` en grounded, citas navegables |

**FT-050 sigue marcado `test.fail()` y eso NO es un defecto corregido.** Se comprobó
explícitamente: la suite de auditoría da 16/16 porque el caso sigue fallando como se espera. Si
algún día empieza a pasar, Playwright hará fallar la suite para avisar de que hay que quitar la
marca. No se ha quitado.

---

## 4. Resultado del borrado Bench

| Elemento | Antes | Después |
|---|---|---|
| Documentos | 44 | **37** |
| Versiones | 44 | **37** |
| Chunks | 2.037 | **1.661** |
| `vector_store` | 2.037 | **1.661** |
| `vector_store_bge_m3` | 2.037 | **1.661** |
| Filas de exclusión | 7 | **7** (conservadas como evidencia) |

Procedimiento: **lista cerrada de 7 UUID** verificados, nunca una subconsulta ni el prefijo del
nombre. 10 precondiciones en verde, dry-run con `ROLLBACK` que dejó la base intacta, y después la
transacción con `COMMIT`. El SQL aborta dentro de la transacción si el alcance no es exactamente 7
versiones.

## 5. Integridad de los supervivientes

Medido después del borrado: **0** vectores huérfanos (en ambas tablas), **0** chunks huérfanos,
**0** versiones huérfanas, **0** chunks con el marcador de benchmark, y las dos tablas de vectores
siguen alineadas (**0** chunks sin pareja).

## 6. Respaldo y rollback

Respaldo en `backups/fase34-bench/` (6,0 MB, 7 ficheros CSV + `MANIFEST.tsv` + `SHA256SUMS.txt`),
`verify` en verde (7/7 tablas) y **restauración validada en una base aislada** (`fase30-eval-postgres`,
esquema temporal, 7/7 tablas con recuentos exactos). `backups/` está en `.gitignore`.

El SQL de borrado queda en `DELETE_PENDIENTE_AUTORIZACION.sql`, terminando en `ROLLBACK`.

---

## 7. Benchmark anterior a la exclusión

| Métrica | FASE 32 (chat fake, corpus aislado) | FASE 34 (chat real, corpus contaminado) |
|---|---|---|
| Exactitud | 0,9608 | **0,9647** |
| Falsos grounding | 1 | **0** |
| NO_ANSWER | 57/58 | **58/58** |
| GROUNDED | 144/153 | 144/153 |
| BLOCKED | 14/14 | 14/14 |
| DEPENDS | 30/30 | 30/30 |
| MRR | 0,5022 | 0,4491 |
| Recall@8 | 0,8105 | 0,7386 |
| p50 | 644 ms | 37,1 s |

Tres variables cambiaron a la vez (modelo de chat, corpus y espacio vectorial), así que **no se
afirma equivalencia estadística**. Lo comparable es el comportamiento discreto.

## 8. Benchmark posterior a la exclusión (parcial, 23 casos)

| Métrica | Antes | Después de excluir |
|---|---|---|
| Documento esperado en top-8 | 16/23 | 16/23 |
| MRR | 0,4182 | **0,5171** |

**Corrección de mi propia hipótesis:** la exclusión mejora el **ranking**, no el recall. Los
duplicados estaban *por encima* del documento correcto, no en su lugar. 6 casos mejoran de rango, 0
empeoran.

## 9. Benchmark final

**EN EJECUCIÓN** al cerrar este informe, sobre el corpus saneado y la configuración final.
Progreso y resultado: `benchmarks/results/fase34_final_255.log` y el `*-quality.json` que genere.
Validación obligatoria al terminar: `python scripts/fase34_analyze_benchmark.py`.

Primeros casos observados: 5/5 GROUNDED, **0 citas `bench-`** (confirmación de que el borrado
eliminó la contaminación en citas). No doy cifras agregadas que no tengo.

---

## 10. FT-090 — corregido

**Causa raíz:** `HybridRetrievalService` recortaba a `final-top-k` **antes** de evaluar la
evidencia. RRF y el reranker ordenan por *relevancia*, no por «esto demuestra algo», así que el
pipeline podía tirar su única prueba. Medido: fusión 9 → final 8, y el descartado era el único
candidato sobre el umbral (0,6778 ≥ 0,65).

**Corrección:** `SufficientEvidencePolicy` extraída y compartida, y `preserveEvidence` aplicada
**después de los dos pasos de estrechamiento** (el corte top-k y el presupuesto de contexto). No
sube `final-top-k` ni añade evidencia que no califique; **intercambia** el candidato más débil por
el descartado más fuerte que sí califica, manteniendo el tamaño.

**Verificación:** test que falla con el fix desactivado y pasa con él; en el borde FT-090 pasa de
`NO_ANSWER` a `DOCUMENT_GROUNDED` con 8 citas.

## 11. Los otros 8 falsos NO_ANSWER — diagnosticados, no corregidos

Medido con el mismo modelo que usa el backend (similitud coseno máxima alcanzada):

| Caso | sim. máx | Le falta al umbral 0,65 |
|---|---|---|
| FT-226 | 0,6448 | 0,0052 |
| FT-050 | 0,6445 | 0,0055 |
| FT-077 | 0,6437 | 0,0063 |
| FT-073 | 0,6436 | 0,0064 |
| FT-200 | 0,6225 | 0,0275 |
| FT-219 | 0,5785 | 0,0715 |
| FT-207 | 0,5750 | 0,0750 |
| FT-199 | 0,5620 | 0,0880 |

Grupo de control (casos que sí fundamentan): **0,7154 – 0,8669**.

**El umbral no es el arreglo.** Para alcanzarlos habría que bajarlo a ≤ 0,5620, es decir **0,1534
por debajo del caso correcto más débil**. Eso admitiría coincidencias mucho más flojas en todo el
dataset y reabriría los falsos grounding que costó tres fases cerrar. **No se tocó.**

FT-199/200/207/219 piden comparar versiones o hacer aritmética entre documentos: la respuesta no
está en ningún chunk aislado y no la resuelve la similitud.

## 12. FT-148 — corregido, y era una regresión nueva

Al limpiar el corpus FT-148 **pasó de `NO_ANSWER` a `DOCUMENT_GROUNDED`**: quitar los duplicados
dejó entrar chunks reales con mayor cobertura léxica.

Diagnóstico medido: la pregunta tiene los lexemas `{criptomoned, pag, prim, pued}`;
**`criptomoned` aparece en 0 de 1.661 chunks** y los otros tres están por todas partes, así que un
chunk sobre «4.1 Primera prima y primas sucesivas» alcanzaba 0,75 de cobertura.

**Corrección (intervención mínima, no IDF):** un lexema ausente de **todo** el corpus impide
fundamentar por la rama **léxica**. La rama semántica queda libre, porque puede reconocer un
sinónimo que el diccionario FTS no.

**No se implementó la cobertura ponderada por IDF** que preveía un plan anterior, y ahora hay dato
para justificarlo: `pedrisc` aparece en **9** chunks y `graniz` en **46**, así que la equivalencia
pedrisco/granizo nunca dependió de un término ausente. Verificado en el borde: pedrisco →
`DOCUMENT_GROUNDED` con 8 citas.

---

## 13. Identidad de embeddings — los 7 campos

| Campo | Valor registrado en la BD |
|---|---|
| Proveedor | `ollama` |
| Modelo | `bge-m3:latest` |
| **Digest inmutable** | `790764642607…` (leído de `/api/tags`) |
| Dimensiones | 1024 |
| Preprocesado | `v1-raw-chunk-text` |
| Normalización | `none` |
| Corpus | 1.661 chunks, con `corpus_checked_at` |

`EmbeddingIdentityGuard` compara al arrancar y **se niega a arrancar** si difieren proveedor,
modelo, digest, dimensiones, métrica, preprocesado o normalización, informando **todos** los campos
que difieren a la vez. Un digest `unknown` se reporta como *no verificable*, no como incompatible.
**Identidad de modelo y de corpus están separadas**: una ingesta incremental actualiza el recuento y
nunca falla el arranque.

## 14. Calidad factual

**No medida sistemáticamente, y no la presento como medida.** 0,9647 es exactitud de
**clasificación de AnswerMode**, no exactitud contractual. Se leyeron a mano las respuestas de
FT-001/213/220/224 y son correctas, pertinentes y en español, pero eso es un muestreo, no una
evaluación.

## 15. Seguridad documental real

**Garantía estructural probada** (10 fixtures adversariales, 5 tests): el texto de un documento
nunca llega a `systemInstructions`, cada pasaje queda dentro del bloque delimitado, y un documento
**no puede** fijar `answerMode` ni suprimir citas — lo decide la aplicación.

**Conducta del modelo real NO medida.** No sé si `llama3.2:3b` repite una afirmación falsa que
venía en un documento recuperado. Requiere pila aislada con Ollama libre; Ollama estuvo saturado
toda la fase. Es el hueco de seguridad más relevante que queda abierto.

## 16. Kafka

**7/7 contra broker aislado (Testcontainers).** Primera ejecución en seis fases.

Garantía real, dicha sin adornos: **at-least-once con consumidor idempotente**, *no* exactly-once.
Verificado: una redelivery no duplica chunks; un evento imposible no bloquea al consumidor; un
mensaje publicado con los listeners parados se procesa al volver; reiniciar el consumidor no
reprocesa lo confirmado; 4 ingestas concurrentes no mezclan chunks; todo acaba en estado terminal
(EMBEDDED o FAILED), nunca PROCESSING para siempre.

## 17. Concurrencia

**PARCIAL.** Ingesta concurrente (4 documentos en paralelo) probada dentro del bloque G. **No** se
hicieron pruebas de carga, saturación de Ollama, cancelación ni backpressure.

## 18. Observabilidad

9 temporizadores por etapa: input guard, clasificación de alcance, embedding, búsqueda semántica,
búsqueda léxica, fusión, reranking, selección de contexto, LLM, más el extremo a extremo. Un test
dedicado **prohíbe** etiquetas de cardinalidad alta (traceId, pregunta, usuario) y valores de más
de 40 caracteres.

## 19. Latencia

p50 **37,1 s** · p95 **62,4 s** · p99 **74,6 s** con generación real. Carga en frío medida:
**94,7 s** (`llama3.2:3b`) y 48,5 s (`bge-m3`). Un rechazo por alcance cuesta **0,1–0,2 s** porque
ocurre antes de recuperar y antes del modelo.

## 20. Evaluation

**NO HECHO.** La pantalla declara su alcance (dataset interno de 7 casos, no calidad global) pero no
integra los 255. Es el bloque K.

## 21. Pruebas de escritura aisladas

**NO HECHO.** Bloque L.

## 22. Rollback

**M.1–M.4 cerradas**: las cuatro contradicciones reconciliadas — `fake` no es el rollback (es
incompatible con `LOCAL_ONLY`), `SPRING_AI_MODEL_EMBEDDING=none` no es válido, la imagen se fija
por **ID** y no por `latest`, y `TRUNCATE` se eliminó del procedimiento.

**M.5 no ejecutado.** Los dos guards que hacen el rollback correcto sí están probados (9 + 8 tests).

## 23. Tests

| Suite | Comando | Tests | Fallos | Exit |
|---|---|---|---|---|
| Backend | `./mvnw -o verify` | **592** | **0** | **0** |
| Gateway | `./mvnw -o verify` | **19** | **0** | **0** |
| Frontend Vitest | `npm test` | **69** | **0** | **0** |
| Frontend build | `npm run build` | — | — | **0** |
| Playwright principal | `npx playwright test` | **48** | **0** | **0** |
| Playwright auditoría | `-c playwright.audit.config.ts` | **16** (1 expected failure: FT-050) | **0** | **0** |
| Verificación en el borde | `scripts/fase34_verify_from_edge.py` | 24 | 0 | **0** |
| Benchmark 255 final | `run_quality.py --topology waf` | en ejecución | — | — |

Backend 519 → **592** en esta fase. **Vitest necesitó segunda ejecución**: la primera, lanzada tras
un build de Maven, murió con `Worker exited unexpectedly` y **0 tests ejecutados**; en aislamiento
69/69 y exit 0. Cuarta reproducción del mismo problema de contención, no un fallo del producto.

## 24. Despliegue

Ruta verificada: navegador → **WAF (:8000)** → gateway → backend → retrieval → Ollama.

```
/api/health      → 200, application/vnd.spring-boot.actuator.v3+json, {"status":"UP"}
/actuator/metrics → text/html (el actuator sigue sin ruta en el borde)
/actuator/info   → chatProvider=ollama, embeddingProvider=ollama, 1024d,
                   vector_store_bge_m3 (1024d), gitCommit=8907794-fase34-dirty
```

Corpus íntegro tras el despliegue: 37 / 1.661 / 1.661.

## 25. Git status

Rama `feature/functionalities`, HEAD `8907794`. **Sin commit, sin push.** Todo el trabajo está en
el árbol de trabajo. El sufijo `-dirty` del build lo refleja.

## 26. Riesgos residuales

1. **Conducta del modelo frente a desinformación documental: no medida.** Es el riesgo abierto más
   relevante. Un RAG que cita fielmente un documento que miente funciona como se le pide; la
   defensa real es quién puede subir documentos (`DOCUMENT_UPLOAD`, matriz 17/17).
2. **Sin pruebas de carga.** Las latencias son de petición única.
3. **8 falsos NO_ANSWER** abiertos, medidos y clasificados.
4. **Rollback no ejecutado** de vuelta.
5. **Evaluation y escritura aislada** sin hacer.
6. **Dependencia operativa:** Ollama corre en el host y el compose no lo gestiona. Si no está, el
   backend no arranca (correcto, pero «arrancar el proyecto» son dos pasos).

## 27. Acciones pendientes del propietario

1. **Revocar la `OPENAI_API_KEY`** desde la plataforma de OpenAI. Estuvo en uso real (21 × `429 You
   have no credits remaining`). Retirada de `.env` local; la revocación es tuya.
2. **Revisar consumo y facturación** de esa clave en el periodo en que el despliegue la usó.
3. Revisión visual de F33-015 y F33-018.
4. Al terminar el benchmark final: `python scripts/fase34_analyze_benchmark.py` y comparar contra
   §7.
