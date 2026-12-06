package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.domain.rag.EmbeddingVector;
import com.rag.springai.insuranceai.domain.rag.HybridRetrievalResult;
import com.rag.springai.insuranceai.domain.rag.LexicalSearchResult;
import com.rag.springai.insuranceai.domain.rag.RetrievalDiagnostics;
import com.rag.springai.insuranceai.domain.rag.RetrievalFilter;
import com.rag.springai.insuranceai.domain.rag.RetrievalOutcome;
import com.rag.springai.insuranceai.domain.rag.RetrievedChunk;
import com.rag.springai.insuranceai.domain.shared.exception.TransientProcessingException;
import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.ports.outbound.EmbeddingModelPort;
import com.rag.springai.insuranceai.ports.outbound.LexicalSearchPort;
import com.rag.springai.insuranceai.ports.outbound.RerankerPort;
import com.rag.springai.insuranceai.ports.outbound.VectorSearchPort;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Orchestrates the Advanced RAG retrieval pipeline (brief FASE 6 section 49): query expansion,
 * parallel semantic + lexical retrieval, RRF fusion, candidate pooling, reranking and context
 * selection. Kept separate from {@code AskInsuranceKnowledgeUseCase} so that class stays focused
 * on the top-level "no evidence -&gt; no LLM call, otherwise build prompt and answer" flow
 * (brief section 17: don't mix retrieval, prompt construction and LLM invocation in one class).
 *
 * <p><b>Parallelism</b> (brief section 28): semantic and lexical retrieval are independent, so
 * they run concurrently via two {@link CompletableFuture}s on the common pool - no custom
 * executor or reactive stack, matching the brief's "correctness/clarity over micro-optimization"
 * guidance.
 *
 * <p><b>Partial failure</b> (brief section 29/30): if one branch's future fails, retrieval
 * degrades to the other branch alone ({@link RetrievalOutcome#SEMANTIC_ONLY}/{@link
 * RetrievalOutcome#LEXICAL_ONLY}) rather than failing the whole request. If <em>both</em> fail,
 * this throws {@link TransientProcessingException} - a real infrastructure outage must not be
 * silently reinterpreted as "no relevant documentation found" (a valid, very different, 200 OK
 * no-answer outcome).
 */
@Service
public class HybridRetrievalService {

    private static final Logger log = LoggerFactory.getLogger(HybridRetrievalService.class);

    private final EmbeddingModelPort embeddingModelPort;
    private final VectorSearchPort vectorSearchPort;
    private final LexicalSearchPort lexicalSearchPort;
    private final RerankerPort rerankerPort;
    private final ScoreFusion scoreFusion;
    private final QueryExpander queryExpander;
    private final ContextSelector contextSelector;
    private final InsuranceAiProperties properties;
    private final SufficientEvidencePolicy evidencePolicy;
    private final MeterRegistry meterRegistry;

    public HybridRetrievalService(EmbeddingModelPort embeddingModelPort, VectorSearchPort vectorSearchPort,
            LexicalSearchPort lexicalSearchPort, RerankerPort rerankerPort, ScoreFusion scoreFusion,
            QueryExpander queryExpander, ContextSelector contextSelector, InsuranceAiProperties properties,
            SufficientEvidencePolicy evidencePolicy, MeterRegistry meterRegistry) {
        this.embeddingModelPort = Objects.requireNonNull(embeddingModelPort, "embeddingModelPort must not be null");
        this.vectorSearchPort = Objects.requireNonNull(vectorSearchPort, "vectorSearchPort must not be null");
        this.lexicalSearchPort = Objects.requireNonNull(lexicalSearchPort, "lexicalSearchPort must not be null");
        this.rerankerPort = Objects.requireNonNull(rerankerPort, "rerankerPort must not be null");
        this.scoreFusion = Objects.requireNonNull(scoreFusion, "scoreFusion must not be null");
        this.queryExpander = Objects.requireNonNull(queryExpander, "queryExpander must not be null");
        this.contextSelector = Objects.requireNonNull(contextSelector, "contextSelector must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.evidencePolicy = Objects.requireNonNull(evidencePolicy, "evidencePolicy must not be null");
        this.meterRegistry = Objects.requireNonNull(meterRegistry, "meterRegistry must not be null");
    }

    /**
     * Times the whole retrieval pipeline (query expansion through context selection) as {@code
     * rag.retrieval.latency}, tagged by {@code outcome} (brief FASE 11 section 55's "latency
     * (LLM/retrieval/embedding/Kafka)" requirement - see {@code docs/observability/OBSERVABILITY.md}).
     * <p><b>FASE 34 (bloque I): per-stage timers added.</b> This Javadoc used to argue that
     * "which stage was slow" needed instrumentation the PoC did not need yet. With a real local
     * model that argument stopped holding: a question costs 15-50 s, and a single opaque
     * {@code rag.retrieval.latency} cannot distinguish a slow embedding from a slow HNSW scan from
     * a slow FTS query. There are now separate timers for the semantic search
     * ({@code rag.retrieval.semantic.latency}), the lexical search
     * ({@code rag.retrieval.lexical.latency}), RRF fusion ({@code rag.fusion.latency}) and context
     * selection ({@code rag.context_selection.latency}), alongside the existing reranking and
     * embedding timers. None of them carries a high-cardinality tag - no trace id, no question
     * text, no user - because a metric with unbounded labels stops being a metric.
     */
    public HybridRetrievalOutcome retrieve(String question, RetrievalFilter filter) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            return doRetrieve(question, filter, sample);
        }
        catch (RuntimeException e) {
            sample.stop(meterRegistry.timer("rag.retrieval.latency", "outcome", "ERROR"));
            throw e;
        }
    }

    private HybridRetrievalOutcome doRetrieve(String question, RetrievalFilter filter, Timer.Sample sample) {
        InsuranceAiProperties.Rag config = properties.rag();

        List<String> expandedTerms = queryExpander.expand(question, config.queryExpansion().enabled(),
                config.queryExpansion().maxExpandedTerms());
        // Joined by spaces, not the literal " OR " this used to emit. Since FASE 28 the lexical
        // adapter tokenizes the whole string and OR-s every resulting lexeme itself, so an
        // explicit "OR" is both redundant and actively harmful: "or" is not a Spanish stopword,
        // so it would survive tokenization as a searchable lexeme, match nothing, and dilute the
        // term-coverage denominator that grounding is now measured against.
        String lexicalQuery = expandedTerms.isEmpty() ? question
                : question + " " + String.join(" ", expandedTerms);

        CompletableFuture<BranchResult<RetrievedChunk>> semanticFuture = CompletableFuture
                .supplyAsync(() -> {
                    EmbeddingVector questionEmbedding = embeddingModelPort.embed(question);
                    // FASE 34 (bloque I): la busqueda vectorial por separado del embedding, que ya
                    // tiene su propio timer en el adaptador. Sin esto, una consulta lenta no se
                    // puede atribuir al modelo o al indice HNSW.
                    Timer.Sample vectorSample = Timer.start(meterRegistry);
                    try {
                        return vectorSearchPort.search(questionEmbedding, config.semantic().topK(),
                                config.semantic().similarityThreshold(), filter);
                    }
                    finally {
                        vectorSample.stop(meterRegistry.timer("rag.retrieval.semantic.latency"));
                    }
                })
                .handle((results, error) -> toBranchResult("semantic", results, error));

        CompletableFuture<BranchResult<LexicalSearchResult>> lexicalFuture = CompletableFuture
                .supplyAsync(() -> {
                    Timer.Sample lexicalSample = Timer.start(meterRegistry);
                    try {
                        return lexicalSearchPort.search(lexicalQuery, config.lexical().topK(), filter);
                    }
                    finally {
                        lexicalSample.stop(meterRegistry.timer("rag.retrieval.lexical.latency"));
                    }
                })
                .handle((results, error) -> toBranchResult("lexical", results, error));

        BranchResult<RetrievedChunk> semantic = semanticFuture.join();
        BranchResult<LexicalSearchResult> lexical = lexicalFuture.join();

        if (!semantic.succeeded() && !lexical.succeeded()) {
            throw new TransientProcessingException("HYBRID_RETRIEVAL_FAILED",
                    "Both semantic and lexical retrieval failed", semantic.error());
        }

        RetrievalOutcome outcome = retrievalOutcome(semantic.succeeded(), lexical.succeeded());
        List<RetrievedChunk> semanticResults = semantic.succeeded() ? semantic.results() : List.of();
        List<LexicalSearchResult> lexicalResults = lexical.succeeded() ? lexical.results() : List.of();

        // A degraded branch that leaves NO evidence at all is not a "no answer" - it is a failure
        // wearing a no-answer's clothes, and the two must never look alike to a caller or to the
        // audit trail.
        //
        // Measured against a real OpenAI outage (HTTP 429 insufficient_quota): the semantic branch
        // threw, the lexical branch "succeeded" while returning zero rows, and the request came
        // back as HTTP 200 "I do not have sufficient information in the available documentation",
        // audited as NO_ANSWER. That tells the user the documentation lacks the answer when in
        // fact nothing was ever consulted, inflates rag.no_answer.count during an outage, and
        // writes a compliance record (AI Act, FASE 9) asserting a retrieval result that never
        // happened - while outcome=ERROR never fires, so monitoring cannot tell a corpus gap from
        // a provider being down.
        //
        // Only this exact combination is affected: a branch that FAILED plus zero surviving
        // evidence. When both branches succeed and simply find nothing, that remains a genuine
        // NO_ANSWER and is untouched - which is why the fake-provider baselines, where the lexical
        // branch returns zero rows but succeeds, measure identically before and after this change.
        if ((!semantic.succeeded() || !lexical.succeeded())
                && semanticResults.isEmpty() && lexicalResults.isEmpty()) {
            throw new TransientProcessingException("HYBRID_RETRIEVAL_DEGRADED_NO_EVIDENCE",
                    "A retrieval branch failed and the surviving branch returned no candidates, "
                            + "so no evidence was available to answer from",
                    semantic.succeeded() ? lexical.error() : semantic.error());
        }

        Timer.Sample fusionSample = Timer.start(meterRegistry);
        List<HybridRetrievalResult> fused = scoreFusion.fuse(semanticResults, lexicalResults, config.hybrid().rrfK());
        fusionSample.stop(meterRegistry.timer("rag.fusion.latency"));
        List<HybridRetrievalResult> candidatePool = fused.stream().limit(config.hybrid().candidatePoolSize()).toList();

        List<HybridRetrievalResult> ranked = (config.reranking().enabled() && !candidatePool.isEmpty())
                ? rerank(question, candidatePool, config.hybrid().finalTopK())
                : candidatePool.stream().limit(config.hybrid().finalTopK()).toList();

        ranked = preserveEvidence(candidatePool, ranked);

        Timer.Sample selectionSample = Timer.start(meterRegistry);
        List<HybridRetrievalResult> finalCandidates = contextSelector.select(ranked,
                config.context().maxCharacters());
        selectionSample.stop(meterRegistry.timer("rag.context_selection.latency"));
        finalCandidates = preserveEvidence(ranked, finalCandidates);

        RetrievalDiagnostics diagnostics = new RetrievalDiagnostics(outcome, semanticResults.size(),
                lexicalResults.size(), fused.size(), ranked.size(), finalCandidates.size());
        log.info(
                "Hybrid retrieval diagnostics: outcome={} semanticCandidates={} lexicalCandidates={} "
                        + "fusedCandidates={} rerankedCandidates={} finalCandidates={}",
                diagnostics.outcome(), diagnostics.semanticCandidateCount(), diagnostics.lexicalCandidateCount(),
                diagnostics.fusedCandidateCount(), diagnostics.rerankedCandidateCount(),
                diagnostics.finalCandidateCount());
        sample.stop(meterRegistry.timer("rag.retrieval.latency", "outcome", outcome.name()));

        return new HybridRetrievalOutcome(finalCandidates, diagnostics);
    }

    /**
     * Times the reranking stage on its own as {@code rag.reranking.latency} (FASE 27,
     * benchmarking). This is the one pipeline stage worth isolating from the whole-pipeline
     * {@code rag.retrieval.latency} timer: it is the stage most likely to be swapped for a
     * genuinely expensive implementation (a cross-encoder model call - see {@code
     * RuleBasedReranker}'s Javadoc), so "how much of retrieval is reranking" is exactly the
     * question a benchmark comparing the two would need answered. No metric is emitted at all
     * when reranking is disabled or the candidate pool is empty: the stage did not run, and a
     * zero-duration sample would understate the real distribution rather than record its absence.
     */
    /**
     * Guarantees that a narrowing step never throws away the only evidence (FASE 34, FT-090).
     *
     * <p>Both narrowing steps in this method - the {@code final-top-k} cut and the context-budget
     * selector - order by <b>relevance</b>: RRF score, reranker score, character budget. None of
     * them asks whether a candidate constitutes grounding proof. So a candidate whose semantic
     * similarity clears the threshold can be dropped for ranking below eight others, and the
     * pipeline then answers {@code NO_ANSWER} with the proof still sitting in the pool it just
     * discarded.
     *
     * <p>Measured on the real deployment for FT-090: fusion produced 9 candidates, the cut kept 8,
     * and the dropped one was the only candidate at or above the 0,65 similarity bar (0,6778).
     *
     * <p><b>What this does, and what it deliberately does not do.</b> It swaps the weakest kept
     * candidate for the strongest qualifying discarded one, so the result set keeps the same size.
     * It does not raise {@code final-top-k} (that would send more context to the model on every
     * single question to fix a handful), and it does not add a candidate that fails the evidence
     * bar (that would be manufacturing grounding). When the kept set already contains evidence, or
     * when the discarded set contains none, nothing changes at all - which is the overwhelmingly
     * common case.
     *
     * <p>Applying it after <em>both</em> narrowing steps is what keeps the promise that the chunks
     * used to decide grounding are exactly the chunks sent to the model and shown as citations.
     */
    private List<HybridRetrievalResult> preserveEvidence(List<HybridRetrievalResult> before,
            List<HybridRetrievalResult> after) {
        if (after.isEmpty() || after.size() == before.size() || evidencePolicy.anySufficient(after)) {
            return after;
        }
        List<HybridRetrievalResult> discarded = before.stream().filter(candidate -> !after.contains(candidate))
                .toList();
        return evidencePolicy.strongestSufficient(discarded).map(rescued -> {
            log.info("Evidence rescued from a narrowing step: a candidate clearing the evidence bar was "
                    + "about to be discarded by relevance ranking (FT-090). Kept candidates: {}", after.size());
            List<HybridRetrievalResult> preserved = new java.util.ArrayList<>(after);
            preserved.set(preserved.size() - 1, rescued);
            return List.copyOf(preserved);
        }).orElse(after);
    }

    private List<HybridRetrievalResult> rerank(String question, List<HybridRetrievalResult> candidatePool,
            int finalTopK) {
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            return rerankerPort.rerank(question, candidatePool, finalTopK);
        }
        finally {
            sample.stop(meterRegistry.timer("rag.reranking.latency"));
        }
    }

    private static RetrievalOutcome retrievalOutcome(boolean semanticSucceeded, boolean lexicalSucceeded) {
        if (semanticSucceeded && lexicalSucceeded) {
            return RetrievalOutcome.HYBRID;
        }
        return semanticSucceeded ? RetrievalOutcome.SEMANTIC_ONLY : RetrievalOutcome.LEXICAL_ONLY;
    }

    private static <T> BranchResult<T> toBranchResult(String branchName, List<T> results, Throwable error) {
        if (error != null) {
            log.warn("{} retrieval branch failed - degrading to the other branch if it succeeded", branchName,
                    error);
            return new BranchResult<>(null, error);
        }
        return new BranchResult<>(results, null);
    }

    private record BranchResult<T>(List<T> results, Throwable error) {
        boolean succeeded() {
            return error == null;
        }
    }
}
