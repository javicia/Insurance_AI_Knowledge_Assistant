package com.rag.springai.insuranceai.application.rag;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.domain.document.ChunkMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentChunkId;
import com.rag.springai.insuranceai.domain.document.DocumentId;
import com.rag.springai.insuranceai.domain.document.DocumentVersionId;
import com.rag.springai.insuranceai.domain.rag.HybridRetrievalResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The evidence bar (FASE 28) plus the corpus-absence rule added in FASE 34 for FT-148.
 *
 * <p>Production thresholds, deliberately: semantic 0,65, min-rank 0,05, coverage 0,60. A test of a
 * grounding rule written against permissive thresholds would pass whatever the rule said.
 */
class SufficientEvidencePolicyTest {

    private final SufficientEvidencePolicy policy = new SufficientEvidencePolicy(properties());

    private static InsuranceAiProperties properties() {
        InsuranceAiProperties.Rag rag = new InsuranceAiProperties.Rag(
                new InsuranceAiProperties.Rag.Semantic(8, 0.65),
                new InsuranceAiProperties.Rag.Lexical(8, 0.05, 0.60),
                new InsuranceAiProperties.Rag.Hybrid(20, 8, 60.0),
                new InsuranceAiProperties.Rag.Reranking(true),
                new InsuranceAiProperties.Rag.QueryExpansion(false, 3),
                new InsuranceAiProperties.Rag.Context(6000),
                new InsuranceAiProperties.Rag.GeneralAiFallback(false, false, new BigDecimal("1"),
                        new BigDecimal("1"), 2000));
        return new InsuranceAiProperties(rag,
                new InsuranceAiProperties.Security(new InsuranceAiProperties.Security.PromptInjection(true),
                        new InsuranceAiProperties.Security.Pii(true),
                        new InsuranceAiProperties.Security.OAuth2("http://localhost:19999/realms/test")),
                new InsuranceAiProperties.Governance(new InsuranceAiProperties.Governance.Audit(true)),
                new InsuranceAiProperties.Ai(InsuranceAiProperties.SupportedAiProvider.OLLAMA,
                        InsuranceAiProperties.EmbeddingProvider.OLLAMA, "bge-m3:latest", true),
                new InsuranceAiProperties.Evaluation(
                        new InsuranceAiProperties.Evaluation.Thresholds(1.0, 1.0, 0.75)));
    }

    private HybridRetrievalResult candidate(Double semanticScore, Double lexicalScore, Double coverage,
            Boolean questionHasCorpusAbsentTerm) {
        return new HybridRetrievalResult(new DocumentChunkId(UUID.randomUUID()), DocumentId.generate(),
                DocumentVersionId.generate(), "contenido", ChunkMetadata.empty(), semanticScore,
                semanticScore == null ? null : 1, lexicalScore, lexicalScore == null ? null : 1, coverage,
                questionHasCorpusAbsentTerm, 0.5, null);
    }

    @Test
    void semanticSimilarityAboveTheThresholdGrounds() {
        assertTrue(policy.isSufficient(candidate(0.70, null, null, null)));
    }

    @Test
    void semanticSimilarityBelowTheThresholdDoesNot() {
        assertFalse(policy.isSufficient(candidate(0.64, null, null, null)));
    }

    @Test
    void lexicalRankAloneIsNeverSufficient() {
        // FASE 28: ts_rank_cd is unnormalized, so a high rank against an unrelated chunk means
        // nothing. Coverage is the query-length-normalized signal that may ground.
        assertFalse(policy.isSufficient(candidate(null, 5.0, 0.25, false)));
    }

    @Test
    void lexicalCoverageAboveTheBarGrounds() {
        assertTrue(policy.isSufficient(candidate(null, 1.0, 0.75, false)));
    }

    /**
     * FT-148, the regression this rule exists for. «¿Puedo pagar la prima con criptomonedas?» has
     * the lexemes {criptomoned, pag, prim, pued}; `criptomoned` is in 0 of 1.661 chunks. A chunk
     * about «Primera prima y primas sucesivas» reaches 0,75 coverage on the three filler lexemes
     * and used to ground an answer about a payment method the documentation never discusses.
     */
    @Test
    void lexicalCoverageDoesNotGroundWhenTheQuestionNamesSomethingAbsentFromTheCorpus() {
        assertFalse(policy.isSufficient(candidate(null, 1.0, 0.75, true)),
                "coverage alcanzada solo con lexemas de relleno no debe fundamentar (FT-148)");
    }

    /**
     * And the other half: the semantic branch keeps its freedom to ground such a question. It can
     * recognise a synonym the FTS dictionary cannot, so silencing it too would be overreach.
     */
    @Test
    void theSemanticBranchStillGroundsEvenWhenALexemeIsAbsentFromTheCorpus() {
        assertTrue(policy.isSufficient(candidate(0.80, 1.0, 0.75, true)));
    }

    /**
     * A null means the candidate never came from the lexical branch, which must not be read as
     * "absent term". Treating null as true would silently stop lexical grounding everywhere.
     */
    @Test
    void anUnknownAbsenceSignalDoesNotBlockLexicalGrounding() {
        assertTrue(policy.isSufficient(candidate(null, 1.0, 0.75, null)));
    }

    @Test
    void strongestSufficientPicksTheBestQualifyingCandidateAndIgnoresTheRest() {
        HybridRetrievalResult weak = candidate(0.66, null, null, null);
        HybridRetrievalResult strong = candidate(0.91, null, null, null);
        HybridRetrievalResult notEvidence = candidate(0.10, null, null, null);

        assertTrue(policy.anySufficient(List.of(weak, strong, notEvidence)));
        assertTrue(policy.strongestSufficient(List.of(weak, strong, notEvidence)).orElseThrow() == strong);
        assertFalse(policy.strongestSufficient(List.of(notEvidence)).isPresent());
    }
}
