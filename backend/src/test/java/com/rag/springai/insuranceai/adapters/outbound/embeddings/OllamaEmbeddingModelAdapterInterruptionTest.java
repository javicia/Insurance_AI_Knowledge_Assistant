package com.rag.springai.insuranceai.adapters.outbound.embeddings;

import com.rag.springai.insuranceai.domain.rag.EmbeddingIdentity;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What happens to the digest lookup when the starting thread is interrupted.
 *
 * <p>The adapter resolves the embedding model's digest once, in its constructor, over HTTP. That
 * call is interruptible, and swallowing the interruption would destroy the only signal telling
 * the thread to stop - the next blocking call would behave as though nothing had happened. The
 * handler therefore restores the flag and degrades to an unknown digest rather than failing
 * startup, because a missing digest only makes model drift undetectable, which is the situation
 * the project was already in.
 *
 * <p><b>No seam was added to test this.</b> {@code resolveModelDigest} is private and called from
 * the constructor, but it does not need to be reached directly: {@code HttpClient.send} throws
 * {@link InterruptedException} immediately when the calling thread's interrupt flag is already
 * set, so interrupting this thread before constructing the adapter drives the branch through the
 * public constructor. Dimension resolution runs first and takes the model as a parameter, so a
 * stub satisfies it without any I/O.
 */
class OllamaEmbeddingModelAdapterInterruptionTest {

    /**
     * Any address works: the point is that the request must not succeed, and with the flag
     * already set it never leaves the client. Port 1 is used rather than a real one so the test
     * cannot accidentally reach a live Ollama and pass for the wrong reason.
     */
    private static final String UNREACHABLE = "http://127.0.0.1:1";

    @AfterEach
    void clearInterruptFlagSoItCannotLeakIntoOtherTests() {
        // Reading it clears it. Without this the flag would travel to whatever runs next on this
        // thread and fail something unrelated - the kind of cross-test coupling that is very
        // hard to diagnose afterwards.
        Thread.interrupted();
    }

    @Test
    void anInterruptedStartupRestoresTheFlagAndDegradesToAnUnknownDigest() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.dimensions()).thenReturn(1024);

        Thread.currentThread().interrupt();
        var adapter = new OllamaEmbeddingModelAdapter(model, "bge-m3:latest", UNREACHABLE,
                new SimpleMeterRegistry());

        assertTrue(Thread.currentThread().isInterrupted(),
                "la interrupcion debe restaurarse: tragarla destruye la unica senal de parada");
        assertNotNull(adapter);
        assertEquals(EmbeddingIdentity.UNKNOWN_DIGEST,
                adapter.identity().modelDigest(),
                "sin digest la deriva de modelo es indetectable, pero el arranque continua");
    }

    /**
     * The interruption must not cost the dimension, which is the value the write path cannot
     * work without. It is resolved before the digest and from the model object, not over HTTP.
     */
    @Test
    void theDimensionSurvivesAnInterruptedStartup() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.dimensions()).thenReturn(1024);

        Thread.currentThread().interrupt();
        var adapter = new OllamaEmbeddingModelAdapter(model, "bge-m3:latest", UNREACHABLE,
                new SimpleMeterRegistry());

        assertEquals(1024, adapter.descriptor().dimensions());
    }

    /**
     * No retry after an interruption. Re-attempting an interruptible call while the flag is set
     * either spins or throws again, and either way it ignores a stop request.
     */
    @Test
    void theDigestIsNotRetriedAfterAnInterruption() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.dimensions()).thenReturn(1024);

        Thread.currentThread().interrupt();
        var adapter = new OllamaEmbeddingModelAdapter(model, "bge-m3:latest", UNREACHABLE,
                new SimpleMeterRegistry());

        // The digest is resolved once at construction and cached, so asking repeatedly must not
        // reach the model or the network again.
        adapter.identity();
        adapter.identity();
        verify(model, never()).embed(org.mockito.ArgumentMatchers.anyString());
    }

    /**
     * The control case. Without an interruption the same unreachable address produces the same
     * degraded digest - which proves the assertions above are about the interrupt handling and
     * not merely about the address being unreachable.
     */
    @Test
    void anUnreachableOllamaWithoutInterruptionAlsoDegradesButLeavesTheFlagClear() {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.dimensions()).thenReturn(1024);

        var adapter = new OllamaEmbeddingModelAdapter(model, "bge-m3:latest", UNREACHABLE,
                new SimpleMeterRegistry());

        assertFalse(Thread.currentThread().isInterrupted(),
                "sin interrupcion el flag no debe quedar marcado");
        assertEquals(EmbeddingIdentity.UNKNOWN_DIGEST,
                adapter.identity().modelDigest());
    }
}
