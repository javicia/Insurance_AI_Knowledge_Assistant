-- FASE 34 (bloque E): identidad inmutable de los embeddings, por tabla de vectores.
--
-- EL PROBLEMA. `EmbeddingModelDescriptor` ya evitaba el error grosero -consultar vectores de 1.024
-- dimensiones contra una tabla de 1.536-, pero no el sutil: el MISMO nombre de modelo y el MISMO
-- ancho con pesos distintos. `bge-m3:latest` es una etiqueta mutable; un `ollama pull` puede
-- sustituir los pesos sin cambiar nada de lo que el descriptor registraba. A partir de ese momento
-- cada vector nuevo viviria en un espacio distinto afirmando vivir en el antiguo, no fallaria nada,
-- y la recuperacion simplemente empeoraria sin explicacion.
--
-- Esta tabla guarda lo que de verdad identifica al productor (digest de los pesos, preprocesado y
-- normalizacion, ademas de proveedor/modelo/dimensiones/metrica) y, por separado, el estado del
-- CORPUS. La separacion es deliberada: una ingesta incremental legitima cambia el corpus y no debe
-- confundirse con un cambio de modelo ni obligar a recalcular nada.
--
-- Una fila por tabla de vectores, porque el proyecto mantiene dos espacios a la vez
-- (`vector_store` con los de 1.536 dimensiones del proveedor fake, `vector_store_bge_m3` con los
-- 1.024 de bge-m3) y cada uno tiene su propia identidad.
--
-- ADITIVA. No toca V10 ni V11, no modifica ningun vector y no borra nada.

CREATE TABLE IF NOT EXISTS public.embedding_identity (
    vector_table          text PRIMARY KEY,
    provider              text        NOT NULL,
    model                 text        NOT NULL,
    -- Hash de contenido de los pesos. 'unknown' cuando el proveedor no puede informarlo (el
    -- adaptador fake, que no tiene pesos) o cuando la fila se escribio antes de que existiera
    -- este mecanismo: eso es "no verificable", que no es lo mismo que "incompatible".
    model_digest          text        NOT NULL,
    dimensions            integer     NOT NULL CHECK (dimensions > 0),
    similarity_metric     text        NOT NULL,
    -- Como se prepara el texto antes de embeberlo. Cambiar el troceado, los espacios o anadir un
    -- prefijo de instruccion cambia los vectores sin cambiar el modelo.
    preprocessing_version text        NOT NULL,
    -- Si el productor normaliza L2 su salida. Coseno sobre vectores normalizados y sin normalizar
    -- son medidas distintas, y mezclarlas distorsiona todas las puntuaciones en silencio.
    normalization         text        NOT NULL,
    recorded_at           timestamptz NOT NULL DEFAULT now(),
    -- Estado del CORPUS, informativo y actualizable. No forma parte de la comprobacion de
    -- compatibilidad: si lo fuera, subir un documento mas haria fallar el arranque.
    corpus_chunk_count    integer     NOT NULL DEFAULT 0,
    corpus_checked_at     timestamptz NOT NULL DEFAULT now()
);

COMMENT ON TABLE public.embedding_identity IS
    'FASE 34 (bloque E): identidad del productor de cada espacio vectorial. EmbeddingIdentityGuard '
    'la compara al arrancar con la identidad efectiva y se niega a arrancar si son incompatibles. '
    'Las columnas corpus_* son informativas y NO entran en esa comprobacion.';

-- NO SE SIEMBRA NINGUNA FILA, y esto es una correccion deliberada.
--
-- La primera version de esta migracion insertaba la identidad de los dos espacios con valores
-- escritos a mano: provider 'fake', model 'fake-v1'. El guard la rechazo al arrancar, y tenia
-- razon: el adaptador fake informa en realidad `hashing-bag-of-words`, no `fake-v1`. Habia
-- adivinado el valor en lugar de leerlo, que es exactamente el error que este bloque existe para
-- impedir -afirmar una identidad que no se ha medido-.
--
-- `EmbeddingIdentityGuard` registra la identidad EFECTIVA del proveedor en ejecucion la primera vez
-- que arranca contra un espacio sin fila. Eso no puede equivocarse, porque la lee del bean vivo.
--
-- Consecuencia asumida: los vectores que ya existen quedan asociados a la identidad del proveedor
-- que este configurado en ese primer arranque, no necesariamente a la del que los escribio
-- historicamente (`vector_store` contiene embeddings fake antiguos). No hay forma honesta de
-- recuperar ese dato a posteriori; lo que SI queda garantizado desde ese momento es que cualquier
-- cambio POSTERIOR de modelo, pesos, dimensiones, preprocesado o normalizacion se detecta.
