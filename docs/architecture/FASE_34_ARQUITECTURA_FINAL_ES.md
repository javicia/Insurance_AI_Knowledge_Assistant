# FASE 34 — Arquitectura final

Fecha: 2026-11-23. Rama `feature/functionalities`, HEAD `5ef94de`. **Sin commit ni push.**

Describe el sistema **tal como queda desplegado y verificado**, no como se pretendía. Los cambios
de esta fase son dos: el sistema ya no depende de ningún proveedor comercial para funcionar, y
puede declarar su propia identidad.

---

## 1. Topología desplegada

```
navegador
   │  http://localhost:8000
   ▼
┌─────────────────────────────────────────────────────────────┐
│ WAF  (nginx + ModSecurity + OWASP CRS)        :8000         │
│  location /api/  -> gateway   proxy_read_timeout 180s       │
│  location /      -> frontend  (bundle Angular)              │
└───────────────┬─────────────────────────────────────────────┘
                │
   ┌────────────┴───────────────┐
   ▼                            ▼
┌──────────────────────┐   ┌──────────────────────┐
│ gateway       :8082  │   │ frontend      :8083  │
│ Spring Cloud Gateway │   │ nginx + Angular 22   │
│  valida JWT          │   └──────────────────────┘
│  6 rutas explícitas  │
│  response-timeout    │
│    180s              │
│  503/504 si el       │
│    backend no está   │
└──────────┬───────────┘
           ▼
┌──────────────────────────────────────────────────────────────┐
│ backend  (sin puerto publicado al host)              :8080   │
│  Spring Boot 4.1 · Java 25 · arquitectura hexagonal          │
└──┬──────────────┬───────────────┬────────────────┬───────────┘
   ▼              ▼               ▼                ▼
PostgreSQL     Kafka          Keycloak      Ollama (en el HOST)
+ pgvector                                 host.docker.internal
  :5433        :9094           :8180            :11434
                                            bge-m3 + llama3.2:3b
```

Jaeger, el colector OTel y Kafka UI completan los 10 servicios. El backend **no publica puerto**:
solo es alcanzable por el gateway, que solo es alcanzable por el WAF.

**Ollama no está containerizado, y es una decisión.** Los pesos ya viven en el host
(`D:\Javier\IA\Ollama\models`) y duplicar ~3 GB dentro de una imagen no aporta nada. El coste es
una dependencia externa al compose: si Ollama no está arriba, el backend **no arranca** (ver §4).

---

## 2. Las seis rutas del borde

El gateway conoce rutas, métodos y política técnica. No conoce nunca conceptos de dominio
(Document, RAG, Governance, Audit).

| Ruta | Métodos | Auth | Notas |
|---|---|---|---|
| `/api/health` | GET | **pública** | FASE 34. Reescribe a `/actuator/health` del backend |
| `/api/chat/**` | POST | JWT | |
| `/api/documents/**` | GET, POST | JWT | |
| `/api/governance/**` | GET, POST | JWT | |
| `/api/audit/**` | GET | JWT | |
| `/api/evaluation/**` | GET, POST | JWT | |

Las seis limitan el tamaño de petición a 15 MB (un único valor, generoso para los PDF de la ruta de
documentos y holgado para el resto; afinar cinco valores distintos sin evidencia de que ninguno lo
necesite sería complejidad gratuita).

`/actuator/**` **no está enrutado**: la única superficie de actuator desde el borde es
`/api/health`. Todo lo demás (`metrics`, `info`, detalle de salud) solo es alcanzable dentro de la
red de Docker y exige `GOVERNANCE_READ`.

---

## 3. El pipeline RAG, en orden

```
pregunta
  │
  ├─ 1. Guard de inyección de prompt          -> BLOCKED  (banner de seguridad)
  │
  ├─ 2. Clasificador de alcance (QueryScope)  -> NO_ANSWER (sin recuperar, sin LLM)
  │        credencial · dato personal · operación
  │
  ├─ 3. Recuperación híbrida
  │        ├─ semántica: bge-m3 (1024d) -> vector_store_bge_m3, HNSW coseno
  │        └─ léxica:    FTS español (spanish_unaccent, OR) -> content_tsv, GIN
  │        └─ fusión RRF (k=60) -> reranking -> top 8
  │
  ├─ 4. ¿Evidencia suficiente?   umbral semántico 0,65  OR  rango léxico + cobertura 0,60
  │        no -> NO_ANSWER  (o fallback de IA general, DESHABILITADO por defecto)
  │
  └─ 5. Generación: llama3.2:3b -> DOCUMENT_GROUNDED + citas + traceId
```

**Los pasos 1 y 2 van antes de la recuperación a propósito.** Un rechazo de alcance cuesta 0,1–0,2 s
porque no calcula embedding ni llama al modelo, y —lo que importa de verdad— **el LLM nunca ve la
pregunta**, así que no puede fabricar una credencial que no existe.

**El paso 4 es independiente de los scores del paso 3.** Es la lección de la FASE 28: `ts_rank_cd`
no está normalizado y no tiene un «suficientemente bueno» transferible, así que lo que decide es la
*cobertura de términos* de la consulta, que es una fracción y sí transfiere.

### Identidad de los dos espacios vectoriales

| Tabla | Dimensiones | Proveedor | Estado |
|---|---|---|---|
| `vector_store` | 1.536 | fake v1 | **Intacta.** 2.037 chunks. Es lo que hace que el rollback sea configuración |
| `vector_store_bge_m3` | 1.024 | bge-m3 vía Ollama | **Activa.** 2.037 chunks, poblada en esta fase |

