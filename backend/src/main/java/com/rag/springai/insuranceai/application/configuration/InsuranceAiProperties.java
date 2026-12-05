package com.rag.springai.insuranceai.application.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Objects;

/**
 * Typed binding for the {@code insurance-ai.*} configuration namespace (brief section 48).
 *
 * <p>Lives in {@code application}, not {@code infrastructure} (moved here in FASE 6): {@code
 * AskInsuranceKnowledgeUseCase}/{@code HybridRetrievalService} need this record's {@code rag}
 * section directly, and {@code application} may not depend on {@code infrastructure}
 * ({@code ArchitectureTest.applicationMustNotDependOnAdaptersOrInfrastructure}/{@code
 * hexagonalLayersRespectDependencyDirection}). A plain {@code @ConfigurationProperties} record
 * with no framework-specific behaviour is exactly the kind of type {@code application} is
 * already allowed to hold ({@code @Service}/{@code @Value} usage predates this class) - moving
 * it does not weaken any architecture rule, it corrects which layer actually owns this data.
 * {@code adapters}/{@code infrastructure} remain free to depend on it, since {@code adapters ->
 * application} and {@code infrastructure -> application} are both allowed dependency directions.
 */
@ConfigurationProperties(prefix = "insurance-ai")
public record InsuranceAiProperties(Rag rag, Security security, Governance governance, Ai ai, Evaluation evaluation) {

    public InsuranceAiProperties {
        Objects.requireNonNull(rag, "insurance-ai.rag must be configured");
        Objects.requireNonNull(security, "insurance-ai.security must be configured");
        Objects.requireNonNull(governance, "insurance-ai.governance must be configured");
        Objects.requireNonNull(ai, "insurance-ai.ai must be configured");
        Objects.requireNonNull(evaluation, "insurance-ai.evaluation must be configured");
    }

