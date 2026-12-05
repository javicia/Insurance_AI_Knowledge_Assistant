# FASE 34 — Plan de limpieza de los documentos sintéticos de benchmark (F33-008)

Fecha: 2026-11-23. Rama `feature/functionalities`, HEAD `5ef94de`. **Sin commit ni push.**

**Estado: exclusión lógica APLICADA y verificada. Borrado físico PREPARADO Y NO EJECUTADO,
pendiente de tu autorización explícita.**

---

## 1. Qué son estos documentos, confirmado por procedencia y no por el nombre

El enunciado advierte expresamente: «No supongas que todos los documentos cuyo nombre empieza por
Bench son eliminables. Confirma su procedencia.» Así que el nombre solo se usó para localizar
candidatos, y la procedencia se confirmó con **tres señales independientes**:

1. **El marcador de ejecución que el propio script escribe.** `run_benchmark.py::_unique_pdf()`
   inyecta en cada PDF que genera la línea «Identificador único de ejecución de benchmark:
   &lt;epoch&gt;-&lt;stem&gt;». Los **7 de 7** candidatos lo contienen en su texto extraído.
2. **Tipo y clasificación uniformes.** Los 7 son `POLICY`/`INTERNAL`, que es exactamente lo que el
   script fija al subirlos.
3. **Duplican un documento legítimo.** Cada uno corresponde al *stem* de un PDF real del corpus.

| Documento sintético | Duplica a | `document_id` |
|---|---|---|
| Bench poliza-general-auto | Poliza General Auto | `1a49e222-…c37a` |
| Bench poliza-general-auto | Poliza General Auto | `6394c1fa-…6743` |
| Bench poliza-general-auto | Poliza General Auto | `d6604479-…2199` |
| Bench condiciones-generales-auto-v1 | Condiciones Generales Auto V1 | `9aa21ffc-…e419b` |
| Bench condiciones-generales-auto-v2 | Condiciones Generales Auto V2 | `f89d8c2a-…3448` |
| Bench terceros-ampliado-lunas | Terceros Ampliado Lunas | `ee379044-…582c` |
| Bench terceros-ampliado | Terceros Ampliado | `270f852f-…8e16` |

Los 7 se crearon el **2026-08-14 entre 11:26 y 11:31**: una sola sesión de benchmark. Tres son
duplicados del *mismo* documento, lo que encaja con varias ejecuciones seguidas.

### Volumen

| Métrica | Valor |
|---|---|
| Documentos | **7** de 44 |
| Versiones | 7 |
| Chunks (`document_chunks`) | **376** |
| Vectores en `vector_store` | **376** de 2.037 (**18,46 %**) |
| Vectores en `vector_store_bge_m3` | **376** de 2.037 (**18,46 %**) |

### Daño medido, no supuesto

De la ejecución de 255 casos del 2026-11-23 (análisis por caso con
`scripts/fase34_analyze_benchmark.py`):

| Medida | Valor |
|---|---|
| Huecos de cita ocupados por documentos sintéticos | **311 de 1.366 = 22,8 %** |
| Respuestas fundamentadas con al menos una cita sintética | **132 de 172 = 76,7 %** |
| Casos donde el documento esperado **no** entraba en el top-8 habiendo duplicados dentro | **30** |

En FT-220, **4 de las 8 citas** mostradas al usuario eran texto sintético duplicado.

---

## 2. Lo que YA está hecho: exclusión lógica (no destructiva)

### Cómo

`V11__exclude_synthetic_benchmark_documents.sql` crea
`excluded_document_versions(document_version_id PK, document_id, document_name, reason,
excluded_at)` y la puebla **por el marcador de procedencia**, no por el nombre.
`RetrievalFilterSql` añade un `NOT EXISTS` contra esa tabla, y lo hace en el **único sitio que
comparten las dos ramas de recuperación**: si la rama semántica y la léxica filtraran distinto, la
fusión híbrida combinaría conjuntos de candidatos filtrados de forma distinta, y excluir en una
sola sería peor que no excluir.

### Por qué así y no de otras formas

| Alternativa | Por qué no |
|---|---|
| Filtrar por el prefijo `Bench ` en la consulta | Frágil (un documento legítimo podría llamarse así) y no deja registro de por qué se excluyó cada uno |
| Marcar en el `metadata` de `vector_store` | Exigiría `UPDATE` sobre `vector_store`, que el proyecto prohíbe y que además es lo que hace posible el rollback |
| Borrar directamente | Irreversible sin reingesta, y requiere tu autorización |

### Garantías

