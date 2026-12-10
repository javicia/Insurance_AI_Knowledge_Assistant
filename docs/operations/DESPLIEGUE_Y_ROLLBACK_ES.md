# FASE 34 — Despliegue y rollback

Fecha: 2026-11-23. Rama `feature/functionalities`, HEAD `5ef94de`. **Sin commit ni push.**

Este documento describe el cambio de despliegue que introduce la FASE 34 y cómo revertirlo. El
cambio es de **configuración y código**, no de datos: ninguna fila existente se modifica ni se
borra en ningún paso.

---

## 1. Qué cambia en el despliegue

| Qué | Antes (lo que la auditoría de FASE 33 encontró en ejecución) | Después |
|---|---|---|
| Proveedor de chat | `fake` → toda respuesta empezaba por `[FAKE PROVIDER - not a real LLM call]` | `ollama` con `llama3.2:3b`, local, coste 0 € |
| Proveedor de embeddings | **sin definir** → heredaba el `openai` por defecto de `application.yaml` y llamaba a la API de pago (429 «no credits remaining» × 21) | `ollama` con `bge-m3:latest`, explícito |
| Tabla de vectores | `vector_store` (1.536 dims, embeddings `fake` v1) | `vector_store_bge_m3` (1.024 dims, bge-m3) |
| Umbral de similitud | 0,75 (calibrado contra el proveedor fake) | 0,65 (calibrado para bge-m3 en FASE 30) |
| Timeout de lectura HTTP del backend | 30 s | 180 s |
| `response-timeout` del gateway | 30 s | 180 s |
| `proxy_read_timeout` del WAF en `/api/` | 30 s | 180 s |
| Keep-alive de los modelos | `OLLAMA_KEEP_ALIVE` en el contenedor del backend — **no hacía nada**, configura el servidor de Ollama, que corre en el host | `spring.ai.ollama.{chat,embedding}.options.keep-alive=60m`, que viaja en cada petición |
| Ruta de salud en el borde | ninguna; `/actuator/health` caía en el frontend y devolvía `index.html` con 200 | ruta `health` en el gateway: `/api/health` → `/actuator/health` |
| Identidad del despliegue | no consultable | `/actuator/info` con commit, build, proveedores, modelo, dimensiones y tabla activa |

Los tres timeouts están alineados a propósito y en este orden de magnitud (WAF ≥ gateway ≥
backend): si el salto externo expirase antes que el interno, el usuario vería un error del borde en
lugar del error que el backend sabe gestionar. El valor no es arbitrario: la carga en frío de
`llama3.2:3b` en este equipo se midió en **94,7 s**.

---

## 2. Requisito previo: Ollama en el host

Ollama **no** está containerizado a propósito: los pesos ya viven en `D:\Javier\IA\Ollama\models` y
duplicar ~3 GB dentro de una imagen no aporta nada. El backend lo alcanza por
`host.docker.internal`, y el `extra_hosts` del servicio `backend` es lo que hace que el mismo
compose funcione también en un host Linux.

```bash
curl -s http://localhost:11434/api/tags      # bge-m3:latest y llama3.2:3b deben aparecer
curl -s http://localhost:11434/api/ps        # qué hay cargado en memoria ahora
```

Conviene precargar antes de la primera petición real, para no pagar los 94,7 s dentro de una
petición de usuario:

```bash
curl -s http://localhost:11434/api/generate \
  -d '{"model":"llama3.2:3b","prompt":"ok","stream":false,"keep_alive":"60m"}' > /dev/null
curl -s http://localhost:11434/api/embed \
  -d '{"model":"bge-m3:latest","input":"ok","keep_alive":"60m"}' > /dev/null
```

Si Ollama no está accesible, el backend **no arranca**: `EmbeddingProviderConfiguration` falla
rápido a propósito, porque arrancar con un proveedor de embeddings distinto del declarado es la
clase de divergencia silenciosa que provocó A.2.

---

## 3. Paso previo obligatorio: poblar `vector_store_bge_m3`

`vector_store_bge_m3` la crea la migración V10, pero **nace vacía**. Los 1.650 vectores bge-m3 de
FASE 30/31 están en las bases aisladas de los puertos 5434/5435, no aquí. Apuntar el backend
principal a una tabla vacía habría dado cero citas en todas las preguntas.

```bash
python scripts/fase34_embed_main_corpus_bge_m3.py            # ~8 min para los 2.037 chunks
python scripts/fase34_embed_main_corpus_bge_m3.py --verify    # exit 0 si todo cuadra
```

Garantías del script, por diseño:

- `vector_store` se **lee y nunca se escribe**: sus 2.037 embeddings fake v1 quedan intactos, y son
  precisamente lo que permite revertir con un cambio de configuración.
- La única escritura va a `vector_store_bge_m3`, que está vacía: la operación es **aditiva**.
- Conserva el `id` de cada chunk, así que los metadatos (`documentId`, `documentVersionId`, `page`,
  `section`) siguen resolviendo y **las citas no cambian de identidad**.
