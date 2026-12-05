package com.rag.springai.insuranceai.gateway;

import java.net.ConnectException;
import java.util.concurrent.TimeoutException;

import io.netty.handler.timeout.ReadTimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Translates "the backend could not be reached" into the status that actually says so (FASE 34,
 * F33-010).
 *
 * <p><b>The incident.</b> During the FASE 33 audit every authenticated route the gateway proxies
 * answered {@code 500} for roughly fourteen seconds, while an unauthenticated request still
 * answered {@code 401} and an unmapped path still answered {@code 404} - so the gateway itself was
 * healthy and only the proxied hop was failing. Jaeger later confirmed the cause: the backend
 * container restarted between 22:04:26 and 22:05:13 UTC and the gateway received
 * {@code Connection refused}. It was not saturation.
 *
 * <p><b>Why the status matters.</b> {@code 500} asserts that the request itself is broken, so a
 * client should not retry it and a UI should report a defect. The truth was the opposite: the
 * request was fine and would have succeeded moments later. {@code 503} (and {@code 504} for a
 * model taking longer than the response timeout) is what lets a browser offer a retry, a load
 * balancer stop sending traffic, and an alerting rule tell a deploy apart from a bug.
 *
 * <p>Deliberately narrow: only an unreachable upstream and a read timeout are translated. Any
 * other failure keeps whatever status it had, because converting unknown errors into "temporarily
 * unavailable" would hide real faults behind a status that invites a retry forever.
 */
@Component
public class UpstreamFailureTranslatingFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(UpstreamFailureTranslatingFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return chain.filter(exchange).onErrorMap(throwable -> !(throwable instanceof ResponseStatusException),
                throwable -> translate(exchange, throwable));
    }

    private Throwable translate(ServerWebExchange exchange, Throwable throwable) {
        String path = exchange.getRequest().getPath().value();
        if (hasCause(throwable, ConnectException.class)) {
            log.warn("Upstream unreachable for {} - answering 503", path);
            return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The service is temporarily unavailable.", throwable);
        }
        if (hasCause(throwable, ReadTimeoutException.class) || hasCause(throwable, TimeoutException.class)) {
            log.warn("Upstream timed out for {} - answering 504", path);
            return new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT,
                    "The service took too long to respond.", throwable);
        }
        return throwable;
    }

    /**
     * Walks the cause chain: Reactor Netty reports a refused connection as its own
     * {@code AnnotatedConnectException} (a {@link ConnectException} subclass) but frequently wraps
     * it, so the top-level type alone is not enough to recognise either condition.
     */
    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (type.isInstance(current)) {
                return true;
            }
            if (current.getCause() == current) {
                return false;
            }
        }
        return false;
    }

    /**
     * After the routing filter has run and failed, but inside every filter that only observes the
     * exchange - this must see the error the proxy hop produced, which means being the outermost
     * of the error-handling filters.
     */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
