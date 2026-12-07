package com.rag.springai.insuranceai.ports.outbound;

import com.rag.springai.insuranceai.domain.security.SecurityEvent;

/**
 * Emits a {@link SecurityEvent} to wherever security events are collected (FASE 23). The
 * application layer depends only on this port, never on the concrete sink (structured JSON
 * logger today - see {@code infrastructure.security.SecurityEventLogger}), matching every other
 * outbound port in this codebase (ADR-001).
 */
public interface SecurityEventPort {

    void log(SecurityEvent event);

    /**
     * Who is making the current request, or {@code null} when nobody is authenticated
     * (FASE 35, bloque 13).
     *
     * <p><b>Why this lives on the port.</b> The application layer has to stamp security events
     * with a principal, but "who is calling" is ambient request state owned by the security
     * framework. Until this phase {@code AskInsuranceKnowledgeUseCase} read it directly from
     * Spring Security's {@code SecurityContextHolder} - the single place in the whole application
     * layer that imported a framework type, and therefore the one crack in an otherwise clean
     * hexagonal boundary (the domain's 75 files import nothing but {@code com.rag} and
     * {@code java.*}).
     *
     * <p>Two alternatives were rejected. A separate {@code CurrentPrincipalPort} would have meant
     * a fifteenth constructor parameter on a use case that already takes fourteen - fixing a
     * boundary by worsening a readability smell. Letting the sink silently fill in a null
     * {@code principalId} would have made the logged event differ from the event the caller
     * built, which is the kind of hidden mutation that costs an hour to debug later. Asking the
     * collaborator the application already holds costs nothing and keeps the framework on the
     * infrastructure side of the line.
     *
     * <p>{@code null} rather than {@code Optional} to match {@link SecurityEvent#principalId()},
     * which is nullable for exactly the same reason: unauthenticated requests are normal, and a
     * refused one still has to be logged.
     */
    String currentPrincipalId();
}