    /**
     * FASE 6 (Advanced RAG) configuration surface for {@code AskInsuranceKnowledgeUseCase}'s
     * hybrid retrieval pipeline. Replaces the FASE 5 flat {@code top-k}/{@code
     * similarity-threshold} pair (previously injected field-by-field via {@code @Value}) with
     * the typed {@code @ConfigurationProperties} mechanism this record already provided but
     * that {@code AskInsuranceKnowledgeUseCase} did not yet consume - see brief section 43.
     * Nested records keep each retrieval stage's knobs grouped and named after the stage they
     * configure, matching the pipeline in {@code docs/rag/HYBRID_SEARCH.md}.
     */
    public record Rag(Semantic semantic, Lexical lexical, Hybrid hybrid, Reranking reranking,
            QueryExpansion queryExpansion, Context context, GeneralAiFallback generalAiFallback) {

        public Rag {
            Objects.requireNonNull(semantic, "insurance-ai.rag.semantic must be configured");
            Objects.requireNonNull(lexical, "insurance-ai.rag.lexical must be configured");
            Objects.requireNonNull(hybrid, "insurance-ai.rag.hybrid must be configured");
            Objects.requireNonNull(reranking, "insurance-ai.rag.reranking must be configured");
            Objects.requireNonNull(queryExpansion, "insurance-ai.rag.query-expansion must be configured");
            Objects.requireNonNull(context, "insurance-ai.rag.context must be configured");
            Objects.requireNonNull(generalAiFallback, "insurance-ai.rag.general-ai-fallback must be configured");
        }

        /**
         * The general-AI fallback (FASE 28) - answering from the model's own knowledge when the
         * documentation holds no sufficient evidence. Both flags default to {@code false}:
         * enabling the fallback sends questions to a third-party provider on a path that
         * produces answers with no documentary backing, which is a deployment decision about
         * cost and data processing, not a default. See {@code GeneralAiFallbackPolicy} for the
         * controls that apply even when it is enabled.
         */
        public record GeneralAiFallback(boolean enabled, boolean allowQuestionsWithPii,
                java.math.BigDecimal dailyBudget, java.math.BigDecimal monthlyBudget, int maxTokensPerRequest) {

            public GeneralAiFallback {
                Objects.requireNonNull(dailyBudget, "insurance-ai.rag.general-ai-fallback.daily-budget "
                        + "must be configured - an unbounded fallback has no safe default");
                Objects.requireNonNull(monthlyBudget,
                        "insurance-ai.rag.general-ai-fallback.monthly-budget must be configured");
                if (dailyBudget.signum() < 0 || monthlyBudget.signum() < 0) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.general-ai-fallback budgets must not be negative");
                }
                if (maxTokensPerRequest <= 0) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.general-ai-fallback.max-tokens-per-request must be positive - it is "
                                    + "what bounds the worst-case cost GeneralAiBudgetLedger reserves per request");
                }
            }
        }

        /** Vector similarity search (FASE 5's original, unchanged, production default 0.75). */
        public record Semantic(int topK, double similarityThreshold) {
            public Semantic {
                if (topK <= 0) {
                    throw new IllegalArgumentException("insurance-ai.rag.semantic.top-k must be positive");
                }
                if (similarityThreshold < 0.0 || similarityThreshold > 1.0) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.semantic.similarity-threshold must be between 0.0 and 1.0");
                }
            }
        }

        /**
         * PostgreSQL full-text search (BM25-style lexical retrieval). {@code minRank} is the
         * minimum {@code ts_rank_cd} a candidate must reach to count as lexical grounding
         * evidence in {@code AskInsuranceKnowledgeUseCase#hasQualifyingCandidate} (FASE 14 audit
         * remediation, see {@code docs/adr/ADR-012-AUDIT-REMEDIATION.md}) - {@code
         * PostgresLexicalSearchAdapter}'s {@code @@} match operator alone only proves "at least
         * one query term matched somewhere", not "this is a meaningfully relevant match".
         * Defaults to {@code 0.0} (every {@code @@} match still qualifies, i.e. the exact FASE
         * 6-13 behaviour) so introducing this field is not itself a behaviour change - a
         * production deployment should raise it once real {@code ts_rank_cd} distributions from
         * its own corpus have been observed, since the scale of that score depends on term
         * frequency and document length and cannot be usefully guessed in the abstract.
         *
         * <p><b>{@code minTermCoverage} (FASE 28)</b> is the fraction of the question's distinct
         * lexemes a candidate must contain to count as lexical grounding evidence. It exists
         * because {@code minRank} turned out to be structurally incapable of doing that job once
         * the lexical branch was switched to Spanish OR-semantics
         * ({@code V8__spanish_full_text_search.sql}): {@code ts_rank_cd} is unnormalized, so its
         * absolute value says nothing about how much of a question a chunk answers. Measured on
         * the auto corpus, an out-of-corpus home-insurance question reached {@code ts_rank_cd}
         * 2.0 - 40x {@code minRank} - on 0.40 coverage, while in-corpus questions sat at
         * 0.67-1.00. Coverage is scale-free and query-length-normalized, which is what makes a
         * single threshold transferable across questions in a way {@code minRank} is not.
         */
        public record Lexical(int topK, double minRank, double minTermCoverage) {
            public Lexical {
                if (topK <= 0) {
                    throw new IllegalArgumentException("insurance-ai.rag.lexical.top-k must be positive");
                }
                if (minRank < 0.0) {
                    throw new IllegalArgumentException("insurance-ai.rag.lexical.min-rank must not be negative");
                }
                if (minTermCoverage < 0.0 || minTermCoverage > 1.0) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.lexical.min-term-coverage must be between 0.0 and 1.0");
                }
            }
        }

        /**
         * Score fusion (Reciprocal Rank Fusion) and the candidate pool carried into reranking.
         * {@code rrfK} is RRF's own smoothing constant (not a top-K count) - see
         * {@code docs/rag/HYBRID_SEARCH.md} for why 60 (the original RRF paper's value) is used.
         */
        public record Hybrid(int candidatePoolSize, int finalTopK, double rrfK) {
            public Hybrid {
                if (candidatePoolSize <= 0) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.hybrid.candidate-pool-size must be positive");
                }
                if (finalTopK <= 0) {
                    throw new IllegalArgumentException("insurance-ai.rag.hybrid.final-top-k must be positive");
                }
                if (finalTopK > candidatePoolSize) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.hybrid.final-top-k must not exceed candidate-pool-size");
                }
                if (rrfK <= 0.0) {
                    throw new IllegalArgumentException("insurance-ai.rag.hybrid.rrf-k must be positive");
                }
            }
        }

        public record Reranking(boolean enabled) {
        }

        public record QueryExpansion(boolean enabled, int maxExpandedTerms) {
            public QueryExpansion {
                if (maxExpandedTerms < 0) {
                    throw new IllegalArgumentException(
                            "insurance-ai.rag.query-expansion.max-expanded-terms must not be negative");
                }
            }
        }

        /** PoC approximation of a context window budget - character count, not real token counting. */
        public record Context(int maxCharacters) {
            public Context {
                if (maxCharacters <= 0) {
                    throw new IllegalArgumentException("insurance-ai.rag.context.max-characters must be positive");
                }
            }
        }
    }

    public record Security(PromptInjection promptInjection, Pii pii, OAuth2 oauth2) {

        public record PromptInjection(boolean enabled) {
        }

        public record Pii(boolean enabled) {
        }

        /**
         * FASE 17 (IAM). {@code issuer} is validated against the JWT's {@code iss} claim
         * separately from where signing keys are fetched from ({@code spring.security
         * .oauth2.resourceserver.jwt.jwk-set-uri}) - the two are deliberately decoupled because
         * in this Docker Compose topology they are never the same URL: Keycloak issues tokens
         * whose {@code iss} claim reflects the externally-visible address the browser used
         * ({@code http://localhost:8180/realms/insurance-ai}), while this backend fetches
         * signing keys over the internal Docker network ({@code http://keycloak:8080/...}) -
         * see {@code adapters.inbound.security.SecurityConfiguration#jwtDecoder} and
         * {@code docs/security/IAM_ARCHITECTURE.md}.
         */
        public record OAuth2(String issuer) {
            public OAuth2 {
                Objects.requireNonNull(issuer, "insurance-ai.security.oauth2.issuer must be configured");
            }
        }
    }

    public record Governance(Audit audit) {

        public record Audit(boolean enabled) {
        }
    }

    /**
     * Which AI providers this deployment uses. {@code provider} selects the <b>chat</b> model;
     * {@code embeddingProvider} selects the <b>embedding</b> model, independently (FASE 31).
     *
     * <p><b>Why they are separate.</b> Until FASE 31 a single property chose both, because every
     * provider happened to offer both and the two always matched. FASE 30 broke that assumption:
     * it measured that a local {@code bge-m3} embedding model beats everything else available for
     * this Spanish corpus (Recall@8 0,9020 vs 0,8431 lexical), while the chat model should stay
     * {@code FAKE} for deterministic tests and zero cost. That combination - local embeddings,
     * fake chat - was literally inexpressible before, because
     * {@code @ConditionalOnExpression("'${insurance-ai.ai.provider}' != 'fake'")} on the OpenAI
     * embedding adapter tied the two together.
     *
     * <p>{@code provider} deliberately keeps its name and meaning (the chat provider), so the
     * three call sites that read it and the four LLM adapters that condition on it are untouched.
     * Renaming it to {@code chat.provider} would have been cosmetically tidier and would have
     * churned every one of them for no behavioural gain.
     *
     * <p>{@code embeddingModel} is only meaningful for {@link EmbeddingProvider#OLLAMA}, where it
     * names the local model (e.g. {@code bge-m3:latest}). It is part of the embedding's
     * <em>identity</em>, not a cosmetic label - see {@code EmbeddingIdentity}.
     *
     * <p>{@code localOnly} (FASE 34) declares that this deployment must not reach a commercial
     * provider at all, and makes {@code LocalOnlyModeConfiguration} reject anything non-local at
     * startup. Ships {@code false} so no existing configuration changes meaning;
     * {@code docker-compose.yml} turns it on. It exists because an <em>absent</em> variable was the
     * failure: with {@code embedding-provider} unset the deployment inherited the {@code openai}
     * default from {@code application.yaml} and made billable calls on every question - noticed
     * only because the account had run out of credit.
     */
    public record Ai(SupportedAiProvider provider, EmbeddingProvider embeddingProvider, String embeddingModel,
            boolean localOnly) {
        public Ai {
            Objects.requireNonNull(provider, "insurance-ai.ai.provider must be configured");
            Objects.requireNonNull(embeddingProvider,
                    "insurance-ai.ai.embedding-provider must be configured (fake|openai|ollama)");
            if (embeddingProvider == EmbeddingProvider.OLLAMA
                    && (embeddingModel == null || embeddingModel.isBlank())) {
                throw new IllegalArgumentException(
                        "insurance-ai.ai.embedding-model must name a local model (e.g. bge-m3:latest) when "
                                + "insurance-ai.ai.embedding-provider is 'ollama' - the model name is part of the "
                                + "embedding identity, so it cannot be left to a default");
            }
        }
    }

    /**
     * The embedding providers this application can use. Independent of {@link SupportedAiProvider}
     * (the chat providers) because {@code ANTHROPIC} has no embeddings API at all and
     * {@code OLLAMA} is not a chat provider this project uses - a single shared enum would have
     * had members that are invalid in one of the two positions.
     */
    public enum EmbeddingProvider {
        /** Deterministic in-process hashing. Test/offline default; never a real model. */
        FAKE,
        OPENAI,
        /** Local models served by Ollama - no API cost, no network egress (FASE 30/31). */
        OLLAMA
    }

    /**
     * FASE 10 (AI Evaluation) quality gate: the minimum each {@code EvaluationMetrics} ratio
     * must reach for {@code EvaluationRunnerService} to mark a run {@code PASSED} rather than
     * {@code FAILED} - the PoC's regression-detection mechanism (brief section 10's "thresholds,
     * regression detection"): a run whose retrieval/grounding quality has regressed below these
     * configured floors fails the gate immediately, without needing a second run to diff against.
     */
    public record Evaluation(Thresholds thresholds) {
        public Evaluation {
            Objects.requireNonNull(thresholds, "insurance-ai.evaluation.thresholds must be configured");
        }

        public record Thresholds(double minGroundingRate, double minNoAnswerAccuracy, double minRecallAtK) {
        }
    }

    /**
     * Selects which {@code LlmProvider} port implementation is wired at startup (brief
     * section 16). Kept separate from the {@code LlmProvider} port itself so that
     * configuration parsing never depends on the port/adapter code it selects between.
     *
     * <p>{@code FAKE} selects a deterministic, offline adapter
     * ({@code adapters.outbound.llm.FakeLlmAdapter}) used only by the automated test suite and
     * by manual end-to-end validation when no real provider credentials are available (brief
     * section 17/18) - never a production option, and never claimed as "provider validated".
     */
    public enum SupportedAiProvider {
        OPENAI,
        ANTHROPIC,
        /**
         * A chat model served locally by Ollama (FASE 34). Added because the deployment had no
         * way to generate answers without a commercial API: the only non-paid option was
         * {@link #FAKE}, whose "answers" are a fixed stub prefixed
         * {@code [FAKE PROVIDER - not a real LLM call]} - which is what users were actually
         * seeing (F33-001).
         */
        OLLAMA,
        FAKE
    }
}
