package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.domain.document.ChunkMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentChunkId;
import com.rag.springai.insuranceai.domain.document.DocumentId;
import com.rag.springai.insuranceai.domain.document.DocumentVersionId;
import com.rag.springai.insuranceai.domain.rag.EmbeddingVector;
import com.rag.springai.insuranceai.domain.rag.HybridRetrievalResult;
import com.rag.springai.insuranceai.domain.rag.LexicalSearchResult;
import com.rag.springai.insuranceai.domain.rag.RetrievalFilter;
import com.rag.springai.insuranceai.domain.rag.RetrievalOutcome;
import com.rag.springai.insuranceai.domain.rag.RetrievedChunk;
import com.rag.springai.insuranceai.domain.shared.exception.TransientProcessingException;
import com.rag.springai.insuranceai.ports.outbound.EmbeddingModelPort;
import com.rag.springai.insuranceai.ports.outbound.LexicalSearchPort;
import com.rag.springai.insuranceai.ports.outbound.RerankerPort;
import com.rag.springai.insuranceai.ports.outbound.VectorSearchPort;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests {@link HybridRetrievalService}'s own orchestration responsibility: fusing semantic and
 * lexical retrieval, degrading gracefully on partial failure, honoring reranking/query-expansion
 * toggles, and propagating the {@link RetrievalFilter} to both branches. Uses the real {@link
 * ScoreFusion}/{@link QueryExpander}/{@link ContextSelector} collaborators (cheap, deterministic,
 * no I/O) and mocks only the outbound ports.
 */
class HybridRetrievalServiceTest {

    private final EmbeddingModelPort embeddingModelPort = mock(EmbeddingModelPort.class);
    private final VectorSearchPort vectorSearchPort = mock(VectorSearchPort.class);
    private final LexicalSearchPort lexicalSearchPort = mock(LexicalSearchPort.class);
    private final RerankerPort rerankerPort = mock(RerankerPort.class);
    private final DocumentId documentId = DocumentId.generate();
    private final DocumentVersionId documentVersionId = DocumentVersionId.generate();

    private HybridRetrievalService serviceWith(boolean rerankingEnabled, boolean queryExpansionEnabled) {
        InsuranceAiProperties.Rag rag = new InsuranceAiProperties.Rag(
                new InsuranceAiProperties.Rag.Semantic(8, 0.75), new InsuranceAiProperties.Rag.Lexical(8, 0.0, 0.0),
                new InsuranceAiProperties.Rag.Hybrid(20, 8, 60.0),
                new InsuranceAiProperties.Rag.Reranking(rerankingEnabled),
                new InsuranceAiProperties.Rag.QueryExpansion(queryExpansionEnabled, 3),
                new InsuranceAiProperties.Rag.Context(6000),
                new InsuranceAiProperties.Rag.GeneralAiFallback(false, false, new java.math.BigDecimal("100"), new java.math.BigDecimal("1000"), 2000));
        InsuranceAiProperties properties = new InsuranceAiProperties(rag,
                new InsuranceAiProperties.Security(new InsuranceAiProperties.Security.PromptInjection(true),
                        new InsuranceAiProperties.Security.Pii(true),
                        new InsuranceAiProperties.Security.OAuth2("http://localhost:19999/realms/test")),
                new InsuranceAiProperties.Governance(new InsuranceAiProperties.Governance.Audit(true)),
                new InsuranceAiProperties.Ai(InsuranceAiProperties.SupportedAiProvider.FAKE, InsuranceAiProperties.EmbeddingProvider.FAKE, null, false),
                new InsuranceAiProperties.Evaluation(
                        new InsuranceAiProperties.Evaluation.Thresholds(1.0, 1.0, 0.75)));
        return new HybridRetrievalService(embeddingModelPort, vectorSearchPort, lexicalSearchPort, rerankerPort,
                new ScoreFusion(), new QueryExpander(), new ContextSelector(), properties,
                new SufficientEvidencePolicy(properties), new SimpleMeterRegistry());
    }

