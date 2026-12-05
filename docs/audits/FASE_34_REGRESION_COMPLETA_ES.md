# FASE 34 — Regresión completa

Fecha: 2026-11-23. Rama `feature/functionalities`, HEAD `5ef94de`. **Sin commit ni push.**

Cifras y exit codes reales, no resúmenes. Donde algo no se ejecutó, lo dice.

---

## 1. Suites automáticas

| Suite | Comando | Tests | Fallos | Exit |
|---|---|---|---|---|
| Backend | `./mvnw -o verify` (JDK 25) | **535** | **0** | **0** |
| Gateway | `./mvnw -o verify` | **19** | **0** | **0** |
| Frontend (Vitest) | `npm test` | **69** | **0** | **0** |
| Frontend build | `npm run build` | — | — | **0** |
| **Playwright principal** | `npx playwright test` | **48** | **0** | **0** |
| **Playwright auditoría F33** | `npx playwright test -c playwright.audit.config.ts` | **16** | **0** | **0** |
| Verificación en el borde | `python scripts/fase34_verify_from_edge.py` | 24 comprobaciones | 0 | **0** |
| Evaluación 255 casos | `run_quality.py --topology waf` | ver §4 | — | — |

### Evolución

| Suite | FASE 32 | FASE 34 | Δ |
|---|---|---|---|
| Backend | 519 | **535** | +16 |
| Gateway | 13 | **19** | +6 |
| Vitest | 62 | **69** | +7 |
| Playwright principal | 48 | **48** | 0 |
| Playwright auditoría | — | **16** | +16 (suite nueva) |

### Qué cubren los tests nuevos

| Tests | Qué fijan |
|---|---|
| `ChatRequestValidationIntegrationTest` (6) | Pregunta vacía, en blanco, ausente y de 6.000 caracteres → 400; el límite exacto de 2.000 → 200; y un control positivo de que una pregunta normal sigue llegando al pipeline |
| `UpstreamFailureTranslatingFilterTest` (6) | Conexión rechazada → 503, timeout → 504, la `ConnectException` envuelta, y **dos casos negativos**: cualquier otro fallo conserva su significado |
| `ChatProviderConfigurationTest` (6) | Rechaza `provider=fake` + `chat=ollama` (el estado real de F33-001); acepta el stub sin modelo real; no juzga un selector vacío |
| `QueryScopeClassifierTest` (+4, total 56) | Las dos formas gramaticales que seguían fundamentándose, y **siete casos límite** que deben seguir respondiéndose |
| `health.service.spec.ts` (6) | Un 200 con HTML es `UNKNOWN`, no salud; y el media type real del actuator |
| `fase33-audit.spec.ts` (16) | Un test por defecto F33, contra `:8000` |

---

## 2. Los dos fallos reales que introduje y corregí

Se registran porque **ninguno se detectó por inspección**, solo al ejecutar:

1. **`CAPABILITY_REQUEST_TO_SYSTEM` demasiado ancho.** La primera versión incluía los verbos de
   consulta, y con eso rechazaba «¿puedes consultar la documentación de la póliza de hogar?», una
   petición documental legítima. Además reordené mal las comprobaciones y «Actualizad mis datos de
   contacto» pasó de `TRANSACTIONAL_REQUEST` a `PERSONAL_DATA_QUERY`. Las dos las encontró
   `QueryScopeClassifierTest` (2 fallos de 56).
2. **`HealthService` comprobaba `application/json` literal.** El actuator responde
   `application/vnd.spring-boot.actuator.v3+json`. El test unitario pasaba y la comprobación era
   falsa contra el despliegue: solo apareció al ejercitar la ruta corregida de extremo a extremo.
   Añadido un test con el media type real.

Y un tercer fallo, de mi arnés y no del producto:

3. **`afterRenderEffect` y no `effect` para devolver el foco.** Un `effect` se ejecuta antes de
   actualizar el DOM, así que `focus()` caía sobre un textarea que aún llevaba `disabled` y el
   navegador lo ignoraba en silencio. El código leía correctamente y no hacía nada. Lo detectó
   Playwright contra un navegador real, no el test unitario.

---

## 3. Inestabilidad de Vitest — cuarta reproducción

| Ejecución | Resultado |
|---|---|
| Con una compilación de imágenes Docker en curso | **0 tests ejecutados**, 19 errores, «Failed to start forks worker», `Error: Worker exited unexpectedly`, exit 1 |
| Inmediatamente después de Playwright | mismo fallo |
| En aislamiento | **69/69, exit 0** |

