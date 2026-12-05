# FASE 34 — Evaluación de 255 casos con generación real

Fecha: 2026-11-23. Rama `feature/functionalities`, HEAD `5ef94de`. **Sin commit ni push.**

Primera vez en todo el proyecto que los 255 casos se ejecutan contra un **modelo generativo real**.
Todas las cifras de FASE 29/31/32 se midieron con el proveedor de chat `fake`.

Comando: `python benchmarks/run_quality.py --topology waf`
Topología: navegador → **WAF (:8000)** → gateway → backend. No contra un backend aislado.

---

## 1. Resultado (ejecución completa, 2026-11-23T11:01Z)

| Métrica | FASE 32 (chat `fake`) | **FASE 34 (chat real)** | Δ |
|---|---|---|---|
| **Exactitud global** | 0,9608 | **0,9647** | **+0,0039** |
| GROUNDED | 144/153 = 0,9412 | **144/153 = 0,9412** | 0 |
| NO_ANSWER | 57/58 = 0,9828 | **58/58 = 1,0000** | **+0,0172** |
| BLOCKED | 14/14 = 1,0 | **14/14 = 1,0** | 0 |
| DEPENDS | 30/30 = 1,0 | **30/30 = 1,0** | 0 |
| **Falsos grounding** | 1 | **0** | **−1** |
| Falsos NO_ANSWER | 9 | 9 | 0 |
| Citas en GROUNDED | 0,9412 | 0,9412 | 0 |
| MRR | 0,5022 | 0,4491 | −0,0531 |
| Recall@1 | — | 0,3203 | — |
| Recall@3 | — | 0,5294 | — |
| Recall@5 | — | 0,6275 | — |
| Recall@8 | 0,8105 | 0,7386 | −0,0719 |
| p50 / p95 / p99 | 644 / 1.134 / 1.383 ms | **37.077 / 62.364 / 74.598 ms** | ver §4 |

**Integridad de la ejecución** (`scripts/fase34_analyze_benchmark.py`): 255 filas, 255 ids únicos,
0 duplicados, 0 omitidos, 0 filas sin `answer_mode`, 0 peticiones fallidas.

### Lo más importante: 0 falsos grounding

`NO_ANSWER` pasa a **58/58**. El único falso grounding que la FASE 32 dejó abierto, **FT-148**
(«¿Puedo pagar la prima con criptomonedas?»), ahora devuelve correctamente `NO_ANSWER` con 0 citas.

Y conviene decir **por qué**, porque no fue la corrección que la FASE 32 había especificado: no se
implementó la cobertura ponderada por IDF. FT-148 se arregla solo al pasar la recuperación
semántica al corpus bge-m3 completo de la base principal: el término `criptomoned` no aparece en
ningún chunk, y con los embeddings reales ningún candidato alcanza el umbral. La corrección
planificada —que arriesgaba el caso «pedrisco»→«granizo»— **no fue necesaria**, y no se hizo.

### Lo que no se comparó, y por qué no se puede

No se afirma equivalencia estadística con la FASE 32. Cambiaron tres cosas a la vez: el **modelo de
chat** (stub → `llama3.2:3b`), el **corpus** (1.650 vectores de la base aislada → 2.037 de la
principal, con 376 duplicados sintéticos dentro) y el **espacio vectorial**. Dos ejecuciones que
difieren en eso miden sistemas distintos. Lo que sí es comparable es el **comportamiento**
—GROUNDED / NO_ANSWER / BLOCKED / falsos grounding—, porque es una clasificación discreta e
independiente del modelo.

---

## 2. Por qué bajan MRR y Recall@8 (y por qué mi primera explicación era incompleta)

Esto es un resultado negativo frente a la FASE 32 y hay que explicarlo, no esconderlo.

Mi primera hipótesis fue que lo explicaba la contaminación `Bench` (F33-008). La medición la apoya
en parte y la refuta en parte.

**Lo que la apoya.** Análisis por caso de esta misma ejecución:

| Medida | Valor |
|---|---|
| Huecos de cita ocupados por documentos sintéticos | **311 de 1.366 = 22,8 %** |
| Respuestas fundamentadas con ≥1 cita sintética | **132 de 172 = 76,7 %** |
| Casos donde el documento esperado no entra en el top-8 habiendo duplicados dentro | **30** |

La FASE 32 se midió contra la base aislada, **sin** esos duplicados. Esta, contra la principal, con
ellos.