    private DocumentChunkId chunkId(String suffix) {
        return new DocumentChunkId(UUID.nameUUIDFromBytes(suffix.getBytes()));
    }

    private RetrievedChunk semanticResult(String suffix, double score) {
        return new RetrievedChunk(chunkId(suffix), documentId, documentVersionId, "semantic content " + suffix,
                ChunkMetadata.empty(), score);
    }

    private LexicalSearchResult lexicalResult(String suffix, double score) {
        return new LexicalSearchResult(chunkId(suffix), documentId, documentVersionId, "lexical content " + suffix,
                ChunkMetadata.empty(), score, 4, 3, 0);
    }


    /** Mismo chunk pero en un documento propio: el ContextSelector topa a 3 por (documento, seccion). */
    private RetrievedChunk semanticResultInOwnDocument(String suffix, double score) {
        return new RetrievedChunk(chunkId(suffix), DocumentId.generate(), DocumentVersionId.generate(),
                "semantic content " + suffix, ChunkMetadata.empty(), score);
    }

    private LexicalSearchResult lexicalResultInOwnDocument(String suffix, double score) {
        return new LexicalSearchResult(chunkId(suffix), DocumentId.generate(), DocumentVersionId.generate(),
                "lexical content " + suffix, ChunkMetadata.empty(), score, 4, 3, 0);
    }


    /**
     * Servicio con el liston de evidencia de produccion (umbral semantico 0,75, min-rank 0,05,
     * cobertura 0,60), no el permisivo del resto del harness. Imprescindible para los tests de
     * FT-090: con minTermCoverage=0,0 cualquier ruido lexico calificaria como evidencia y la
     * situacion que se quiere reproducir -un unico candidato valido- no podria construirse.
     */
    private HybridRetrievalService serviceWithRealisticEvidenceBar() {
        InsuranceAiProperties.Rag rag = new InsuranceAiProperties.Rag(
                new InsuranceAiProperties.Rag.Semantic(8, 0.75),
                new InsuranceAiProperties.Rag.Lexical(8, 0.05, 0.60),
                new InsuranceAiProperties.Rag.Hybrid(20, 8, 60.0),
                new InsuranceAiProperties.Rag.Reranking(true),
                new InsuranceAiProperties.Rag.QueryExpansion(false, 3),
                new InsuranceAiProperties.Rag.Context(6000),
                new InsuranceAiProperties.Rag.GeneralAiFallback(false, false,
                        new java.math.BigDecimal("100"), new java.math.BigDecimal("1000"), 2000));
        InsuranceAiProperties properties = new InsuranceAiProperties(rag,
                new InsuranceAiProperties.Security(new InsuranceAiProperties.Security.PromptInjection(true),
                        new InsuranceAiProperties.Security.Pii(true),
                        new InsuranceAiProperties.Security.OAuth2("http://localhost:19999/realms/test")),
                new InsuranceAiProperties.Governance(new InsuranceAiProperties.Governance.Audit(true)),
                new InsuranceAiProperties.Ai(InsuranceAiProperties.SupportedAiProvider.FAKE,
                        InsuranceAiProperties.EmbeddingProvider.FAKE, null, false),
                new InsuranceAiProperties.Evaluation(
                        new InsuranceAiProperties.Evaluation.Thresholds(1.0, 1.0, 0.75)));
        return new HybridRetrievalService(embeddingModelPort, vectorSearchPort, lexicalSearchPort, rerankerPort,
                new ScoreFusion(), new QueryExpander(), new ContextSelector(), properties,
                new SufficientEvidencePolicy(properties), new SimpleMeterRegistry());
    }