- **Aditiva**: crea una tabla y mete 7 filas. No hay `UPDATE` ni `DELETE` sobre ningún dato.
- **Reversible con una orden**: `DELETE FROM excluded_document_versions;` restaura exactamente el
  comportamiento anterior.
- **Verificada**: datos antes y después de aplicar V11, idénticos — 44 documentos / 2.037 / 2.037.

### Efecto medido en el borde real

Sobre 8 de los 30 casos desplazados, preguntando por `:8000`:

| Medida | Antes | Después |
|---|---|---|
| Huecos de cita sintéticos | **21** | **0** |
| Recuperan el documento esperado en el top-8 | 0/8 | **2/8** |

**El objetivo principal se cumple del todo: ya no se cita basura sintética como evidencia.** Pero
hay que ser honesto con la segunda fila: liberar huecos **no** devuelve automáticamente el
documento esperado al top-8, porque los huecos liberados los ocupan otros documentos legítimos que
puntúan por encima. Eso **refuta parcialmente** la hipótesis que yo mismo había escrito antes de
medirlo —que la contaminación explicaba por sí sola la caída de MRR (0,5022 → 0,4491) y Recall@8
(0,8105 → 0,7386) frente a la FASE 32—. Explica el 22,8 % de huecos desperdiciados; no explica
toda la caída. Queda como causa pendiente de investigar que la FASE 32 se midió contra la base
aislada, con un corpus de 1.650 vectores y distinto contenido, no contra estos 2.037.

La reejecución completa de los 255 casos con la exclusión activa está en marcha; sus cifras irán a
`docs/rag/FASE_34_BENCHMARK_255_REAL_ES.md`.

### Tests

`SyntheticDocumentExclusionIntegrationTest`, 4 casos contra PostgreSQL real:

- una versión excluida es invisible a la rama **semántica**, y el duplicado legítimo sobrevive;
- también es invisible a la rama **léxica** (con contenido idéntico, que es como era la
  contaminación real);
- con la tabla vacía **nada cambia** — el estado de un despliegue que nunca ejecutó el benchmark, y
  el estado al que vuelve el rollback;
- la exclusión **compone** con un `RetrievalFilter` explícito: un filtro que nombre la versión
  excluida no puede resucitarla.

---

## 3. Respaldo: hecho y validado

`scripts/fase34_bench_backup.py`

```bash
python scripts/fase34_bench_backup.py backup        # vuelca a backups/fase34-bench/
python scripts/fase34_bench_backup.py verify        # recuentos volcado vs base
python scripts/fase34_bench_backup.py test-restore  # restaura en BD AISLADA y compara
python scripts/fase34_bench_backup.py emit-delete   # IMPRIME el SQL (no lo ejecuta)
```

### Contenido del respaldo (6,0 MB)

| Tabla | Filas |
|---|---|
| `documents` | 7 |
| `document_versions` | 7 |
| `document_version_contents` | 7 |
| `document_chunks` | 376 |
| `vector_store` | 376 |
| `vector_store_bge_m3` | 376 |
| `excluded_document_versions` | 7 |

`verify`: **7/7 tablas consistentes**. `test-restore` contra `fase30-eval-postgres` (base aislada,
volumen propio, esquema temporal): **7/7 tablas restauradas con recuentos exactos**. El esquema de
prueba se eliminó después.

### Un defecto que tuvo mi propio respaldo, y cómo salió

La primera versión contaba filas con `splitlines()` y reportaba **896** donde hay **376**:
`vector_store.content` y `document_chunks.content` contienen los saltos de línea del PDF original,
así que una fila CSV ocupa varias líneas de fichero. Lo delató que `vector_store_bge_m3` **sí**
daba 376 — porque el script de embeddings normaliza los saltos a espacios y allí una fila sí es una
línea. Corregido usando un parser CSV de verdad. **Importa porque un respaldo cuyo recuento no es
fiable no es un respaldo**: habría dado por bueno un volcado incompleto, o habría bloqueado uno
correcto.

### Qué NO entra en el respaldo, y por qué

`ai_audit_records` **no** se respalda, y se comprobó antes de decidirlo: sus columnas de texto son
`trace_id`, `outcome`, `provider`, `grounding_status`, `retrieval_outcome`, `prompt_key` y
`error_classification`. **No guarda el texto de la pregunta ni de la respuesta**, así que borrar
estos documentos **no deja ninguna traza de auditoría huérfana**. Si guardara las respuestas, el
borrado sería una decisión bastante más seria y este documento recomendaría otra cosa.

---

## 4. Borrado físico: PREPARADO, NO EJECUTADO

