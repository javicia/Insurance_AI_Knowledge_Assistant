package com.rag.springai.insuranceai.gateway;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

import io.netty.handler.timeout.ReadTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * FASE 34 (F33-010). The audit observed every proxied route answering {@code 500} for fourteen
 * seconds while the backend restarted. These cases fix the mapping that makes the difference
 * between "your request is broken" and "try again shortly".
 */
class UpstreamFailureTranslatingFilterTest {

    private final UpstreamFailureTranslatingFilter filter = new UpstreamFailureTranslatingFilter();

    private static MockServerWebExchange exchange() {
        return MockServerWebExchange.from(MockServerHttpRequest.post("/api/chat").build());
    }

    private Throwable errorFrom(Throwable upstreamFailure) {
        Throwable[] captured = new Throwable[1];
        StepVerifier.create(filter.filter(exchange(), ex -> Mono.error(upstreamFailure)))
                .consumeErrorWith(error -> captured[0] = error)
                .verify();
        return captured[0];
    }

    @Test
    void anUnreachableUpstreamBecomesServiceUnavailable() {
        ResponseStatusException translated = assertInstanceOf(ResponseStatusException.class,
                errorFrom(new ConnectException("Connection refused")));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, translated.getStatusCode());
    }

    /**
     * Reactor Netty wraps the refused connection rather than throwing it directly, so recognising
     * only the top-level type would have left the real incident reporting 500.
     */
    @Test
    void aWrappedConnectExceptionIsStillRecognised() {
        ResponseStatusException translated = assertInstanceOf(ResponseStatusException.class,
                errorFrom(new IllegalStateException("proxy failed", new ConnectException("Connection refused"))));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, translated.getStatusCode());
    }

    @Test
    void aReadTimeoutBecomesGatewayTimeout() {
        ResponseStatusException translated = assertInstanceOf(ResponseStatusException.class,
                errorFrom(ReadTimeoutException.INSTANCE));

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, translated.getStatusCode());
    }

    @Test
    void aResponseTimeoutBecomesGatewayTimeout() {
        ResponseStatusException translated = assertInstanceOf(ResponseStatusException.class,
                errorFrom(new TimeoutException("response timeout")));

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, translated.getStatusCode());
    }

    /**
     * The narrowness is the point: translating anything else would hide real faults behind a
     * status that tells clients to keep retrying.
     */
    @Test
    void anyOtherFailureKeepsItsOwnMeaning() {
        IllegalArgumentException original = new IllegalArgumentException("something genuinely wrong");

        assertSame(original, errorFrom(original));
    }

    @Test
    void anExplicitStatusFromFurtherUpIsNeverRewritten() {
        ResponseStatusException original = new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);

        assertSame(original, errorFrom(original));
    }
}