    /** Coincidencia lexica que NO califica como evidencia: 1 de 4 lexemas = 0,25 < 0,60. */
    private LexicalSearchResult weakLexicalResult(String suffix) {
        return new LexicalSearchResult(chunkId(suffix), DocumentId.generate(), DocumentVersionId.generate(),
                "lexical content " + suffix, ChunkMetadata.empty(), 5.0, 4, 1, 0);
    }

    @Test
    void fusesResultsFromBothBranchesWhenBothSucceed() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any()))
                .thenReturn(List.of(semanticResult("a", 0.9)));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of(lexicalResult("b", 0.5)));
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));

        HybridRetrievalOutcome outcome = serviceWith(true, false).retrieve("question", RetrievalFilter.none());

        assertEquals(RetrievalOutcome.HYBRID, outcome.diagnostics().outcome());
        assertEquals(2, outcome.finalCandidates().size());
    }

    @Test
    void semanticOnlySucceedsWhenLexicalReturnsNoMatches() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any()))
                .thenReturn(List.of(semanticResult("a", 0.9)));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));

        HybridRetrievalOutcome outcome = serviceWith(true, false).retrieve("question", RetrievalFilter.none());

        assertEquals(RetrievalOutcome.HYBRID, outcome.diagnostics().outcome(),
                "both branches executed successfully - HYBRID means both ran, not that both found candidates");
        assertEquals(1, outcome.finalCandidates().size());
        assertEquals(chunkId("a"), outcome.finalCandidates().get(0).chunkId());
    }

    @Test
    void lexicalOnlySucceedsWhenSemanticReturnsNoMatches() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any())).thenReturn(List.of());
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of(lexicalResult("b", 0.5)));
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));

        HybridRetrievalOutcome outcome = serviceWith(true, false).retrieve("question", RetrievalFilter.none());

        assertEquals(1, outcome.finalCandidates().size());
        assertEquals(chunkId("b"), outcome.finalCandidates().get(0).chunkId());
    }

    @Test
    void degradesToSemanticOnlyWhenTheLexicalBranchThrows() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any()))
                .thenReturn(List.of(semanticResult("a", 0.9)));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenThrow(new RuntimeException("lexical down"));
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));

        HybridRetrievalOutcome outcome = serviceWith(true, false).retrieve("question", RetrievalFilter.none());

        assertEquals(RetrievalOutcome.SEMANTIC_ONLY, outcome.diagnostics().outcome());
        assertEquals(1, outcome.finalCandidates().size());
    }

    @Test
    void degradesToLexicalOnlyWhenTheSemanticBranchThrows() {
        when(embeddingModelPort.embed(any())).thenThrow(new RuntimeException("embedding provider down"));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of(lexicalResult("b", 0.5)));
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));

        HybridRetrievalOutcome outcome = serviceWith(true, false).retrieve("question", RetrievalFilter.none());

        assertEquals(RetrievalOutcome.LEXICAL_ONLY, outcome.diagnostics().outcome());
        assertEquals(1, outcome.finalCandidates().size());
    }

    @Test
    void throwsWhenBothBranchesFailRatherThanSilentlyReturningNoAnswer() {
        when(embeddingModelPort.embed(any())).thenThrow(new RuntimeException("embedding provider down"));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenThrow(new RuntimeException("lexical down"));

        assertThrows(TransientProcessingException.class,
                () -> serviceWith(true, false).retrieve("question", RetrievalFilter.none()));
    }

    /**
     * Regression, measured against a real OpenAI outage (429 insufficient_quota): the semantic
     * branch threw while the lexical branch succeeded with zero rows, and the request was answered
     * HTTP 200 "no sufficient information" and audited as NO_ANSWER. A provider being unavailable
     * must never be reported as the documentation not containing the answer.
     */
    @Test
    void throwsWhenABranchFailedAndTheSurvivingBranchFoundNothing() {
        when(embeddingModelPort.embed(any())).thenThrow(new RuntimeException("embedding provider down"));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());

        assertThrows(TransientProcessingException.class,
                () -> serviceWith(true, false).retrieve("question", RetrievalFilter.none()));
    }

    /**
     * The other side of the same rule: when both branches actually ran and simply found nothing,
     * that is a genuine no-answer and must keep flowing through as an empty result, not an error.
     * This is what keeps the fake-provider baselines identical across this change.
     */
    @Test
    void returnsAnEmptyResultWhenBothBranchesSucceedAndFindNothing() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any())).thenReturn(List.of());
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());

        HybridRetrievalOutcome outcome = serviceWith(true, false).retrieve("question", RetrievalFilter.none());

        assertEquals(RetrievalOutcome.HYBRID, outcome.diagnostics().outcome());
        assertEquals(0, outcome.finalCandidates().size());
    }

    @Test
    void skipsRerankingWhenDisabled() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any()))
                .thenReturn(List.of(semanticResult("a", 0.9)));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());

        HybridRetrievalOutcome outcome = serviceWith(false, false).retrieve("question", RetrievalFilter.none());

        verify(rerankerPort, never()).rerank(any(), any(), anyInt());
        assertEquals(1, outcome.finalCandidates().size());
        assertEquals(null, outcome.finalCandidates().get(0).rerankerScore());
    }

    @Test
    void passesTheFilterThroughToBothBranches() {
        RetrievalFilter filter = new RetrievalFilter(documentId, null, null, null, null, null);
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any())).thenReturn(List.of());
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());

        serviceWith(true, false).retrieve("question", filter);

        verify(vectorSearchPort).search(any(), anyInt(), any(Double.class), eq(filter));
        verify(lexicalSearchPort).search(any(), anyInt(), eq(filter));
    }

    @Test
    void expandsTheLexicalQueryWithSynonymsWhenQueryExpansionIsEnabled() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any())).thenReturn(List.of());
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());
        ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);

        serviceWith(true, true).retrieve("burst pipe damage", RetrievalFilter.none());

        verify(lexicalSearchPort).search(queryCaptor.capture(), anyInt(), any());
        String expandedQuery = queryCaptor.getValue();
        assertTrue(expandedQuery.startsWith("burst pipe damage"), "the original question must be preserved verbatim");
        assertTrue(expandedQuery.contains("broken") || expandedQuery.contains("ruptured"),
                "expanded query must append synonym terms: " + expandedQuery);
        // Since FASE 28 the terms are space-joined, not " OR "-joined: the lexical adapter
        // tokenizes the whole string and OR-s every lexeme itself, so a literal "OR" would
        // survive Spanish tokenization as a searchable lexeme that matches nothing and dilutes
        // the term-coverage denominator grounding is measured against.
        assertFalse(expandedQuery.contains(" OR "), "the literal OR operator must not reach the lexical adapter");
    }

    @Test
    void doesNotExpandTheLexicalQueryWhenQueryExpansionIsDisabled() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any())).thenReturn(List.of());
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of());
        ArgumentCaptor<String> queryCaptor = ArgumentCaptor.forClass(String.class);

        serviceWith(true, false).retrieve("burst pipe damage", RetrievalFilter.none());

        verify(lexicalSearchPort).search(queryCaptor.capture(), anyInt(), any());
        assertEquals("burst pipe damage", queryCaptor.getValue());
    }

    // --- FASE 34 (FT-090): la evidencia no puede perderse en un paso de estrechamiento ---

    /**
     * Reproduce FT-090 con su forma exacta, medida en el despliegue real: la fusion produjo 9
     * candidatos, el corte a final-top-k se quedo con 8, y el UNICO candidato que superaba el
     * umbral semantico (0,6778 frente a 0,65) era el descartado. El resultado era NO_ANSWER con
     * la prueba dentro del grupo de candidatos que se acababa de tirar.
     *
     * <p>El umbral de este harness es 0,75, asi que el candidato que califica se construye por
     * encima de ese valor; el defecto no depende del numero concreto sino de que RRF y el reranker
     * ordenan por RELEVANCIA y no por "esto demuestra algo".
     */
    @Test
    void doesNotDiscardTheOnlyQualifyingCandidateWhenCuttingToFinalTopK() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        // Un unico resultado semantico, por encima del umbral: es la unica evidencia que existe.
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any()))
                .thenReturn(List.of(semanticResultInOwnDocument("evidence", 0.92)));
        // Ocho resultados lexicos con rango alto pero SIN cobertura suficiente: ninguno califica
        // como evidencia, igual que en el caso real.
        List<LexicalSearchResult> lexical = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            lexical.add(weakLexicalResult("noise-" + i));
        }
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(lexical);
        // El reranker coloca el candidato semantico al final y devuelve solo los 8 primeros, que
        // es exactamente lo que hace un reranker por relevancia cuando el chunk correcto no es el
        // mas "parecido" superficialmente.
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> {
            List<HybridRetrievalResult> pool = invocation.getArgument(1);
            List<HybridRetrievalResult> reordered = new java.util.ArrayList<>(pool);
            reordered.sort((left, right) -> Boolean.compare(left.semanticScore() != null,
                    right.semanticScore() != null));
            return reordered.subList(0, Math.min(8, reordered.size()));
        });

        HybridRetrievalOutcome outcome = serviceWithRealisticEvidenceBar().retrieve("question", RetrievalFilter.none());

        assertEquals(8, outcome.finalCandidates().size(), "el tamano del conjunto final no debe crecer");
        assertTrue(outcome.finalCandidates().stream()
                        .anyMatch(candidate -> candidate.semanticScore() != null
                                && candidate.semanticScore() >= 0.75),
                "se descarto el unico candidato que constituia evidencia (FT-090)");
    }

    /**
     * El rescate no debe inventar evidencia. Si ningun candidato descartado califica, el conjunto
     * final se queda exactamente como lo dejo el ranking: un NO_ANSWER legitimo sigue siendo
     * NO_ANSWER.
     */
    @Test
    void doesNotPromoteACandidateThatFailsTheEvidenceBar() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any())).thenReturn(List.of());
        List<LexicalSearchResult> lexical = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            lexical.add(weakLexicalResult("weak-" + i));
        }
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(lexical);
        when(rerankerPort.rerank(any(), any(), anyInt()))
                .thenAnswer(invocation -> ((List<HybridRetrievalResult>) invocation.getArgument(1))
                        .subList(0, 8));

        HybridRetrievalOutcome outcome = serviceWithRealisticEvidenceBar().retrieve("question", RetrievalFilter.none());

        assertEquals(8, outcome.finalCandidates().size());
        assertTrue(outcome.finalCandidates().stream().allMatch(c -> c.semanticScore() == null),
                "no debe aparecer evidencia semantica donde no habia ninguna");
    }

    /**
     * Cuando el conjunto que sobrevive ya contiene evidencia, el rescate no toca nada: el orden
     * por relevancia manda, y esta es la situacion normal en la inmensa mayoria de preguntas.
     */
    @Test
    void leavesTheRankingUntouchedWhenTheKeptSetAlreadyContainsEvidence() {
        when(embeddingModelPort.embed(any())).thenReturn(new EmbeddingVector(List.of(0.1f)));
        when(vectorSearchPort.search(any(), anyInt(), any(Double.class), any()))
                .thenReturn(List.of(semanticResult("strong", 0.95)));
        when(lexicalSearchPort.search(any(), anyInt(), any())).thenReturn(List.of(lexicalResult("b", 0.5)));
        when(rerankerPort.rerank(any(), any(), anyInt())).thenAnswer(invocation -> invocation.getArgument(1));

        HybridRetrievalOutcome outcome = serviceWithRealisticEvidenceBar().retrieve("question", RetrievalFilter.none());

        assertEquals(2, outcome.finalCandidates().size());
        assertEquals(chunkId("strong"), outcome.finalCandidates().get(0).chunkId());
    }
}
