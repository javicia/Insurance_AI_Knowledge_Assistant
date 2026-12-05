package com.rag.springai.insuranceai.application.shared.exception;

/**
 * A use case was asked about something that does not exist (FASE 34, F33-017).
 *
 * <p>Previously every {@code ...NotFoundException} extended {@link ApplicationException} directly,
 * so the REST layer answered {@code 422 Unprocessable Entity} - the status for a request that is
 * understood but cannot be carried out. The audit reproduced it on
 * {@code GET /api/evaluation/runs/{id}} with an id that does not exist. A request for an absent
 * resource is the textbook {@code 404}, and the distinction is not cosmetic: a client cannot tell
 * "this id is gone" from "this operation is currently impossible" when both answer 422, and
 * neither can a cache or a monitoring rule.
 *
 * <p>Subclassing rather than per-exception handlers so that the answer is the same for every
 * absent resource - a document, a version, a model, a prompt, a risk assessment, an audit record,
 * an AI system or an evaluation run - instead of depending on which handler someone remembered to
 * register.
 */
public abstract class ResourceNotFoundException extends ApplicationException {

    protected ResourceNotFoundException(String errorCode, String message) {
        super(errorCode, message);
    }
}
