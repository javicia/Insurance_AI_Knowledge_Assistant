package com.rag.springai.insuranceai.ports.outbound;

import com.rag.springai.insuranceai.domain.rag.EmbeddingIdentity;
import com.rag.springai.insuranceai.domain.rag.EmbeddingModelDescriptor;
import com.rag.springai.insuranceai.domain.rag.EmbeddingVector;

/**
 * Outbound port for turning text into an {@link EmbeddingVector}. Implemented by a Spring
 * AI-backed adapter (FASE 5, {@code adapters.outbound.embeddings}) - the domain and
 * application layers never see Spring AI's {@code EmbeddingModel} type.
 */
public interface EmbeddingModelPort {

    EmbeddingVector embed(String text);

    /**
     * Identifies exactly which model this port currently produces vectors with (brief
     * section 2/5) - recorded alongside every vector stored via {@link VectorIndexPort}.
     */
    EmbeddingModelDescriptor descriptor();

    /**
     * The full identity of the vector space this port produces (FASE 34, bloque E): the descriptor
     * plus the three things it cannot express - the immutable digest of the weights, the
     * preprocessing version, and whether the output is normalized.
     *
     * <p>Defaulted rather than abstract on purpose. An adapter with no weights to hash - the
     * deterministic fake, which embeds by feature hashing in process - should not be forced to
     * invent a digest, and the honest answer is {@link EmbeddingIdentity#UNKNOWN_DIGEST}. Adapters
     * backed by a real model override this and report the real one.
     */
    default EmbeddingIdentity identity() {
        return EmbeddingIdentity.of(descriptor(), EmbeddingIdentity.UNKNOWN_DIGEST,
                EmbeddingIdentity.PREPROCESSING_V1, EmbeddingIdentity.NORMALIZATION_NONE);
    }
}
