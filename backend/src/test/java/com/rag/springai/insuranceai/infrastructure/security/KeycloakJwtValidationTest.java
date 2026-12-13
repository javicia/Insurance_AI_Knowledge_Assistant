package com.rag.springai.insuranceai.infrastructure.security;

import java.util.Map;

import com.rag.springai.insuranceai.TestInfrastructure;
import dasniko.testcontainers.keycloak.KeycloakContainer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * proves {@code SecurityConfiguration#jwtDecoder}'s trust logic against a real
 * Keycloak - not just hand-built {@link Jwt} objects (which {@code SecurityAuthorizationIntegrationTest}
 * uses for authorization-rule coverage, deliberately bypassing signature verification entirely).
 * A real token is obtained from a real token endpoint, decoded successfully; a signature-tampered
 * copy of that exact same token, and the same valid token checked against a deliberately wrong
 * expected issuer, are both genuinely rejected - "reject invalid tokens" is demonstrated, not
 * assumed.
 *
 * <p>Not a {@code @SpringBootTest}: this deliberately does not spin up Postgres/Kafka/the full
 * application context - it only needs the same {@code NimbusJwtDecoder}/validator construction
 * {@code SecurityConfiguration#jwtDecoder} uses, pointed at this test's own Keycloak container.
 */
@Testcontainers
class KeycloakJwtValidationTest {

    // Image and budget come from TestInfrastructure, the single place where every container's
    // version and startup allowance is decided. The budget used to be a literal here while
    // PostgreSQL and Kafka had none at all, which is how Testcontainers' 60 s default went
    // unnoticed on those two until it broke the whole suite.
    //
    // It resolves to 15 minutes, and this service is deliberately NOT capped at the 180 s the
    // other two use, because the measurement says so: this container runs Keycloak's Quarkus
    // augmentation phase at startup, and its own log has said "Quarkus augmentation completed in
    // 594151ms" (9,9 min) while schema initialisation was still running at 685,8 s total. The
    // library's ~1 min default, and any 180 s cap, would kill a startup that was going to
    // succeed rather than stabilise anything.
    //
    // If this machine's augmentation time keeps drifting upward, that drift - not this timeout -
    // is the thing to investigate. Override meanwhile with
    // -Dinsurance-ai.test.startup-timeout.keycloak=20m (see docs/testing/TESTCONTAINERS.md).
    private static final KeycloakContainer KEYCLOAK = new KeycloakContainer(TestInfrastructure.KEYCLOAK_IMAGE)
            .withCopyFileToContainer(MountableFile.forClasspathResource("keycloak/realm-export-test.json"),
                    "/opt/keycloak/data/import/realm-export-test.json")
            .withStartupTimeout(TestInfrastructure.keycloakStartupTimeout());

    @BeforeAll
    static void startKeycloak() {
        KEYCLOAK.start();
    }

    @AfterAll
    static void stopKeycloak() {
        KEYCLOAK.stop();
    }

    private String realIssuer() {
        // The library's own dedicated accessor, not manual string concatenation on
        // getAuthServerUrl() - that first attempt produced a malformed URL (missing separator
        // between the authority and path), since getAuthServerUrl() does not end in a trailing
        // slash the way it was assumed to.
        return KEYCLOAK.getIssuerUrl("insurance-ai-test");
    }

    private String jwkSetUri() {
        return realIssuer() + "/protocol/openid-connect/certs";
    }

    private JwtDecoder decoderExpectingIssuer(String expectedIssuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri()).build();
        OAuth2TokenValidator<Jwt> withTimestamp = new JwtTimestampValidator();
        OAuth2TokenValidator<Jwt> withIssuer = new JwtClaimValidator<>("iss", expectedIssuer::equals);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(), withTimestamp,
                withIssuer));
        return decoder;
    }

    /**
     * Client Credentials grant (service account), not password grant - deliberately avoids the
     * brief's "no usar password grant salvo justificacion estrictamente necesaria" and, as a
     * side effect, sidesteps Keycloak's per-user required-actions machinery entirely (a service
     * account is not a user session at all), which is all this test actually needs: a genuinely
     * signed token from a real token endpoint, to validate signature/issuer trust - not a real
     * user login flow, which is already covered by the frontend's own OIDC integration.
     */
    private String obtainRealAccessToken() {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", "test-client");
        form.add("client_secret", "test-client-secret");

        RestClient restClient = RestClient.create();
        Map<?, ?> response = restClient.post()
                .uri(realIssuer() + "/protocol/openid-connect/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(Map.class);

        return (String) response.get("access_token");
    }

    @Test
    void aGenuinelyValidTokenFromTheRealIdentityProviderDecodesSuccessfully() {
        String realToken = obtainRealAccessToken();
        JwtDecoder decoder = decoderExpectingIssuer(realIssuer());

        Jwt decoded = assertDoesNotThrow(() -> decoder.decode(realToken));

        assertEquals(realIssuer(), decoded.getIssuer().toString(), "the real token's iss claim must be the realm's own issuer URL");
        assertTrue(decoded.getSubject() != null && !decoded.getSubject().isBlank(),
                "the real token must carry a subject claim identifying the client's service account");
    }

    @Test
    void aTokenWithATamperedSignatureIsRejected() {
        String realToken = obtainRealAccessToken();
        String[] parts = realToken.split("\\.");
        // Flip one character in the signature segment - the header/payload (and therefore the
        // claims an attacker might want to trust) are untouched, only the cryptographic proof is
        // corrupted.
        char[] signatureChars = parts[2].toCharArray();
        signatureChars[0] = signatureChars[0] == 'A' ? 'B' : 'A';
        String tamperedToken = parts[0] + "." + parts[1] + "." + new String(signatureChars);

        JwtDecoder decoder = decoderExpectingIssuer(realIssuer());

        assertThrows(JwtException.class, () -> decoder.decode(tamperedToken));
    }

    @Test
    void aGenuinelyValidTokenIsRejectedWhenTheConfiguredIssuerDoesNotMatch() {
        String realToken = obtainRealAccessToken();
        // Same real token, same real signing keys - only the *expected* issuer is wrong, exactly
        // the scenario InsuranceAiProperties.Security.OAuth2's Javadoc warns about if the
        // internal/external URL split were ever misconfigured.
        JwtDecoder decoder = decoderExpectingIssuer("http://wrong-issuer.example.com/realms/insurance-ai-test");

        assertThrows(JwtException.class, () -> decoder.decode(realToken));
    }
}
