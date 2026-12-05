package com.rag.springai.insuranceai.adapters.inbound.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * {@code filters} is optional (FASE 6, brief section 26/27) - a plain {@code {"question": "..."}}
 * body (FASE 5's original contract) still works, since a missing JSON field deserializes to
 * {@code null} and {@link ChatController} treats that as "no restriction".
 *
 * <p><b>FASE 34 (F33-006, F33-016).</b> The constraints below are the API's own contract, not a
 * duplicate of the UI's. {@code AskInsuranceKnowledgeCommand} already rejected a blank question,
 * but with an {@link IllegalArgumentException} raised in the application layer, which reaches the
 * caller as {@code 500 INTERNAL_ERROR} - the audit reproduced that with {@code {"question":""}},
 * {@code {"question":"   "}} and {@code {}}. Answering 500 tells a client the server is broken and
 * pollutes real server-fault alerting, when in fact their request was malformed. Declaring the
 * rule here lets the framework reject it before any use case runs, and
 * {@code GlobalExceptionHandler} already maps the resulting violation to {@code 400}.
 *
 * <p>The length cap closes F33-016 (a 6.000-character question was accepted with {@code 200}).
 * 2.000 characters is generous for a question about documentation - the whole retrieved-context
 * budget is 6.000 characters - while bounding what gets embedded, logged, audited and sent to the
 * model. It bounds the input's size only: {@code InputGuardService} remains responsible for what
 * the text says.
 */
record ChatRequest(
        @NotBlank(message = "question must not be blank") @Size(max = MAX_QUESTION_LENGTH) String question,
        ChatFilterRequest filters) {

    /** Mirrored by the Angular composer's own {@code maxlength}, so the UI cannot submit a 400. */
    static final int MAX_QUESTION_LENGTH = 2000;
}
