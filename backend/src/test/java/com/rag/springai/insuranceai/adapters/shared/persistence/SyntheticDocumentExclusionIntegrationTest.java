package com.rag.springai.insuranceai.adapters.shared.persistence;

import com.rag.springai.insuranceai.TestcontainersConfiguration;
import com.rag.springai.insuranceai.adapters.outbound.vectorstore.PgVectorStoreAdapter;
import com.rag.springai.insuranceai.domain.document.ChunkContent;
import com.rag.springai.insuranceai.domain.document.ChunkIndex;
import com.rag.springai.insuranceai.domain.document.ChunkMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentChunk;
import com.rag.springai.insuranceai.domain.document.DocumentClassification;
import com.rag.springai.insuranceai.domain.document.DocumentId;
import com.rag.springai.insuranceai.domain.document.DocumentType;
import com.rag.springai.insuranceai.domain.document.DocumentVersionId;
import com.rag.springai.insuranceai.domain.rag.EmbeddingModelDescriptor;
import com.rag.springai.insuranceai.domain.rag.EmbeddingVector;
import com.rag.springai.insuranceai.domain.rag.RetrievalFilter;
import com.rag.springai.insuranceai.domain.rag.RetrievedChunk;
import com.rag.springai.insuranceai.domain.rag.SimilarityMetric;
import com.rag.springai.insuranceai.ports.outbound.LexicalSearchPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FASE 34 (F33-008): a document version listed in {@code excluded_document_versions} must not be
 * retrievable by <b>either</b> branch, and everything else must still be.
 *
 * <p>Why both branches are asserted in one test rather than two: hybrid fusion combines the
 * semantic and lexical candidate sets, so excluding in only one of them would produce a system
 * that cites synthetic text through whichever branch was forgotten. {@link RetrievalFilterSql}'s
 * own Javadoc warns about exactly this, and the only way to keep that promise honest is to check
 * the two together.
 *
 * <p>The real corpus had 376 such chunks taking 22,8 % of all citation slots and pushing the
 * expected document out of the top-8 in 30 of 255 evaluation cases.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(com.rag.springai.insuranceai.DatabaseCleanupExtension.class)
class SyntheticDocumentExclusionIntegrationTest {

    private static final int DIMENSIONS = 1536;

    @Autowired
    private PgVectorStoreAdapter vectorStore;

    @Autowired
    private LexicalSearchPort lexicalSearch;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final EmbeddingModelDescriptor descriptor = new EmbeddingModelDescriptor("fake", "fake-v1", null,
            DIMENSIONS, SimilarityMetric.COSINE);

    private final List<UUID> excluded = new ArrayList<>();

    @AfterEach
    void removeExclusions() {
        // DatabaseCleanupExtension truncates the vector tables but not this one: it holds a
        // deliberate operational decision, not test data, so leaving rows behind would silently
        // change what later tests can retrieve.
        for (UUID id : excluded) {
            jdbcTemplate.update("DELETE FROM excluded_document_versions WHERE document_version_id = ?", id);
        }
        excluded.clear();
    }

    private EmbeddingVector vector(float first, float second) {
        List<Float> values = new ArrayList<>(DIMENSIONS);
        values.add(first);
        values.add(second);
        while (values.size() < DIMENSIONS) {
            values.add(0f);
        }
        return new EmbeddingVector(values);
    }

    private DocumentVersionId index(String content, EmbeddingVector embedding) {
        DocumentVersionId versionId = DocumentVersionId.generate();
        DocumentChunk chunk = DocumentChunk.create(DocumentId.generate(), versionId, new ChunkIndex(0),
                new ChunkContent(content), ChunkMetadata.empty());
        vectorStore.index(chunk, embedding, descriptor, DocumentType.POLICY, DocumentClassification.INTERNAL);
        return versionId;
    }

    private void exclude(DocumentVersionId versionId) {
        jdbcTemplate.update("""
                INSERT INTO excluded_document_versions
                    (document_version_id, document_id, document_name, reason)
                VALUES (?, ?, ?, ?)
                """, versionId.value(), UUID.randomUUID(), "Bench poliza-general-auto", "test");
        excluded.add(versionId.value());
    }

    @Test
    void anExcludedVersionIsInvisibleToTheSemanticBranchWhileTheLegitimateOneRemains() {
        DocumentVersionId synthetic = index("La franquicia de lunas es de 150 euros", vector(1f, 0f));
        DocumentVersionId legitimate = index("La franquicia de lunas es de 150 euros", vector(1f, 0f));
        exclude(synthetic);

        List<RetrievedChunk> results = vectorStore.search(vector(1f, 0f), 8, 0.5, RetrievalFilter.none());

        assertEquals(1, results.size(), "el duplicado sintetico seguia siendo recuperable");
        assertEquals(legitimate.value(), results.get(0).documentVersionId().value());
    }

    @Test
    void anExcludedVersionIsInvisibleToTheLexicalBranchToo() {
        // Identical content on purpose: this is what the real contamination looked like, and it is
        // why excluding in only one branch would still surface synthetic text through the other.
        DocumentVersionId synthetic = index("La cobertura de lunas cubre la rotura del parabrisas",
                vector(0f, 1f));
        DocumentVersionId legitimate = index("La cobertura de lunas cubre la rotura del parabrisas",
                vector(0f, 1f));
        exclude(synthetic);

        var results = lexicalSearch.search("cobertura de lunas parabrisas", 8, RetrievalFilter.none());

        assertFalse(results.isEmpty(), "la rama lexica no devolvio nada: el caso no probaria nada");
        assertTrue(results.stream().noneMatch(r -> r.documentVersionId().value().equals(synthetic.value())),
                "el duplicado sintetico aparecio en la rama lexica");
        assertTrue(results.stream().anyMatch(r -> r.documentVersionId().value().equals(legitimate.value())),
                "se perdio el documento legitimo");
    }

    /**
     * The exclusion must cost nothing when the table is empty - which is the normal state of a
     * deployment that never ran the ingestion benchmark against its corpus, and the state the
     * rollback returns to.
     */
    @Test
    void anEmptyExclusionTableChangesNothing() {
        DocumentVersionId first = index("Asistencia en carretera desde el kilometro cero", vector(1f, 0f));
        DocumentVersionId second = index("Asistencia en carretera con grua incluida", vector(1f, 0f));

        List<RetrievedChunk> results = vectorStore.search(vector(1f, 0f), 8, 0.5, RetrievalFilter.none());

        assertEquals(2, results.size());
        List<UUID> found = results.stream().map(r -> r.documentVersionId().value()).toList();
        assertTrue(found.containsAll(List.of(first.value(), second.value())));
    }

    /**
     * Exclusion is additive to the caller's own filter, not a replacement for it: a
     * {@link RetrievalFilter} that names a document must still work, and must still not see
     * excluded versions.
     */
    @Test
    void exclusionComposesWithAnExplicitRetrievalFilter() {
        DocumentVersionId synthetic = index("Terceros ampliado con lunas", vector(1f, 0f));
        exclude(synthetic);

        List<RetrievedChunk> results = vectorStore.search(vector(1f, 0f), 8, 0.5,
                new RetrievalFilter(null, synthetic, null, null, null, null));

        assertTrue(results.isEmpty(), "un filtro explicito no debe poder resucitar una version excluida");
    }
}