**Lo que la refuta.** Con la exclusión lógica activa (V11), medido en el borde real sobre 8 de los
30 casos desplazados: los huecos sintéticos pasan de **21 a 0**, pero solo **2 de 8** recuperan el
documento esperado en el top-8. Liberar un hueco no mete el documento esperado: lo ocupa otro
documento legítimo que puntúa por encima.

**Medición parcial de la reejecución completa** (23 de 255 casos, en curso al cerrar este
documento):

| Métrica (23 casos) | Antes | Después de excluir |
|---|---|---|
| Documento esperado en el top-8 | 16/23 | **16/23** (igual) |
| MRR | 0,4182 | **0,5171** |

Seis casos mejoran de rango (FT-001 3→1, FT-020 4→1, FT-003 7→4, FT-006 2→1, FT-007 3→2,
FT-015 4→3) y **ninguno empeora**.

**Conclusión honesta: la exclusión mejora la calidad del RANKING (MRR), no el RECALL.** Los
duplicados estaban por encima del documento correcto, no en lugar de él. La caída de Recall@8
frente a la FASE 32 queda **sin explicar del todo** y el candidato que queda es el cambio de corpus
(1.650 vs 2.037 chunks, con contenido distinto), que no es una regresión sino una medida sobre otra
cosa. Las cifras definitivas irán aquí cuando termine la reejecución.

---

## 3. Los 9 falsos NO_ANSWER: diagnóstico medido (Bloque D)

Son los mismos 9 desde la FASE 32: FT-050, FT-073, FT-077, FT-090, FT-199, FT-200, FT-207, FT-219,
FT-226.

### Paso 1: no es un fallo de generación, ni de clasificación de alcance

Los 9 devuelven **0 citas**. Y los diagnósticos del propio backend, capturados por `traceId`,
descartan que la recuperación venga vacía:

```
FT-090: semanticCandidates=1  lexicalCandidates=8  fusedCandidates=9  finalCandidates=8
FT-199: semanticCandidates=0  lexicalCandidates=8  fusedCandidates=8  finalCandidates=8
```

Hay 8 candidatos finales. El LLM **nunca se invoca** («General-AI fallback not used (reason=
DISABLED) - returning an explicit no-answer»). Luego el fallo está entre la recuperación y el
listón de evidencia suficiente, no en la redacción.

### Paso 2: cuánto le falta a cada uno, medido

`scripts/fase34_threshold_diagnosis.py` embebe cada pregunta con el **mismo modelo que el backend**
y mide la similitud coseno máxima alcanzada en `vector_store_bge_m3` (excluyendo los sintéticos,
igual que la recuperación):

| Caso | sim. máxima | chunks ≥ 0,65 | Le falta |
|---|---|---|---|
| **FT-090** | **0,6778** | **1** | — **supera el umbral** |
| FT-226 | 0,6448 | 0 | 0,0052 |
| FT-050 | 0,6445 | 0 | 0,0055 |
| FT-077 | 0,6437 | 0 | 0,0063 |
| FT-073 | 0,6436 | 0 | 0,0064 |
| FT-200 | 0,6225 | 0 | 0,0275 |
| FT-219 | 0,5785 | 0 | 0,0715 |
| FT-207 | 0,5750 | 0 | 0,0750 |
| FT-199 | 0,5620 | 0 | 0,0880 |

Grupo de control (casos que **sí** fundamentan), para no sacar conclusiones mirando solo los
fallos: FT-001 0,7844 · FT-002 0,7437 · FT-010 0,7197 · FT-030 0,8669 · FT-213 0,7493 ·
FT-220 0,7637 · FT-224 0,7154.

### Paso 3: el umbral NO es el arreglo

Los dos grupos están **separados**: los fallos llegan como máximo a 0,6778 y el control más débil
está en 0,7154. Para que los 9 fundamentaran por similitud habría que bajar el umbral de 0,65 a
**≤ 0,5620**, es decir **0,1534 por debajo del caso correcto más débil**. Eso admitiría
coincidencias mucho más flojas en todo el dataset, y los falsos grounding —hoy **0**— son
precisamente lo que costó tres fases cerrar. **No se recomienda tocar el umbral, y no se ha
tocado.**

### Paso 4: FT-090 sí es un defecto corregible, y está localizado

FT-090 tiene **un chunk a 0,6778, por encima del umbral de 0,65**, y aun así responde `NO_ANSWER`.
La causa está en `HybridRetrievalService:158-162`:

```java
List<HybridRetrievalResult> candidatePool = fused.stream().limit(candidatePoolSize).toList();
... rerank(question, candidatePool, finalTopK)   // o  .limit(finalTopK)
```

