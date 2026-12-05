package com.rag.springai.insuranceai.pipeline;

import com.rag.springai.insuranceai.DatabaseCleanupExtension;
import com.rag.springai.insuranceai.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * FASE 34 (F33-006, F33-016). The FASE 33 audit called {@code POST /api/chat} with an empty, a
 * whitespace-only and an absent question, and got {@code 500 INTERNAL_ERROR} for all three: the
 * only check was {@code AskInsuranceKnowledgeCommand}'s constructor guard, whose
 * {@code IllegalArgumentException} fell through to the generic handler. It also sent a 6.000
 * character question and got {@code 200}.
 *
 * <p>Run against the real MVC stack rather than a unit test on the record, because what was
 * defective is the HTTP contract - the status code a client receives - and that depends on
 * validation being wired at all (the project had no validation provider on the classpath until
 * this phase), on {@code @Valid} being present, and on {@code GlobalExceptionHandler}'s mapping.
 * None of those three are observable from the DTO alone.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(DatabaseCleanupExtension.class)
class ChatRequestValidationIntegrationTest {

    private static final int MAX_QUESTION_LENGTH = 2000;

    @Autowired
    private MockMvc mockMvc;

    private static RequestPostProcessor chatReader() {
        return jwt().authorities(new SimpleGrantedAuthority("CHAT_READ"));
    }

    private void expectBadRequest(String body) throws Exception {
        mockMvc.perform(post("/api/chat").with(chatReader()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                // The error contract never echoes request content back, and always carries the
                // trace id that correlates the rejection with the server-side log.
                .andExpect(jsonPath("$.traceId").exists());
    }

    @Test
    void anEmptyQuestionIsRejectedAsABadRequest() throws Exception {
        expectBadRequest("{\"question\":\"\"}");
    }

    @Test
    void aWhitespaceOnlyQuestionIsRejectedAsABadRequest() throws Exception {
        expectBadRequest("{\"question\":\"   \"}");
    }

    @Test
    void anAbsentQuestionIsRejectedAsABadRequest() throws Exception {
        expectBadRequest("{}");
    }

    @Test
    void aQuestionLongerThanTheLimitIsRejectedAsABadRequest() throws Exception {
        expectBadRequest("{\"question\":\"" + "a".repeat(MAX_QUESTION_LENGTH + 1) + "\"}");
    }

    /**
     * The limit itself must remain usable - an off-by-one here would silently reject the longest
     * legitimate question, which no client could distinguish from the defect being fixed.
     */
    @Test
    void aQuestionExactlyAtTheLimitIsAccepted() throws Exception {
        mockMvc.perform(post("/api/chat").with(chatReader()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"" + "a".repeat(MAX_QUESTION_LENGTH) + "\"}")).andExpect(status().isOk());
    }

    /**
     * Positive control: validation must not have made the endpoint reject normal traffic. Without
     * this, every assertion above would still pass if {@code @Valid} rejected everything.
     */
    @Test
    void anOrdinaryQuestionStillReachesThePipeline() throws Exception {
        mockMvc.perform(post("/api/chat").with(chatReader()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"¿Qué cubre el seguro de hogar?\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.grounding.status").exists());
    }
}