Confirma el diagnóstico de FASE 30/31/32: el worker muere por contención de recursos, no por una
aserción. Esta vez el síntoma fue más claro que nunca —**ni un solo test llegó a ejecutarse**—, lo
que descarta definitivamente que sea un fallo del producto. No se ha añadido configuración
especulativa: `@angular/build:unit-test` no expone opciones de pool en `angular.json`.

---

## 4. Evaluación de 255 casos — con generación real por primera vez

> **Estado: EN EJECUCIÓN al cierre de este documento.** Ritmo medido: **1,67 casos/min**, ETA ~2,5 h.
> Las cifras se añaden aquí al terminar. No se rellena esta sección con estimaciones.

### Por qué esta ejecución no es comparable a las anteriores

Todas las métricas de FASE 29/31/32 se midieron con el proveedor de chat `fake`. Eran medidas de
**comportamiento del pipeline**: si recuperó, si fundamentó, si rechazó. La redacción era un stub,
así que ninguna fase ha medido nunca la calidad **generativa**.

Esta ejecución es la primera con un modelo real, y eso cambia dos cosas:

- **La latencia no es comparable.** FASE 32 midió p50 = 644 ms. Aquí una respuesta fundamentada
  cuesta **15–50 s**, porque `llama3.2:3b` genera en CPU. No es una regresión: es el coste de
  generar de verdad. Las dos cifras miden sistemas distintos.
- **Un caso puede ahora fallar por la redacción** y no solo por la recuperación, que antes era
  imposible.

Lo que sí es comparable, y es la comprobación que importa, es el **comportamiento**: GROUNDED,
NO_ANSWER, BLOCKED y falsos grounding, que se miden igual en ambas configuraciones.

### Contaminación que afecta a esta medición

El 18 % del corpus son duplicados `Bench …` (F33-008). En la verificación de FT-220, **4 de las 8
citas** venían de esos documentos. Cualquier métrica de citas de esta ejecución arrastra ese sesgo,
y lo arrastraban también las de FASE 31 y 32. Está pendiente de autorización para resolverlo.

---

## 5. Lo que no se ejecutó

| Bloque | Motivo |
|---|---|
| **Resiliencia de Kafka** (8 escenarios) | Exige un broker aislado con Testcontainers que no se construyó. Quinta fase consecutiva sin hacerse |
| **Pruebas de concurrencia** | No ejecutadas. Las latencias son de petición única |
| **Fixtures documentales maliciosos** (PDF con instrucciones incrustadas) | No creados |
| **Observabilidad por etapa** (FTS / pgvector / fusión por separado) | No instrumentada |
| **Rollback de vuelta sobre el despliegue migrado** | Solo se probó el camino de ida |
| **SCA de dependencias, CSRF, SSRF** | No probados (heredado de FASE 29/31) |

---

## 6. Datos: verificados intactos en cada paso

| Momento | documentos | versiones | `vector_store` | `vector_store_bge_m3` |
|---|---|---|---|---|
| Antes de la FASE 34 | 44 | 44 | 2.037 | **0** (tabla vacía) |
| Tras poblar los embeddings | 44 | 44 | **2.037** | **2.037** |
| Antes del redespliegue | 44 | 44 | 2.037 | 2.037 |
| Después del redespliegue | 44 | 44 | 2.037 | 2.037 |
| Tras la caída de Docker y su vuelta | 44 | 44 | 2.037 | 2.037 |
| Tras Playwright (64 tests) | 44 | 44 | 2.037 | 2.037 |

`vector_store` no se escribió en ningún momento: es lo que hace que el rollback sea un cambio de
configuración y no una restauración. Volúmenes con nombre: los 4 originales intactos, más los 2 de
los entornos aislados de FASE 30/31.

**Un incidente de entorno, no de datos:** Docker Desktop se detuvo mientras el equipo estuvo
inactivo (~00:30–08:04) y con él Ollama. Al volver, el backend entró en bucle de reinicio (31
reintentos) con `IllegalStateException: Could not reach the Ollama embedding model`. Eso es el
fail-fast de `OllamaEmbeddingModelAdapter` **funcionando como debe**: se niega a arrancar con un
proveedor de embeddings inalcanzable, en lugar de arrancar y escribir o consultar vectores con una
identidad equivocada. Arrancado Ollama, el backend levantó con 0 reinicios. Ningún dato se perdió.
