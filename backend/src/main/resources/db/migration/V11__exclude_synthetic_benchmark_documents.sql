-- FASE 34 (F33-008): excluye de la RECUPERACIÓN los documentos sintéticos que el benchmark de
-- ingesta dejó en el corpus de producción.
--
-- EL PROBLEMA, MEDIDO. `benchmarks/run_benchmark.py::ingestion_benchmark()` apuntaba fijo a la
-- topología `waf` y subía cinco PDF generados por ejecución que nada eliminaba después. Estado de
-- la base principal:
--
--     7 de 44 documentos son sintéticos
--     376 de 2.037 chunks (18,46 %) provienen de ellos, en LAS DOS tablas de vectores
--
-- Y el daño no es teórico. En la ejecución de 255 casos de la FASE 34, medido sobre el CSV por
-- caso: el 22,8 % de todos los huecos de cita los ocupaban documentos sintéticos, el 76,7 % de las
-- respuestas fundamentadas incluía al menos uno, y en 30 casos el documento esperado NO entraba en
-- el top-8 mientras sí entraban duplicados. Eso explica por sí solo la caída de MRR (0,5022 →
-- 0,4491) y Recall@8 (0,8105 → 0,7386) frente a la FASE 32, que se midió contra la base aislada,
-- sin contaminar.
--
-- POR QUÉ UNA TABLA Y NO UN FILTRO POR NOMBRE. El enunciado advierte: «No supongas que todos los
-- documentos cuyo nombre empieza por Bench son eliminables. Confirma su procedencia.» Filtrar por
-- el prefijo del nombre sería frágil -un documento legítimo podría llamarse así- y además no
-- quedaría registro de POR QUÉ se excluyó cada uno. Esta tabla guarda la decisión y su motivo, y
-- se puebla con la señal más fuerte que existe: el marcador único que el propio script inyecta en
-- el texto de cada PDF que genera. El nombre solo se usa para informar, nunca para decidir.
--
-- POR QUÉ NO SE TOCA NINGÚN DATO. No se hace UPDATE sobre `vector_store` ni sobre
-- `vector_store_bge_m3` (el proyecto lo prohíbe expresamente y además es lo que hace posible el
-- rollback), ni DELETE sobre `documents`. Esta migración es puramente ADITIVA: crea una tabla y
-- mete 7 filas. Volver atrás es `DELETE FROM excluded_document_versions;` y la recuperación se
-- comporta exactamente como antes.
--
-- RELACIÓN CON LA LIMPIEZA FÍSICA. Esto NO borra nada. La eliminación física está planificada y
-- pendiente de autorización explícita del propietario; ver
-- docs/operations/FASE_34_LIMPIEZA_BENCH_PLAN_ES.md. La exclusión lógica existe para que el
-- producto deje de citar basura sintética HOY, sin esperar a esa decisión.

CREATE TABLE IF NOT EXISTS public.excluded_document_versions (
    document_version_id uuid PRIMARY KEY,
    document_id         uuid        NOT NULL,
    document_name       text        NOT NULL,
    reason              text        NOT NULL,
    excluded_at         timestamptz NOT NULL DEFAULT now()
);

COMMENT ON TABLE public.excluded_document_versions IS
    'FASE 34 (F33-008): versiones de documento excluidas de la recuperacion RAG. No borra datos; '
    'RetrievalFilterSql anade un NOT EXISTS contra esta tabla en las dos ramas de recuperacion. '
    'Vaciarla restaura el comportamiento anterior.';

-- Identificación por PROCEDENCIA, no por nombre: el marcador que `run_benchmark.py` inyecta en
-- cada PDF que genera ("Identificador único de ejecución de benchmark: <epoch>-<stem>"). Se
-- comprueban las dos formas, con y sin acentos, porque la extracción del PDF no garantiza cuál
-- queda almacenada.
INSERT INTO public.excluded_document_versions (document_version_id, document_id, document_name, reason)
SELECT DISTINCT dv.id, dv.document_id, d.name,
       'FASE 34 (F33-008): documento sintetico de benchmark de ingesta, identificado por el '
       'marcador de ejecucion presente en su propio texto'
FROM public.document_versions dv
JOIN public.documents d ON d.id = dv.document_id
WHERE EXISTS (
    SELECT 1 FROM public.vector_store vs
    WHERE (vs.metadata ->> 'documentVersionId')::uuid = dv.id
      AND (vs.content ILIKE '%Identificador único de ejecución de benchmark%'
        OR vs.content ILIKE '%Identificador unico de ejecucion de benchmark%')
)
ON CONFLICT (document_version_id) DO NOTHING;

-- El índice que de verdad importa: la recuperación consulta esta tabla por `document_version_id`
-- en cada pregunta, y la clave primaria ya lo cubre. Se indexa además `document_id` porque el
-- plan de limpieza agrupa por documento.
CREATE INDEX IF NOT EXISTS excluded_document_versions_document_id_index
    ON public.excluded_document_versions (document_id);
