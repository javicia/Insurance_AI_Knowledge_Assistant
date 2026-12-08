package com.rag.springai.insuranceai.adapters.shared.persistence;

import com.rag.springai.insuranceai.DatabaseCleanupExtension;
import com.rag.springai.insuranceai.TestcontainersConfiguration;
import com.rag.springai.insuranceai.adapters.outbound.lexicalsearch.PostgresLexicalSearchAdapter;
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
import com.rag.springai.insuranceai.domain.rag.LexicalSearchResult;
import com.rag.springai.insuranceai.domain.rag.RetrievalFilter;
import com.rag.springai.insuranceai.domain.rag.SimilarityMetric;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Logical isolation of test-fixture documents from functional retrieval (FASE 36, bloque 3).
 *
 * <p><b>The defect this closes.</b> Eleven of the 37 documents in the main corpus arrived from E2E
 * and earlier-phase test runs, and they competed in the ranking against the 26 curated ones. In
 * the FASE 35 anti-overfitting battery the question <em>"¿Me cubre el seguro la rotura de una
 * tubería en el baño de casa?"</em> answered {@code DOCUMENT_GROUNDED} citing
 * {@code Home Premium Policy}, a HOME insurance fixture. The functional corpus is motor
 * insurance.
 *
 * <p><b>Why both branches are asserted.</b> {@code RetrievalFilterSql}'s own Javadoc states the
 * invariant: the semantic and lexical branches fuse candidates by chunk id, so a filter applied to
 * only one of them would make RRF combine two differently-filtered corpora. Testing one branch
 * would leave exactly that bug possible, so both are exercised against the same marked data.
 *
 * <p>Nothing is deleted: the fixture is marked in {@code document_corpus_scope} and remains
 * retrievable when a deployment asks for it, which is what makes the isolation reversible.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
@ExtendWith(DatabaseCleanupExtension.class)
class TestFixtureCorpusIsolationIntegrationTest {

    private static final int DIMENSIONS = 1536;

    @Autowired
    private PostgresLexicalSearchAdapter lexicalAdapter;

    @Autowired
    private PgVectorStoreAdapter vectorStoreAdapter;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final EmbeddingModelDescriptor descriptor = new EmbeddingModelDescriptor("openai",
            "text-embedding-3-small", null, DIMENSIONS, SimilarityMetric.COSINE);

    private EmbeddingVector zeroVector() {
        List<Float> values = new ArrayList<>(DIMENSIONS);
        for (int i = 0; i < DIMENSIONS; i++) {
            values.add(0f);
        }
        return new EmbeddingVector(values);
    }

    /** Indexes a chunk through the real write path so {@code content_tsv} is populated as in production. */
    private DocumentChunk index(String content) {
        DocumentChunk chunk = DocumentChunk.create(DocumentId.generate(), DocumentVersionId.generate(),
                new ChunkIndex(0), new ChunkContent(content), ChunkMetadata.empty());
        vectorStoreAdapter.index(chunk, zeroVector(), descriptor, DocumentType.POLICY,
                DocumentClassification.INTERNAL);
        return chunk;
    }

    private void markAsTestFixture(DocumentChunk chunk, String name) {
        jdbcTemplate.update("""
                INSERT INTO document_corpus_scope
                    (document_version_id, document_id, document_name, source, scope, reason)
                VALUES (?, ?, ?, ?, 'TEST_FIXTURE', 'prueba de aislamiento')
                ON CONFLICT (document_version_id) DO NOTHING""",
                chunk.documentVersionId().value(), chunk.documentId().value(), name, name + ".pdf");
    }

    @Test
    void theLexicalBranchDoesNotReturnAChunkMarkedAsATestFixture() {
        DocumentChunk fixture = index("Water damage from a burst pipe in the bathroom is covered.");
        markAsTestFixture(fixture, "Home Premium Policy");

        List<LexicalSearchResult> results =
                lexicalAdapter.search("burst pipe bathroom water damage", 8, RetrievalFilter.none());

        assertTrue(results.isEmpty(),
                "un fixture de prueba no puede respaldar una respuesta funcional: " + results.size());
    }

    /**
     * The semantic branch must filter identically. A zero vector matches everything at the same
     * distance, which is precisely the harshest case: if the scope filter were missing here, the
     * fixture would come back.
     */
    @Test
    void theSemanticBranchDoesNotReturnAChunkMarkedAsATestFixture() {
        DocumentChunk fixture = index("Lost luggage on a flight is indemnified up to 1.200 EUR.");
        markAsTestFixture(fixture, "Travel Insurance Policy");

        var results = vectorStoreAdapter.search(zeroVector(), 8, 0.0, RetrievalFilter.none());

        assertTrue(results.isEmpty(),
                "la rama semantica debe aplicar el mismo filtro que la lexica: " + results.size());
    }

    /** Marking one document must not hide the rest of the corpus. */
    @Test
    void aFunctionalDocumentIsStillRetrievedWhenAnotherIsMarked() {
        DocumentChunk fixture = index("Home insurance covers burst pipes.");
        markAsTestFixture(fixture, "Home Insurance Policy");
        DocumentChunk functional = index("La garantia de lunas cubre la rotura del parabrisas.");

        List<LexicalSearchResult> results =
                lexicalAdapter.search("rotura del parabrisas lunas", 8, RetrievalFilter.none());

        assertEquals(1, results.size(), "el documento funcional debe seguir recuperandose");
        assertEquals(functional.id(), results.get(0).chunkId());
    }

    /**
     * The isolation marks, it does not delete. A row in {@code document_corpus_scope} must leave
     * the chunk, its vector and its document untouched - that is what makes this reversible and
     * what distinguishes it from the authorized deletion of the Bench documents.
     */
    @Test
    void theChunkAndItsVectorSurviveTheIsolation() {
        DocumentChunk fixture = index("Travel insurance covers lost luggage.");
        markAsTestFixture(fixture, "Travel Insurance Policy");

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM vector_store WHERE id = ?", Integer.class,
                fixture.id().value());

        assertEquals(1, rows, "el aislamiento no debe borrar el chunk ni su vector");
    }

    /**
     * Removing the marker restores the previous behaviour exactly. Asserted because "reversible"
     * is a claim about data, and a claim about data is worth exactly as much as its test.
     */
    @Test
    void removingTheMarkerRestoresTheChunkToFunctionalRetrieval() {
        DocumentChunk fixture = index("Water damage from a burst pipe is covered.");
        markAsTestFixture(fixture, "Home Premium Policy");
        assertTrue(lexicalAdapter.search("burst pipe water damage", 8, RetrievalFilter.none()).isEmpty());

        jdbcTemplate.update("DELETE FROM document_corpus_scope WHERE document_version_id = ?",
                fixture.documentVersionId().value());

        List<LexicalSearchResult> afterRollback =
                lexicalAdapter.search("burst pipe water damage", 8, RetrievalFilter.none());
        assertEquals(1, afterRollback.size(), "quitar la marca debe restaurar el comportamiento anterior");
    }
}
