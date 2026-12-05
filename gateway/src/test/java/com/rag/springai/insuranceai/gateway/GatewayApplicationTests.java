package com.rag.springai.insuranceai.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;

/** Proves the gateway's real application.yaml (routes, CORS) loads into a working context. */
@SpringBootTest
class GatewayApplicationTests {

    @Autowired
    private RouteLocator routeLocator;

    @Test
    void contextLoads() {
    }

    /**
     * A real bug slipped past this test suite for a while: the routes block in application.yaml
     * was nested under a custom {@code insurance-ai:} key instead of {@code spring.cloud.gateway},
     * so Spring Cloud Gateway silently registered zero routes and every request 404'd - caught only
     * by manually curling the live gateway, not by any automated test, since {@link #contextLoads()}
     * only proves the context starts, not that the property tree actually bound into routes. This
     * test asserts the route table directly so a repeat of that specific mistake fails the build.
     */
    @Test
    void everyExplicitRouteIsRegistered() {
        List<Route> routes = routeLocator.getRoutes().collectList().block();
        Set<String> ids = routes.stream().map(Route::getId).collect(Collectors.toSet());
        // `health` was added in FASE 34 (F33-003): the health badge polled a path no edge route
        // matched, so it received the Angular index.html with HTTP 200 and read "AI System
        // Unavailable" permanently. Asserted exactly, not as a subset, so a route silently
        // disappearing still fails this test.
        assertThat(ids).containsExactlyInAnyOrder("health", "chat", "documents", "governance", "audit",
                "evaluation");
    }
}
