package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.domain.rag.HybridRetrievalResult;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Whether a retrieved candidate constitutes evidence good enough to answer from (FASE 34).
 *
 * <p><b>Why this exists as its own component.</b> The rule used to live as a private method in
 * {@code AskInsuranceKnowledgeUseCase}, which decided grounding on whatever
 * {@code HybridRetrievalService} happened to hand it. That made a defect possible that neither
 * class could see on its own: retrieval cut its candidate list down to {@code final-top-k}
 * <em>before</em> anyone asked whether the discarded candidates were the evidence. FT-090 hit it
 * exactly - fusion produced 9 candidates, the cut kept 8, and the single candidate above the
 * similarity threshold (0,6778 against a 0,65 bar) was the one dropped. The answer was
 * {@code NO_ANSWER} while the proof sat in the pool.
 *
 * <p>RRF and the reranker order by <b>relevance</b>, which is not the same question as "does this
 * candidate prove anything". So retrieval now has to consult the same rule the use case applies,
 * and the only safe way to share a rule is to have one copy of it.
 *
 * <p><b>The rule itself is unchanged</b> from FASE 28, deliberately. This phase is fixing
 * <em>when</em> it is evaluated, not <em>what</em> it demands. Loosening it is how false groundings
 * come back, and they took three phases to reach zero.
 */
@Component
public class SufficientEvidencePolicy {

    private final InsuranceAiProperties properties;

    public SufficientEvidencePolicy(InsuranceAiProperties properties) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
    }

    /**
     * Semantic similarity above its threshold, <b>or</b> a lexical match that both ranks above
     * {@code min-rank} and covers at least {@code min-term-coverage} of the question's lexemes.
     *
     * <p>Coverage is the query-length-normalized signal; {@code ts_rank_cd} is not, and rank alone
     * is therefore never sufficient - that asymmetry is the FASE 28 finding and it is load-bearing.
     * Nothing here ever looks at {@code fusionScore} or {@code rerankerScore}: those are relevance
     * signals, not grounding proof.
     */
    public boolean isSufficient(HybridRetrievalResult candidate) {
        boolean semanticallyGrounded = candidate.semanticScore() != null
                && candidate.semanticScore() >= properties.rag().semantic().similarityThreshold();
        boolean lexicallyGrounded = candidate.lexicalScore() != null
                && candidate.lexicalScore() >= properties.rag().lexical().minRank()
                && candidate.lexicalTermCoverage() != null
                && candidate.lexicalTermCoverage() >= properties.rag().lexical().minTermCoverage()
                // FASE 34 (FT-148). Coverage weighs every lexeme equally, so a question whose one
                // distinctive term the corpus never mentions can still reach the coverage bar on
                // its filler words. Measured: «¿Puedo pagar la prima con criptomonedas?» has the
                // lexemes {criptomoned, pag, prim, pued}; `criptomoned` is in 0 of 1.661 chunks and
                // the other three are everywhere, so a chunk about «Primera prima y primas
                // sucesivas» reached 0,75 coverage and grounded an answer about a payment method
                // the documentation does not discuss.
                //
                // The corpus cannot answer about a concept it never mentions, so lexical coverage
                // must not ground it. The SEMANTIC branch is deliberately left free to: it can
                // recognise a synonym the FTS dictionary cannot, which is the honest division of
                // labour between the two branches.
                && !Boolean.TRUE.equals(candidate.lexicalQuestionHasCorpusAbsentTerm());
        return semanticallyGrounded || lexicallyGrounded;
    }

    public boolean anySufficient(List<HybridRetrievalResult> candidates) {
        return candidates.stream().anyMatch(this::isSufficient);
    }

    /**
     * The best qualifying candidate in {@code candidates}, by the strength of the signal that
     * actually qualifies it - not by fusion or reranker score.
     *
     * <p>Used by {@code HybridRetrievalService} to rescue evidence that the {@code final-top-k} cut
     * would otherwise discard. "Best" matters here: if several candidates qualify, promoting the
     * strongest keeps the citation the user sees as close as possible to what the ranking would
     * have chosen anyway.
     */
    public Optional<HybridRetrievalResult> strongestSufficient(List<HybridRetrievalResult> candidates) {
        return candidates.stream().filter(this::isSufficient)
                .max((left, right) -> Double.compare(qualifyingStrength(left), qualifyingStrength(right)));
    }

    /**
     * How strongly a candidate qualifies. Semantic similarity is comparable across questions
     * (cosine, bounded) so it is used directly. Lexical coverage is a fraction and also
     * comparable; {@code ts_rank_cd} is neither bounded nor normalized, so it is deliberately not
     * part of this comparison - including it would let one unnormalized number dominate.
     */
    private double qualifyingStrength(HybridRetrievalResult candidate) {
        double semantic = candidate.semanticScore() != null ? candidate.semanticScore() : 0.0;
        double coverage = candidate.lexicalTermCoverage() != null ? candidate.lexicalTermCoverage() : 0.0;
        return Math.max(semantic, coverage);
    }
}
