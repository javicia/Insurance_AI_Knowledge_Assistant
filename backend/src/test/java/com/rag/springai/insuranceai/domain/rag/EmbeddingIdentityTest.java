package com.rag.springai.insuranceai.domain.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The embedding identity rules (FASE 34, bloque E). One case per way a vector space can stop being
 * the space it claims to be.
 */
class EmbeddingIdentityTest {

    private static final String DIGEST_A = "7907646426070047a77226ac3e684fbb0a8e0a0e0b0c0d0e0f00112233445566";
    private static final String DIGEST_B = "ffffffff26070047a77226ac3e684fbb0a8e0a0e0b0c0d0e0f00112233445566";

    private EmbeddingIdentity identity(String digest, int dimensions, String preprocessing,
            String normalization) {
        return new EmbeddingIdentity("ollama", "bge-m3:latest", digest, dimensions, SimilarityMetric.COSINE,
                preprocessing, normalization);
    }

    private EmbeddingIdentity reference() {
        return identity(DIGEST_A, 1024, EmbeddingIdentity.PREPROCESSING_V1,
                EmbeddingIdentity.NORMALIZATION_NONE);
    }

    @Test
    void anIdenticalIdentityIsCompatible() {
        assertTrue(reference().isCompatibleWith(reference()));
        assertTrue(reference().incompatibilitiesWith(reference()).isEmpty());
    }

    /**
     * The whole reason this record exists: same provider, same model name, same width, different
     * weights. Nothing else in the system could see this.
     */
    @Test
    void differentWeightsBehindTheSameTagAreIncompatible() {
        EmbeddingIdentity afterPull = identity(DIGEST_B, 1024, EmbeddingIdentity.PREPROCESSING_V1,
                EmbeddingIdentity.NORMALIZATION_NONE);

        List<String> differences = afterPull.incompatibilitiesWith(reference());

        assertEquals(1, differences.size(), differences.toString());
        assertTrue(differences.get(0).contains("model-digest"), differences.toString());
        // El mensaje debe explicar POR QUE es grave, no solo que dos cadenas difieren.
        assertTrue(differences.get(0).contains("mismo nombre de modelo"), differences.toString());
    }

    @Test
    void differentDimensionsAreIncompatible() {
        EmbeddingIdentity other = identity(DIGEST_A, 1536, EmbeddingIdentity.PREPROCESSING_V1,
                EmbeddingIdentity.NORMALIZATION_NONE);

        assertFalse(other.isCompatibleWith(reference()));
        assertTrue(other.incompatibilitiesWith(reference()).get(0).contains("dimensions"));
    }

    @Test
    void differentPreprocessingIsIncompatible() {
        // Cambiar el troceado o anadir un prefijo de instruccion cambia los vectores sin cambiar
        // el modelo: por eso el preprocesado forma parte de la identidad.
        EmbeddingIdentity other = identity(DIGEST_A, 1024, "v2-con-prefijo-de-instruccion",
                EmbeddingIdentity.NORMALIZATION_NONE);

        assertFalse(other.isCompatibleWith(reference()));
        assertTrue(other.incompatibilitiesWith(reference()).get(0).contains("preprocessing"));
    }

    @Test
    void differentNormalizationIsIncompatible() {
        // Coseno sobre vectores normalizados y sin normalizar son medidas distintas.
        EmbeddingIdentity other = identity(DIGEST_A, 1024, EmbeddingIdentity.PREPROCESSING_V1,
                EmbeddingIdentity.NORMALIZATION_L2);

        assertFalse(other.isCompatibleWith(reference()));
        assertTrue(other.incompatibilitiesWith(reference()).get(0).contains("normalization"));
    }

    @Test
    void differentProviderOrModelIsIncompatible() {
        EmbeddingIdentity otherProvider = new EmbeddingIdentity("openai", "bge-m3:latest", DIGEST_A, 1024,
                SimilarityMetric.COSINE, EmbeddingIdentity.PREPROCESSING_V1,
                EmbeddingIdentity.NORMALIZATION_NONE);
        EmbeddingIdentity otherModel = new EmbeddingIdentity("ollama", "nomic-embed-text:latest", DIGEST_A, 1024,
                SimilarityMetric.COSINE, EmbeddingIdentity.PREPROCESSING_V1,
                EmbeddingIdentity.NORMALIZATION_NONE);

        assertFalse(otherProvider.isCompatibleWith(reference()));
        assertFalse(otherModel.isCompatibleWith(reference()));
    }

    /**
     * An unknown digest is "cannot be verified", not "incompatible". The vectors in this project
     * predate the mechanism that records digests, and a safety feature that refuses to start on
     * every pre-existing deployment is not a safety feature.
     */
    @Test
    void anUnknownDigestOnEitherSideIsNotAnIncompatibility() {
        EmbeddingIdentity storedWithoutDigest = identity(EmbeddingIdentity.UNKNOWN_DIGEST, 1024,
                EmbeddingIdentity.PREPROCESSING_V1, EmbeddingIdentity.NORMALIZATION_NONE);
        EmbeddingIdentity runningWithoutDigest = identity(EmbeddingIdentity.UNKNOWN_DIGEST, 1024,
                EmbeddingIdentity.PREPROCESSING_V1, EmbeddingIdentity.NORMALIZATION_NONE);

        assertTrue(reference().isCompatibleWith(storedWithoutDigest));
        assertTrue(runningWithoutDigest.isCompatibleWith(reference()));
    }

    /**
     * All differences at once: a startup failure should not have to be fixed one container restart
     * at a time, and here a restart costs the model's cold load (94,7 s measured).
     */
    @Test
    void reportsEveryDifferenceRatherThanTheFirst() {
        EmbeddingIdentity wrongInEveryWay = new EmbeddingIdentity("openai", "text-embedding-3-small", DIGEST_B,
                1536, SimilarityMetric.COSINE, "v2-otro", EmbeddingIdentity.NORMALIZATION_L2);

        List<String> differences = wrongInEveryWay.incompatibilitiesWith(reference());

        assertEquals(6, differences.size(), differences.toString());
    }

    @Test
    void isBuiltFromADescriptorWithoutRestatingIt() {
        EmbeddingModelDescriptor descriptor = new EmbeddingModelDescriptor("ollama", "bge-m3:latest",
                "bge-m3:latest", 1024, SimilarityMetric.COSINE);

        EmbeddingIdentity identity = EmbeddingIdentity.of(descriptor, DIGEST_A,
                EmbeddingIdentity.PREPROCESSING_V1, EmbeddingIdentity.NORMALIZATION_NONE);

        assertEquals("ollama", identity.provider());
        assertEquals(1024, identity.dimensions());
        assertEquals(DIGEST_A, identity.modelDigest());
        assertTrue(identity.isCompatibleWith(reference()));
    }
}
