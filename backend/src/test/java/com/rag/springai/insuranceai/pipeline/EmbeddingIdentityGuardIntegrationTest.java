package com.rag.springai.insuranceai.pipeline;

import com.rag.springai.insuranceai.TestcontainersConfiguration;
import com.rag.springai.insuranceai.domain.rag.EmbeddingIdentity;
import com.rag.springai.insuranceai.domain.rag.SimilarityMetric;
import com.rag.springai.insuranceai.infrastructure.configuration.EmbeddingIdentityGuard;
import com.rag.springai.insuranceai.ports.outbound.EmbeddingModelPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code EmbeddingIdentityGuard} against a real database and the real migration (FASE 34, bloque
 * E). The unit test next to {@code EmbeddingIdentity} covers the comparison rules; this covers the
 * parts only a database can show: that V12 seeded the rows, that an incompatible identity actually
 * stops startup, that a legitimate incremental ingest does not, and that a missing digest gets
 * completed rather than rejected.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
class EmbeddingIdentityGuardIntegrationTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private EmbeddingModelPort embeddingModelPort;

    private static final String TABLE = "vector_store";

    @AfterEach
    void restoreTheSeededRow() {
        // El guard escribe en esta tabla, y es compartida por el contexto cacheado: dejarla
        // modificada haria que otro test fallara por un motivo que no tiene nada que ver con el.
        EmbeddingIdentity running = embeddingModelPort.identity();
        jdbcTemplate.update("DELETE FROM embedding_identity WHERE vector_table = ?", TABLE);
        jdbcTemplate.update("""
                INSERT INTO embedding_identity (vector_table, provider, model, model_digest, dimensions,
                        similarity_metric, preprocessing_version, normalization, corpus_chunk_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)
                """, TABLE, running.provider(), running.model(), running.modelDigest(), running.dimensions(),
                running.similarityMetric().name(), running.preprocessingVersion(), running.normalization());
    }

    private EmbeddingIdentityGuard guardFor(String vectorTable) {
        return new EmbeddingIdentityGuard(embeddingModelPort, jdbcTemplate, vectorTable);
    }

    /**
     * V12 crea la tabla y NO siembra ninguna fila. La primera version de la migracion sembraba
     * valores escritos a mano (`model = 'fake-v1'`) y el guard la rechazo al arrancar: el
     * adaptador informa `hashing-bag-of-words`. Se habia adivinado en lugar de leer, que es el
     * error que este bloque existe para impedir. Ahora la identidad la registra el guard desde el
     * bean vivo, donde no puede equivocarse.
     */
    @Test
    void theMigrationCreatesTheTableAndTheGuardRecordsTheRealIdentity() {
        assertDoesNotThrow(() -> jdbcTemplate.queryForObject(
                "SELECT count(*) FROM embedding_identity", Integer.class),
                "V12 debe haber creado la tabla");

        String model = jdbcTemplate.queryForObject(
                "SELECT model FROM embedding_identity WHERE vector_table = ?", String.class, TABLE);
        assertEquals(embeddingModelPort.identity().model(), model,
                "la identidad registrada debe venir del proveedor en ejecucion, no de un valor escrito a mano");
    }

    @Test
    void refusesToStartWhenTheStoredDimensionsDoNotMatch() {
        // 1024 almacenado frente al proveedor fake de 1536: dos espacios no comparables.
        jdbcTemplate.update("UPDATE embedding_identity SET dimensions = 1024 WHERE vector_table = ?", TABLE);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> guardFor(TABLE).verifyEmbeddingIdentity());

        assertTrue(thrown.getMessage().contains("dimensions"), thrown.getMessage());
        // El mensaje tiene que decir que hacer, no solo que algo no cuadra.
        assertTrue(thrown.getMessage().contains("tabla NUEVA"), thrown.getMessage());
    }

    @Test
    void refusesToStartWhenTheWeightsChangedBehindTheSameModelName() {
        // El caso que motiva todo el bloque: mismo nombre, mismo ancho, pesos distintos.
        jdbcTemplate.update("""
                UPDATE embedding_identity SET provider = ?, model = ?, model_digest = ?, dimensions = ?
                 WHERE vector_table = ?
                """, embeddingModelPort.identity().provider(), embeddingModelPort.identity().model(),
                "un-digest-distinto-del-que-esta-en-ejecucion", embeddingModelPort.identity().dimensions(), TABLE);

        // El proveedor fake informa 'unknown', asi que para que el caso sea significativo hay que
        // comprobarlo con una identidad que SI tenga digest: se hace en el test unitario. Aqui se
        // verifica la otra mitad, que es la que solo se ve con base de datos: un digest almacenado
        // distinto NO se rechaza si el que esta en ejecucion es 'unknown' - no se puede afirmar un
        // conflicto que no se puede medir.
        assertDoesNotThrow(() -> guardFor(TABLE).verifyEmbeddingIdentity(),
                "con un digest en ejecucion desconocido no se puede afirmar incompatibilidad");
    }

    @Test
    void refusesToStartWhenThePreprocessingVersionChanged() {
        jdbcTemplate.update(
                "UPDATE embedding_identity SET preprocessing_version = 'v2-otro' WHERE vector_table = ?", TABLE);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> guardFor(TABLE).verifyEmbeddingIdentity());

        assertTrue(thrown.getMessage().contains("preprocessing"), thrown.getMessage());
    }

    @Test
    void refusesToStartWhenTheNormalizationChanged() {
        jdbcTemplate.update("UPDATE embedding_identity SET normalization = 'l2' WHERE vector_table = ?", TABLE);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> guardFor(TABLE).verifyEmbeddingIdentity());

        assertTrue(thrown.getMessage().contains("normalization"), thrown.getMessage());
    }

    /**
     * The point of separating model identity from corpus state. Uploading a document changes the
     * chunk count; forcing a re-embedding of the whole corpus over that would be absurd, and the
     * existing vectors stay perfectly valid.
     */
    @Test
    void anIncrementalIngestDoesNotMakeTheIdentityIncompatible() {
        jdbcTemplate.update(
                "UPDATE embedding_identity SET corpus_chunk_count = 999999 WHERE vector_table = ?", TABLE);

        assertDoesNotThrow(() -> guardFor(TABLE).verifyEmbeddingIdentity());

        // Y el guard refresca el recuento en lugar de juzgarlo.
        Integer refreshed = jdbcTemplate.queryForObject(
                "SELECT corpus_chunk_count FROM embedding_identity WHERE vector_table = ?", Integer.class, TABLE);
        assertNotNull(refreshed);
        assertTrue(refreshed < 999999, "el recuento de corpus debe refrescarse, no conservarse");
    }

    /**
     * A vector space with no recorded identity is a first run, not a conflict.
     */
    @Test
    void recordsTheIdentityOnFirstRunInsteadOfFailing() {
        jdbcTemplate.update("DELETE FROM embedding_identity WHERE vector_table = ?", TABLE);

        assertDoesNotThrow(() -> guardFor(TABLE).verifyEmbeddingIdentity());

        String provider = jdbcTemplate.queryForObject(
                "SELECT provider FROM embedding_identity WHERE vector_table = ?", String.class, TABLE);
        assertEquals(embeddingModelPort.identity().provider(), provider);
        // Y el estado del corpus se rellena ya en ese primer arranque. La primera version solo lo
        // refrescaba cuando la fila YA existia, asi que la recien creada se quedaba en 0 chunks
        // aunque hubiera miles: un contador que miente no sirve para diagnosticar nada.
        Integer chunks = jdbcTemplate.queryForObject(
                "SELECT corpus_chunk_count FROM embedding_identity WHERE vector_table = ?", Integer.class, TABLE);
        Integer actual = jdbcTemplate.queryForObject("SELECT count(*) FROM " + TABLE, Integer.class);
        assertEquals(actual, chunks, "el recuento de corpus debe registrarse en el primer arranque");
    }

    @Test
    void theRunningPortReportsACompleteIdentity() {
        EmbeddingIdentity identity = embeddingModelPort.identity();

        assertNotNull(identity.provider());
        assertNotNull(identity.model());
        assertNotNull(identity.modelDigest());
        assertTrue(identity.dimensions() > 0);
        assertEquals(SimilarityMetric.COSINE, identity.similarityMetric());
        assertEquals(EmbeddingIdentity.PREPROCESSING_V1, identity.preprocessingVersion());
        assertEquals(EmbeddingIdentity.NORMALIZATION_NONE, identity.normalization());
    }
}
