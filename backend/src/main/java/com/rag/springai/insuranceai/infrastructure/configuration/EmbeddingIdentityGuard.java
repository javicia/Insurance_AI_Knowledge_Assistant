package com.rag.springai.insuranceai.infrastructure.configuration;

import com.rag.springai.insuranceai.domain.rag.EmbeddingIdentity;
import com.rag.springai.insuranceai.ports.outbound.EmbeddingModelPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Refuses to start when the embedding identity that wrote the existing vectors is incompatible
 * with the one now running (FASE 34, bloque E).
 *
 * <p><b>The failure this prevents.</b> {@code bge-m3:latest} is a mutable tag. An
 * {@code ollama pull} can replace the weights behind it without changing the model name, the
 * dimension count, or anything else the system previously recorded. Every vector written after
 * that would live in a different space while claiming to live in the old one. Nothing would throw;
 * cosine similarity would still return numbers; retrieval would just get quietly, unaccountably
 * worse - and the only evidence would be a drop in a metric nobody could attribute.
 *
 * <p><b>What it refuses, and what it only warns about.</b> A different digest, dimension count,
 * metric, preprocessing version or normalization is a genuine incompatibility: the two sets of
 * vectors are not comparable, so it fails startup with every differing field named at once.
 * An {@code unknown} digest on either side is reported as a warning instead - the vectors in this
 * project predate the mechanism that records digests, and a safety feature that bricks every
 * pre-existing deployment is not a safety feature.
 *
 * <p><b>Why an incremental ingest does not trigger it.</b> Model identity and corpus state are
 * stored in the same row but only the model half is compared. Uploading a document changes
 * {@code corpus_chunk_count}, which this guard updates and never judges. Forcing a re-embedding of
 * 1.661 chunks because someone added one PDF would be absurd, and the existing vectors remain
 * perfectly valid.
 *
 * <p>Runs on {@link ApplicationReadyEvent} for the same reason as the other configuration guards:
 * it sees the fully resolved environment and cannot affect bean creation order.
 */
@Configuration(proxyBeanMethods = false)
public class EmbeddingIdentityGuard {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingIdentityGuard.class);

    private final EmbeddingModelPort embeddingModelPort;
    private final JdbcTemplate jdbcTemplate;
    private final String vectorTable;

    public EmbeddingIdentityGuard(EmbeddingModelPort embeddingModelPort, JdbcTemplate jdbcTemplate,
            @Value("${insurance-ai.rag.vector-table:vector_store}") String vectorTable) {
        this.embeddingModelPort = Objects.requireNonNull(embeddingModelPort, "embeddingModelPort must not be null");
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.vectorTable = Objects.requireNonNull(vectorTable, "vectorTable must not be null");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void verifyEmbeddingIdentity() {
        EmbeddingIdentity running = embeddingModelPort.identity();
        Optional<EmbeddingIdentity> stored = loadStored();

        if (stored.isEmpty()) {
            // First run against this vector space: record what produced it. Nothing to compare
            // against yet, and inventing a conflict would be wrong.
            insert(running);
            log.info("Embedding identity recorded for {}: {} {} ({}d, {}, preprocessing {})", vectorTable,
                    running.provider(), running.model(), running.dimensions(), running.normalization(),
                    running.preprocessingVersion());
            // Tambien en el primer arranque: la primera version solo lo hacia en la rama "ya
            // habia fila", asi que la identidad recien creada quedaba con corpus_chunk_count = 0
            // aunque hubiera 1.661 chunks. Un contador que miente no sirve para diagnosticar nada.
            refreshCorpusState();
            return;
        }

        List<String> incompatibilities = running.incompatibilitiesWith(stored.get());
        if (!incompatibilities.isEmpty()) {
            throw new IllegalStateException(("La identidad de embeddings de '%s' es INCOMPATIBLE con la que "
                    + "escribio los vectores existentes:\n  - %s\n"
                    + "Los vectores almacenados y los que se escribirian ahora NO son comparables, asi que "
                    + "consultarlos juntos daria resultados sin sentido en lugar de un error.\n"
                    + "Opciones: volver a la identidad anterior, o re-embeber el corpus en una tabla NUEVA "
                    + "(nunca sobreescribiendo la existente) y apuntar insurance-ai.rag.vector-table a ella.")
                    .formatted(vectorTable, String.join("\n  - ", incompatibilities)));
        }

        if (EmbeddingIdentity.UNKNOWN_DIGEST.equals(stored.get().modelDigest())
                && !EmbeddingIdentity.UNKNOWN_DIGEST.equals(running.modelDigest())) {
            // The stored row predates digest recording. Completing it now makes the NEXT weight
            // change detectable, which is the whole point; it is not a compatibility claim about
            // the vectors already written.
            jdbcTemplate.update("UPDATE embedding_identity SET model_digest = ? WHERE vector_table = ?",
                    running.modelDigest(), vectorTable);
            log.warn("Embedding identity for {} had no stored digest: the existing vectors cannot be verified "
                    + "against the running weights. Recording the current digest so a future change IS "
                    + "detectable.", vectorTable);
        }
        else if (EmbeddingIdentity.UNKNOWN_DIGEST.equals(running.modelDigest())) {
            log.warn("The running embedding provider reports no digest, so model drift on {} cannot be "
                    + "detected.", vectorTable);
        }
        else {
            log.info("Embedding identity verified for {}: digest matches the vectors already stored.",
                    vectorTable);
        }

        refreshCorpusState();
    }

    private Optional<EmbeddingIdentity> loadStored() {
        List<EmbeddingIdentity> rows = jdbcTemplate.query("""
                SELECT provider, model, model_digest, dimensions, similarity_metric,
                       preprocessing_version, normalization
                FROM embedding_identity WHERE vector_table = ?
                """, (rs, rowNum) -> new EmbeddingIdentity(rs.getString("provider"), rs.getString("model"),
                        rs.getString("model_digest"), rs.getInt("dimensions"),
                        com.rag.springai.insuranceai.domain.rag.SimilarityMetric
                                .valueOf(rs.getString("similarity_metric")),
                        rs.getString("preprocessing_version"), rs.getString("normalization")), vectorTable);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private void insert(EmbeddingIdentity identity) {
        jdbcTemplate.update("""
                INSERT INTO embedding_identity (vector_table, provider, model, model_digest, dimensions,
                        similarity_metric, preprocessing_version, normalization, corpus_chunk_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)
                ON CONFLICT (vector_table) DO NOTHING
                """, vectorTable, identity.provider(), identity.model(), identity.modelDigest(),
                identity.dimensions(), identity.similarityMetric().name(), identity.preprocessingVersion(),
                identity.normalization());
    }

    /**
     * Updates the corpus half of the row. Informative only - never compared, so a legitimate
     * ingest can never fail startup.
     */
    private void refreshCorpusState() {
        // The table name comes from an allow-list validated in the two retrieval adapters, so it
        // is not attacker-controlled; it still cannot be a bind parameter because it is an
        // identifier rather than a value.
        Integer chunks = jdbcTemplate.queryForObject("SELECT count(*) FROM " + vectorTable, Integer.class);
        jdbcTemplate.update("""
                UPDATE embedding_identity SET corpus_chunk_count = ?, corpus_checked_at = now()
                WHERE vector_table = ?
                """, chunks == null ? 0 : chunks, vectorTable);
        log.info("Corpus state for {}: {} chunks", vectorTable, chunks);
    }
}
