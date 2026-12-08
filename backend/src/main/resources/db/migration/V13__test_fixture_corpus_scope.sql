-- FASE 36 (bloque 3): aísla LÓGICAMENTE del retrieval funcional los once documentos que
-- entraron en el corpus principal durante ejecuciones de prueba, sin borrar ni un byte.
--
-- EL PROBLEMA, MEDIDO. El corpus principal tiene 37 documentos: 26 curados y 11 que llegaron
-- desde pruebas E2E y de fases anteriores. Los once compiten en el ranking contra los curados, y
-- eso no es teórico: en la batería anti-sobreajuste de la FASE 35, la pregunta «¿Me cubre el
-- seguro la rotura de una tubería en el baño de casa?» se respondió como DOCUMENT_GROUNDED y
-- entre sus ocho citas estaba `Home Premium Policy`, un documento de prueba de seguro de HOGAR.
-- El corpus funcional es de automóvil; un documento de hogar no debería poder respaldar nunca una
-- respuesta de este asistente.
--
-- CÓMO SE IDENTIFICAN, Y POR QUÉ NO POR EL IDIOMA. El enunciado lo prohíbe expresamente: «No
-- determines que son documentos de prueba exclusivamente por el idioma.» Y con razón: sería
-- frágil y además circular. El criterio usado es la PROCEDENCIA, comprobada con dos señales
-- independientes que coinciden exactamente en los mismos once documentos:
--
--   1. `source` NO pertenece a los 26 PDF del corpus curado (`test-data/insurance/**`).
--      Comprobado con `comm -23` entre las fuentes de la base y los ficheros en disco: once
--      fuentes sin respaldo en el corpus curado, ni una más, ni una menos.
--   2. Todos tienen EXACTAMENTE 1 chunk. Los 26 curados tienen entre 42 y 156. Un PDF de una
--      sola página es un fixture de prueba, no documentación contractual.
--
-- Contraejemplo que descarta un criterio más cómodo: `Cobertura Robo` tiene `product`, `country` y
-- `language` a NULL, igual que varios fixtures, pero tiene **55 chunks** y su `source`
-- (`cobertura-robo.pdf`) SÍ está en el corpus curado. Filtrar por metadatos ausentes lo habría
-- aislado por error. Por eso el criterio es la procedencia del fichero, no la forma de los
-- metadatos.
--
-- POR QUÉ UNA TABLA NUEVA Y NO `excluded_document_versions`. Son dos decisiones distintas y
-- mezclarlas perdería información. Aquella tabla significa «esto es basura sintética que nunca
-- debió estar aquí»; ésta significa «esto es un fixture legítimo de pruebas que no pertenece al
-- corpus funcional». Los documentos de prueba DEBEN seguir disponibles para las pruebas que los
-- necesitan, y el enunciado lo exige: «Los documentos de prueba deben permanecer disponibles para
-- las pruebas que realmente los necesitan.» Un `scope` nombrado permite incluirlos
-- explícitamente; una lista de «excluidos» no.
--
-- ADITIVA Y REVERSIBLE. Crea una tabla y mete once filas. No hay UPDATE sobre `documents`, ni
-- sobre `document_chunks`, ni sobre ninguna tabla vectorial. Volver atrás es
-- `DELETE FROM document_corpus_scope;` y el retrieval se comporta exactamente como antes.

CREATE TABLE IF NOT EXISTS public.document_corpus_scope (
    document_version_id uuid PRIMARY KEY,
    document_id         uuid        NOT NULL,
    document_name       text        NOT NULL,
    source              text        NOT NULL,
    -- 'FUNCTIONAL'   : corpus documental del producto; participa en el retrieval funcional.
    -- 'TEST_FIXTURE' : material de pruebas; sólo participa si se pide explícitamente.
    scope               varchar(32) NOT NULL,
    reason              text        NOT NULL,
    recorded_at         timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT document_corpus_scope_scope_check
        CHECK (scope IN ('FUNCTIONAL', 'TEST_FIXTURE'))
);

COMMENT ON TABLE public.document_corpus_scope IS
    'FASE 36: ámbito de cada versión documental. Sólo se registran las que NO son FUNCTIONAL; '
    'la ausencia de fila significa corpus funcional. Aditiva y reversible: no borra datos.';

-- Las once fuentes de prueba, enumeradas de forma explícita y auditable. Se listan los ficheros
-- de PRUEBA (11) y no los curados (26) porque es la lista corta y porque es exactamente el
-- resultado del contraste de procedencia descrito arriba. Si alguno de estos nombres fuese
-- además el de un documento curado legítimo, la condición de un solo chunk lo protegería.
INSERT INTO public.document_corpus_scope
    (document_version_id, document_id, document_name, source, scope, reason)
SELECT v.id,
       d.id,
       d.name,
       d.source,
       'TEST_FIXTURE',
       'FASE 36 bloque 3: procedencia de prueba (source fuera del corpus curado de 26 PDF) '
           || 'y un unico chunk. No participa en el retrieval funcional.'
FROM public.documents d
JOIN public.document_versions v ON v.document_id = d.id
WHERE d.source IN (
        'claims-procedure-fase6.pdf',
        'claims.pdf',
        'e2e_claims.pdf',
        'e2e_kafkadown_probe.pdf',
        'e2e_policy.pdf',
        'e2e_test_policy.pdf',
        'exclusions.pdf',
        'fire-safety-fase6.pdf',
        'home-policy.pdf',
        'home-premium-fase6.pdf',
        'travel.pdf')
  -- Salvaguarda: un documento con documentación real (muchos chunks) no se aisla aunque su
  -- nombre de fichero coincida. Los once fixtures tienen exactamente uno.
  AND (SELECT count(*) FROM public.document_chunks c WHERE c.document_version_id = v.id) <= 2
ON CONFLICT (document_version_id) DO NOTHING;

CREATE INDEX IF NOT EXISTS idx_document_corpus_scope_scope
    ON public.document_corpus_scope (scope);
