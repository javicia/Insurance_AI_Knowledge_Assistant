package com.rag.springai.insuranceai.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The complete identity of the thing that produced a vector space (FASE 34, bloque E).
 *
 * <p><b>Why this is not just {@link EmbeddingModelDescriptor}.</b> The descriptor answers "which
 * model, how wide, compared how" - enough to stop a 1024-dimension vector being queried against a
 * 1536-dimension table. It is not enough to stop the subtler failure: the <em>same</em> model name
 * and the <em>same</em> width, but different weights. {@code bge-m3:latest} is a mutable tag. An
 * {@code ollama pull} can replace the weights behind it without changing the name, the dimension
 * count or anything else the descriptor records, and every vector written afterwards would live in
 * a different space while claiming to live in the old one. Nothing would fail; retrieval would
 * just quietly get worse.
 *
 * <p>So identity carries the three things the descriptor cannot:
 *
 * <ul>
 *   <li>{@code modelDigest} - the immutable content hash of the weights, which is what actually
 *       pins the model. The tag is a label; this is the thing.</li>
 *   <li>{@code preprocessingVersion} - how text is prepared before it reaches the model. Changing
 *       chunk boundaries, whitespace handling or an instruction prefix changes the vectors without
 *       changing the model at all.</li>
 *   <li>{@code normalization} - whether the producer L2-normalizes its output. Cosine similarity
 *       on normalized vectors and on unnormalized ones are different measurements, and mixing the
 *       two silently distorts every score.</li>
 * </ul>
 *
 * <p><b>Model identity and corpus identity are deliberately separate.</b> This record describes
 * the <em>producer</em>. How many chunks currently exist, and when they last changed, is a
 * property of the corpus and is tracked next to this in {@code embedding_identity} - because a
 * legitimate incremental ingest changes the corpus and must <b>not</b> be mistaken for a model
 * change or force a re-embedding of everything.
 */
public record EmbeddingIdentity(String provider, String model, String modelDigest, int dimensions,
        SimilarityMetric similarityMetric, String preprocessingVersion, String normalization) {

    /** Used when a provider cannot report a content hash - the fake adapter, or an older record. */
    public static final String UNKNOWN_DIGEST = "unknown";

    /**
     * The only preprocessing this project has ever applied: the chunk text verbatim, with no
     * instruction prefix and no case folding. Bumped only when that genuinely changes - the point
     * of a version is that it is a promise, not a decoration.
     */
    public static final String PREPROCESSING_V1 = "v1-raw-chunk-text";

    public static final String NORMALIZATION_NONE = "none";
    public static final String NORMALIZATION_L2 = "l2";

    public EmbeddingIdentity {
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(modelDigest, "modelDigest must not be null");
        Objects.requireNonNull(similarityMetric, "similarityMetric must not be null");
        Objects.requireNonNull(preprocessingVersion, "preprocessingVersion must not be null");
        Objects.requireNonNull(normalization, "normalization must not be null");
        if (dimensions <= 0) {
            throw new IllegalArgumentException("dimensions must be positive");
        }
    }

    public static EmbeddingIdentity of(EmbeddingModelDescriptor descriptor, String modelDigest,
            String preprocessingVersion, String normalization) {
        return new EmbeddingIdentity(descriptor.provider(), descriptor.model(), modelDigest,
                descriptor.dimensions(), descriptor.similarityMetric(), preprocessingVersion, normalization);
    }

    /**
     * Every field in which {@code this} (what is running now) differs from {@code stored} (what
     * wrote the existing vectors), as human-readable lines. Empty means the existing vectors and
     * any new ones will live in the same space.
     *
     * <p>Returns all differences rather than the first, so a startup failure does not have to be
     * fixed one container restart at a time - a restart here costs the model's cold load.
     *
     * <p><b>An unknown stored digest is not a difference.</b> Vectors written before this record
     * existed carry {@code unknown}, and refusing to start on that would mean the feature that
     * detects drift is also the feature that bricks every pre-existing deployment. It is reported
     * as a warning by the guard instead - undetectable, not incompatible.
     */
    public List<String> incompatibilitiesWith(EmbeddingIdentity stored) {
        List<String> differences = new ArrayList<>();
        if (!provider.equals(stored.provider)) {
            differences.add("provider: almacenado '%s', en ejecucion '%s'".formatted(stored.provider, provider));
        }
        if (!model.equals(stored.model)) {
            differences.add("model: almacenado '%s', en ejecucion '%s'".formatted(stored.model, model));
        }
        if (!UNKNOWN_DIGEST.equals(stored.modelDigest) && !UNKNOWN_DIGEST.equals(modelDigest)
                && !modelDigest.equals(stored.modelDigest)) {
            differences.add(("model-digest: los pesos han cambiado bajo el mismo nombre de modelo. "
                    + "almacenado '%s', en ejecucion '%s'")
                    .formatted(abbreviate(stored.modelDigest), abbreviate(modelDigest)));
        }
        if (dimensions != stored.dimensions) {
            differences.add("dimensions: almacenado %d, en ejecucion %d".formatted(stored.dimensions, dimensions));
        }
        if (similarityMetric != stored.similarityMetric) {
            differences.add("similarity-metric: almacenado %s, en ejecucion %s"
                    .formatted(stored.similarityMetric, similarityMetric));
        }
        if (!preprocessingVersion.equals(stored.preprocessingVersion)) {
            differences.add("preprocessing: almacenado '%s', en ejecucion '%s'"
                    .formatted(stored.preprocessingVersion, preprocessingVersion));
        }
        if (!normalization.equals(stored.normalization)) {
            differences.add("normalization: almacenado '%s', en ejecucion '%s'"
                    .formatted(stored.normalization, normalization));
        }
        return differences;
    }

    public boolean isCompatibleWith(EmbeddingIdentity stored) {
        return incompatibilitiesWith(stored).isEmpty();
    }

    /** The digest is a long hex string; 12 characters are enough to tell two apart in a log. */
    private static String abbreviate(String digest) {
        return digest.length() <= 12 ? digest : digest.substring(0, 12) + "…";
    }
}