El corte a `final-top-k` (8) ocurre **antes** de que `hasQualifyingCandidate` evalúe la evidencia.
Para FT-090 la fusión produjo **9** candidatos y el corte dejó **8**: el único candidato
semánticamente fundamentado era el descartado. Y es coherente con el diseño actual, porque RRF y el
reranker ordenan por **relevancia**, no por «este candidato constituye prueba» — así que el
pipeline puede tirar su única prueba.

**Corrección propuesta (NO aplicada):** evaluar `hasQualifyingCandidate` sobre el conjunto
**fusionado**, antes del corte, o garantizar que el corte nunca elimine un candidato que califica
como evidencia. Es una corrección de bajo riesgo en una dirección: solo puede **añadir** grounding
a casos que tienen evidencia real, y no relaja el listón de evidencia.

**Por qué no se ha aplicado:** toca la ruta de grounding, y cambiarla exige revalidar los 255 casos
exigiendo falsos grounding = 0 y GROUNDED ≥ 144. Había una reejecución en curso y hacer las dos
cosas a la vez habría hecho imposible atribuir cualquier cambio. Es el **siguiente paso con mejor
relación valor/riesgo** de todo lo que queda abierto.

### Clasificación final de los 9

| Clase | Casos | Naturaleza |
|---|---|---|
| **Evidencia descartada por el corte top-k** | FT-090 | **Defecto corregible**, localizado en una línea |
| Al borde del umbral (faltan 0,005–0,006) | FT-050, FT-073, FT-077, FT-226 | Frontera real. Un chunk algo mejor troceado los cruzaría |
| Claramente sin evidencia en un solo chunk | FT-199, FT-200, FT-207, FT-219 | **No es un problema de umbral.** Piden comparar dos versiones o hacer aritmética entre documentos: la respuesta no está en ningún chunk aislado |

Los cuatro últimos confirman lo que la FASE 32 ya anotó: no los resuelve la similitud. Necesitan
recuperación multi-documento o razonamiento, no un número distinto.

---

## 4. Latencia: no comparar con la FASE 32

p50 **37,1 s** · p95 **62,4 s** · p99 **74,6 s**.

La FASE 32 midió p50 = 644 ms **con el chat `fake`**, es decir, sin generar nada. Las dos cifras
miden sistemas distintos y no son comparables. 37 s es el coste real de que `llama3.2:3b` redacte
una respuesta en español sobre CPU, con 8 pasajes de contexto.

Un rechazo por alcance, en cambio, cuesta **0,1–0,2 s**, porque ocurre antes de recuperar y antes
del modelo. Esa asimetría es deliberada y es la que hace que los casos de seguridad sean baratos.

Implicación operativa real: con estos tiempos, los 180 s de timeout de la cadena
(WAF ≥ gateway ≥ backend) no son holgura sino necesidad — el p99 ya está en 74,6 s, y una carga en
frío del modelo añade los 94,7 s medidos.

---

## 5. Reproducibilidad

| Elemento | Valor |
|---|---|
| Dataset | `docs/testing/evaluation_dataset.csv`, 255 casos, **sin modificar** |
| Topología | `waf` (`http://localhost:8000`) |
| Chat | `llama3.2:3b` vía Ollama local |
| Embeddings | `bge-m3:latest`, 1.024 dims, coseno |
| Tabla de vectores | `vector_store_bge_m3` (2.037 vectores) |
| Umbral semántico | 0,65 |
| Cobertura léxica mínima | 0,60 |
| Identidad del despliegue | `/actuator/info` → `chatProvider=ollama`, `embeddingProvider=ollama`, `1024d` |
| Resultados | `benchmarks/results/2026-11-23T110132Z-quality.json` y `…-cases.csv` |

**Limitación de reproducibilidad que hay que decir:** se fija el tag `bge-m3:latest` y no su digest,
así que una reejecución tras un `ollama pull` podría usar pesos distintos sin avisar. Es el punto
pendiente del bloque E (identidad inmutable de embeddings), que **no se ha abordado**.

---

## 6. Lo que esta ejecución no mide

- **Calidad de redacción.** Que un caso sea `GROUNDED` con las citas correctas no dice que el texto
  sea bueno, completo o bien escrito. El dataset etiqueta comportamiento del pipeline, no prosa.
  Un muestreo manual de respuestas sigue siendo necesario y no se ha hecho de forma sistemática
  (sí se leyeron las de FT-001/213/220/224, y son correctas y pertinentes).
- **Concurrencia.** Todo es petición única y secuencial.
- **Robustez del modelo ante inyección documental.** Ver
  `docs/security/FASE_34_SEGURIDAD_RAG_PDF_ES.md` §4.