- Es reanudable: solo embebe los chunks que aún no tienen vector, así que una interrupción no
  duplica trabajo ni viola la clave primaria.

Estado verificado tras ejecutarlo: `vector_store` = 2.037 · `vector_store_bge_m3` = 2.037 a 1.024
dimensiones · 0 chunks sin vector.

---

## 4. Despliegue

```bash
# Sellar la imagen con el origen del que se construye (si se omite, /actuator/info dirá "unknown",
# nunca un commit inventado).
export INSURANCE_AI_BUILD_VERSION="0.0.1-SNAPSHOT"
export INSURANCE_AI_BUILD_COMMIT="$(git rev-parse --short HEAD)"
export INSURANCE_AI_BUILD_TIME="$(date -u +%Y-%m-%dT%H:%M:%SZ)"

docker compose build backend gateway frontend waf
docker compose up -d --no-deps backend gateway frontend waf
```

`--no-deps` a propósito: PostgreSQL, Kafka, Keycloak, Jaeger y el colector no se recrean. No se
toca ningún volumen en ningún momento.

### Comprobación obligatoria antes y después

```bash
docker exec -i insurance-ai-postgres psql -U insurance_ai -d insurance_ai -tAF$'\t' -c \
 "SELECT (SELECT count(*) FROM documents), (SELECT count(*) FROM document_versions),
         (SELECT count(*) FROM vector_store), (SELECT count(*) FROM vector_store_bge_m3);"
```

Debe dar `44 44 2037 2037` en los dos momentos. Medido así en el despliegue del 2026-11-23 00:25:
idéntico antes y después.

### Verificación funcional

```bash
curl -s -i http://localhost:8000/api/health            # 200 + Content-Type JSON + {"status":"UP"}
curl -s http://localhost:8000/actuator/metrics | head   # NO debe ser JSON: el actuator sigue sin ruta
```

Y la identidad del despliegue, que es lo que responde «¿qué está corriendo?»:

```
GET /actuator/info → deployment.chatProvider        = ollama
                     deployment.embeddingProvider   = ollama      (leído del bean vivo)
                     deployment.embeddingDimensions = 1024
                     deployment.vectorStoreIdentity = vector_store_bge_m3 (1024d)
                     deployment.gitCommit           = <el sello de la imagen>
```

`embeddingProvider` y `embeddingDimensions` salen de `EmbeddingModelPort.descriptor()`, no de la
configuración: si intención y realidad vuelven a divergir, divergen **a la vista**.

El criterio de aceptación real no es ninguno de los anteriores, sino que FT-001 responda desde
`http://localhost:8000/assistant` con texto redactado, sin el marcador `FAKE PROVIDER` y con citas
pertinentes.

---

## 5. Rollback

Esta sección se reescribió por completo al cerrar la FASE 34: la versión anterior contenía cuatro
contradicciones reales, y un procedimiento de rollback con contradicciones es peor que no tenerlo,
porque se ejecuta bajo presión y sin tiempo para dudar.

### 5.1 El rollback **no** pasa por `fake` (contradicción corregida)

La versión anterior proponía `INSURANCE_AI_PROVIDER=fake`. Eso es **incompatible** con
`INSURANCE_AI_LOCAL_ONLY=true`, que el compose fija y que rechaza expresamente el stub: un
despliegue que se declara local y real no puede estar respondiendo
`[FAKE PROVIDER - not a real LLM call]`, que es exactamente el defecto F33-001.

Seguir ese procedimiento habría dejado el backend sin arrancar, y quien lo ejecutara habría
concluido que el rollback estaba roto.

**`fake` sigue existiendo y es legítimo, pero no como rollback de producción:** es el proveedor del
perfil `test` y de un arranque local sin modelos. Para usarlo hay que desactivar explícitamente la
postura local:

```bash
# Perfil de DESARROLLO sin Ollama. No es el rollback del despliegue principal.
INSURANCE_AI_LOCAL_ONLY=false INSURANCE_AI_PROVIDER=fake INSURANCE_AI_EMBEDDING_PROVIDER=fake INSURANCE_AI_RAG_VECTOR_TABLE=vector_store INSURANCE_AI_RAG_SEMANTIC_SIMILARITY_THRESHOLD=0.75   docker compose up -d --no-deps backend
```

Que haya que apagar `LOCAL_ONLY` a mano es la garantía funcionando: nadie cae en el stub por
descuido, hay que pedirlo.

### 5.2 Rollback real del despliegue principal

El camino de vuelta **no** cambia de proveedor, porque el proveedor local no es el problema del que
se vuelve. Lo que se revierte es la **imagen** y, si hace falta, la **tabla de vectores**:

```bash
# 1. Volver a la imagen anterior por su ID (no por una etiqueta mutable, ver 5.4).
docker compose up -d --no-deps backend   # con la imagen fijada, ver abajo

# 2. Si además hay que volver al espacio vectorial anterior (1.536 dims, proveedor fake):
#    requiere desactivar LOCAL_ONLY, porque ese espacio lo escribió el proveedor fake.
```