El SQL está en `backups/fase34-bench/DELETE_PENDIENTE_AUTORIZACION.sql`, generado por
`emit-delete`. Características deliberadas:

- Todo en **una transacción**: si cualquier paso falla, no se borra nada.
- **Termina en `ROLLBACK`**, no en `COMMIT`. Ejecutarlo tal cual no borra nada: alguien tiene que
  cambiar esa línea a mano, a propósito.
- Imprime recuentos **antes y después** en la misma sesión, para que queden en el log.
- El criterio es `excluded_document_versions`, poblada por procedencia.

### Orden del borrado, y por qué ese orden

1. **`vector_store` y `vector_store_bge_m3` primero.** No tienen clave ajena hacia
   `document_versions` — se referencian por el JSON de `metadata` —, así que **ningún `CASCADE` los
   alcanza**. Si se borraran los documentos primero, estos 752 vectores quedarían huérfanos y
   seguirían siendo recuperables: el peor resultado posible.
2. **`document_chunks` y `document_version_contents`.** Son `ON DELETE CASCADE` desde
   `document_versions`, así que el paso 3 los arrastraría; se borran explícitamente para que el
   recuento sea auditable.
3. **`document_versions` y después `documents`.** `document_versions.document_id` es
   `ON DELETE NO ACTION`: el orden es obligatorio, no una preferencia.
4. **`excluded_document_versions` se queda como está**, a propósito: es el registro de qué se
   retiró y por qué. Vaciarla borraría la justificación.

### Resultado esperado

| Métrica | Antes | Después |
|---|---|---|
| Documentos | 44 | **37** |
| `vector_store` | 2.037 | **1.661** |
| `vector_store_bge_m3` | 2.037 | **1.661** |

### Requisitos previos (todos cumplidos salvo el último)

- [x] `backup` ejecutado
- [x] `verify` en verde
- [x] `test-restore` en verde en base aislada
- [x] Exclusión lógica aplicada y verificada (el producto ya no cita basura)
- [x] Comprobado que no deja auditoría huérfana
- [ ] **Tu autorización explícita para la operación destructiva**

---

## 5. Rollback

### Si se revierte solo la exclusión lógica

```sql
DELETE FROM excluded_document_versions;
```

No hace falta reiniciar: la condición se evalúa en cada consulta. El comportamiento vuelve a ser
exactamente el anterior, con duplicados incluidos.

### Si se ejecutó el borrado y hay que deshacerlo

```bash
# Restaurar en orden de dependencias (padres antes que hijos), desde backups/fase34-bench/
for t in documents document_versions document_version_contents document_chunks \
         vector_store vector_store_bge_m3; do
  docker exec -i insurance-ai-postgres psql -U insurance_ai -d insurance_ai \
    -c "\copy $t FROM STDIN WITH (FORMAT csv, HEADER true)" < backups/fase34-bench/$t.csv
done
```

Validado: ese mismo volcado se restauró con recuentos exactos en una base aislada. Lo que **no**
se ha probado es la restauración sobre la base principal tras un borrado real, porque eso exigiría
hacer el borrado — y no está autorizado.

---

## 6. La causa raíz, que es lo que importa para que no vuelva

Nada de lo anterior sirve si el benchmark vuelve a ensuciar el corpus.
`run_benchmark.py::ingestion_benchmark()` apuntaba fijo a la topología `waf`, es decir a la pila de
producción. Ahora:

- usa por defecto una topología **aislada**;
- **se niega** a ejecutarse contra `waf` salvo que se le dé
  `INSURANCE_AI_BENCH_ALLOW_MAIN_CORPUS=yes-i-accept-corpus-growth`, cuyo nombre está elegido para
  que nadie lo ponga por descuido.

Medir la ingesta es legítimo. Dejar los residuos de la medición en el corpus que consulta un
usuario es el defecto.

---

## 7. Recomendación

Autorizar el borrado físico de los 7 documentos. Razones:

1. Su procedencia está confirmada por tres señales independientes, no por el nombre.
2. No aportan valor documental: duplican contenido que ya está en el corpus.
3. No dejan auditoría huérfana, comprobado.
4. El respaldo está verificado y su restauración validada en una base aislada.
5. La exclusión lógica mitiga el síntoma, pero mantiene un 18,46 % del corpus y de los índices
   ocupado por datos muertos, y obliga a que cada consulta de recuperación evalúe un `NOT EXISTS`
   extra para siempre.

Si prefieres no borrar, la exclusión lógica ya protege al usuario y puede quedarse
indefinidamente: es la razón por la que se implementó primero y no se esperó a esta decisión.