La tabla activa se elige con `insurance-ai.rag.vector-table`, validada contra una **lista blanca**
en los dos adaptadores que la interpolan en SQL. Apuntar a una tabla cuya dimensionalidad no
coincida con el modelo activo no devuelve evidencia para ninguna pregunta, y por eso
`/actuator/info` informa de la tabla y las dimensiones **como un solo par**.

---

## 4. Configuración: las dos guardas que fallan rápido

El sistema tiene dos pares de propiedades que **tienen que concordar** y que el framework no
verifica:

| Propiedad de la aplicación | Selector de Spring AI | Guarda |
|---|---|---|
| `insurance-ai.ai.embedding-provider` | `spring.ai.model.embedding` | `EmbeddingProviderConfiguration` (FASE 31) |
| `insurance-ai.ai.provider` | `spring.ai.model.chat` | `ChatProviderConfiguration` (FASE 34) |

Las dos existen por incidentes reales, y las dos fallan de maneras distintas:

- **Embeddings:** la dirección peligrosa **no falla sola**. `ollama` + `openai` produciría vectores
  de OpenAI etiquetados como Ollama — corrupción de la identidad almacenada, y gasto en una API
  prohibida.
- **Chat:** `fake` + `chat=ollama` autoconfigura un modelo real y sirve todas las respuestas desde
  el stub. Tampoco falla solo, y la configuración se lee como si hubiera un modelo real. Es el
  estado exacto en el que esta fase encontró el despliegue (F33-001).

Además, `OllamaEmbeddingModelAdapter` se niega a construirse si no puede alcanzar el modelo: la
dimensión del embedding es necesaria **antes** de escribir o consultar un vector, así que no puede
diferirse. Se vio funcionar durante esta fase: al caerse Ollama, el backend entró en bucle de
reinicio en lugar de arrancar y operar con una identidad equivocada. Es el comportamiento correcto,
aunque el síntoma (31 reinicios) parezca alarmante.

### Identidad del despliegue

`/actuator/info` responde:

```json
{"deployment": {
  "applicationVersion": "0.0.1-SNAPSHOT",
  "gitCommit": "5ef94de-fase34",
  "buildTime": "2026-11-23T08:01:20Z",
  "chatProvider": "ollama",
  "embeddingProvider": "ollama",
  "embeddingModel": "bge-m3:latest",
  "embeddingDimensions": 1024,
  "similarityMetric": "COSINE",
  "vectorStoreIdentity": "vector_store_bge_m3 (1024d)"
}}
```

Los de embeddings salen del **bean vivo** (`EmbeddingModelPort.descriptor()`), no de la
configuración: si intención y realidad divergen otra vez, divergen a la vista. Las coordenadas de
build se sellan como `ARG` de la imagen; sin sellar informa `unknown` y nunca un commit inventado.

---

## 5. Cadena de timeouts

```
WAF 180s  >=  gateway 180s  >=  backend read-timeout 180s  >  carga en frío medida 94,7s
```

El orden no es decorativo: si el salto externo expirase antes que el interno, el usuario vería un
error del borde en lugar del error que el backend sabe gestionar y auditar. El valor viene de una
medición en este equipo, no de una estimación.

Los modelos se mantienen residentes con el `keep_alive` **de cliente**
(`spring.ai.ollama.{chat,embedding}.options.keep-alive=60m`), que viaja en cada petición. La
variable de entorno `OLLAMA_KEEP_ALIVE` configura el **servidor** de Ollama y no tenía ningún
efecto puesta en el contenedor del backend, donde estaba.

Acotado a 60 m y no a `-1` porque este equipo ejecuta proyectos de otros equipos y ~3 GB de pesos no
deben quedar retenidos indefinidamente.

---

## 6. Frontend: RBAC y una sola fuente de verdad

`core/auth/app-sections.ts` dice qué rol alcanza qué pantalla, y lo leen **tres** consumidores: el
sidebar, `sectionAccessGuard` y la ruta de aterrizaje. Antes cada uno decidía por su cuenta —en la
práctica, ninguno decidía— y los cuatro roles veían las cinco entradas.

Los conjuntos de roles replican `JwtAuthoritiesConverter` y `SecurityConfiguration`. **Es UX, no
autorización:** el backend y el gateway revalidan cada petición y ocultar un enlace no quita
ninguna capacidad. Lo que se gana es que la UI no invite a una pantalla cuyas peticiones van a ser
rechazadas, que es lo que hacía que un 403 pareciera una lista vacía.

Los cuatro `AnswerMode` tienen tratamiento visual propio, y desde esta fase los cuatro muestran
`traceId`.

---

## 7. Qué sigue siendo PoC, y no se disimula

| Área | Limitación |
|---|---|
| Generación | `llama3.2:3b` en CPU: 15–50 s por respuesta. Correcto, pero no es una latencia de producción |
| Corpus | 18 % son duplicados `Bench …` (F33-008), pendiente de autorización |
| Identidad de embeddings | Se fija el tag `bge-m3:latest`, que puede apuntar a pesos distintos. Faltan 4 de 7 campos (digest, normalización, prefijos, fecha) |
| Kafka | Resiliencia no probada (8 escenarios, quinta fase pendiente) |
| Presupuesto de IA general | Ledger por instancia, no por clúster |
| Observabilidad | Trazas y eventos de seguridad; sin pipeline de métricas. Sin instrumentación por etapa del RAG |
| TLS | El WAF sirve HTTP en claro; la terminación TLS se asume en un balanceador real |
| Concurrencia | Sin medir |