**Importante:** volver a `vector_store` exige también volver al proveedor `fake` y, por tanto,
`LOCAL_ONLY=false`. Los dos espacios no son intercambiables entre proveedores — y desde la FASE 34
`EmbeddingIdentityGuard` lo impide activamente: si se apunta a un espacio cuya identidad registrada
no coincide con el proveedor en ejecución, **el backend no arranca** y dice exactamente qué campo
difiere. Eso convierte un error silencioso de rollback en un fallo inmediato y legible.

### 5.3 `SPRING_AI_MODEL_EMBEDDING=none` no es válido (contradicción corregida)

La versión anterior lo proponía y, unas líneas más abajo, afirmaba que impide arrancar el contexto.
Lo segundo es lo cierto: `PgVectorStoreAutoConfiguration` exige un bean `EmbeddingModel` y sin él
el contexto falla con *No qualifying bean of type EmbeddingModel* (31 contextos de test rotos al
intentarlo en FASE 31).

**La combinación válida con el proveedor fake es dejar el selector como esté:**

| `insurance-ai.ai.embedding-provider` | `spring.ai.model.embedding` |
|---|---|
| `fake` | **cualquiera** (`openai`, `ollama`…) — el adaptador fake no inyecta `EmbeddingModel`, así que no puede desalinearse |
| `ollama` | `ollama` (obligatorio) |
| `openai` | `openai` (obligatorio) |

`EmbeddingProviderConfiguration` verifica exactamente esto al arrancar, y
`EmbeddingProviderConfigurationTest` fija la regla, incluido el caso de que `fake` acepte cualquier
selección. No hay que poner `none` en ningún escenario.

### 5.4 La imagen se fija por ID, nunca por `latest` (contradicción corregida)

La versión anterior hacía `docker tag <image-id> …:latest`, lo que convierte el rollback en una
operación sobre una etiqueta mutable: el siguiente `docker compose build` la sobrescribe y se
pierde el punto de retorno.

**Antes de desplegar, registrar el ID de la imagen que está funcionando:**

```bash
docker inspect insurance-ai-backend --format '{{.Image}}'          # el ID exacto en ejecución
docker images --no-trunc --format '{{.ID}} {{.CreatedAt}}'   insurance-knowledge-assistant-backend                            # histórico disponible
```

Y para volver a él, fijar ese ID en el compose en lugar de reetiquetar:

```yaml
# docker-compose.override.yml, temporal y explícito
services:
  backend:
    image: sha256:<id-exacto-de-la-imagen-anterior>
```

Lo que hay que registrar en cada despliegue, junto al ID: la **configuración efectiva** (la que
`/actuator/info` devuelve) y la **versión de migración** aplicada (`flyway_schema_history`). Una
imagen anterior con migraciones posteriores aplicadas no es un estado válido; ver 5.5.

### 5.5 Compatibilidad de migraciones al volver atrás

Las migraciones de esta fase son **aditivas** y por tanto compatibles con la imagen anterior:

| Migración | Qué añade | ¿La imagen anterior arranca con ella aplicada? |
|---|---|---|
| V10 | `vector_store_bge_m3` | Sí: no la lee |
| V11 | `excluded_document_versions` | Sí: no la lee (la exclusión dejaría de aplicarse) |
| V12 | `embedding_identity` | Sí: no la lee (la verificación de identidad dejaría de aplicarse) |

Es decir: se puede volver a una imagen anterior sin revertir el esquema. Lo que se pierde al hacerlo
son las **garantías** nuevas (exclusión de sintéticos y verificación de identidad), no la capacidad
de arrancar. Flyway nunca se revierte en este proyecto, y no hace falta.

### 5.6 Nada de `TRUNCATE` en un procedimiento de rollback (contradicción corregida)

La versión anterior sugería `TRUNCATE vector_store_bge_m3` como parte del rollback. **Se ha
eliminado del procedimiento operativo.** Revertir configuración no requiere destruir vectores:
basta apuntar `insurance-ai.rag.vector-table` al espacio anterior, que sigue intacto.

Reconstruir un espacio vectorial es una operación **independiente, planificada y destructiva**, con
su propio respaldo y su propia autorización — no un paso de un rollback que alguien ejecuta con el
servicio caído. Si algún día hace falta, el procedimiento es: respaldar, crear una tabla **nueva**,
poblarla, apuntar la configuración a ella y conservar la antigua hasta haber validado la nueva.

---

## 6. Rollback no probado

Honestamente: se ha probado el **camino de ida** (desplegar y comprobar que los recuentos no
cambian). La **conmutación de vuelta sobre el despliegue ya migrado** no se ha ejecutado, igual que
en FASE 32. Lo que sí está verificado, y es la condición que hace posible el rollback, es que
`vector_store` conserva sus 2.037 embeddings originales intactos tras todo el proceso.
