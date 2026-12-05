package com.rag.springai.insuranceai.infrastructure.observability;

import com.rag.springai.insuranceai.application.configuration.InsuranceAiProperties;
import com.rag.springai.insuranceai.domain.rag.EmbeddingModelDescriptor;
import com.rag.springai.insuranceai.ports.outbound.EmbeddingModelPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.info.Info;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Publishes which build and which models are actually serving requests, under
 * {@code /actuator/info} (FASE 34).
 *
 * <p><b>Why this exists.</b> The FASE 33 functional audit could not tell whether the running
 * container held the code the repository contained, and it was right to be suspicious: the
 * deployment was running {@code INSURANCE_AI_PROVIDER=fake} while the source tree had a fully
 * configured local stack, and separately the embedding provider had silently defaulted to OpenAI.
 * The audit's own root-cause notes had to say "hipótesis (no verificable sin acceso a Docker)".
 * That ambiguity is a defect in its own right: a deployment that cannot state its own identity
 * forces every later investigation to guess.
 *
 * <p>So this reports the three things that were actually in doubt - which commit, which chat
 * model, which embedding model and vector space - sourced from the <b>live beans</b> rather than
 * from configuration. {@code embeddingProvider} and {@code embeddingDimensions} come from
 * {@link EmbeddingModelPort#descriptor()}, which is the adapter that genuinely produces the
 * vectors, so a mismatch between intent and reality shows up here instead of staying hidden.
 *
 * <p><b>What it deliberately does not expose.</b> No connection strings, credentials, tokens,
 * API keys or full environment. Every value below is either a build coordinate or a model/table
 * name - the information an operator needs to answer "what is running?" and nothing that helps
 * an attacker. {@code /actuator/env} and {@code /actuator/configprops} stay unexposed; this adds
 * one narrow, curated surface rather than opening a broad one.
 */
@Component
public class DeploymentIdentityContributor implements InfoContributor {

    private final InsuranceAiProperties properties;
    private final EmbeddingModelPort embeddingModelPort;
    private final String applicationVersion;
    private final String gitCommit;
    private final String buildTime;
    private final String vectorTable;

    public DeploymentIdentityContributor(InsuranceAiProperties properties, EmbeddingModelPort embeddingModelPort,
            @Value("${insurance-ai.build.version:unknown}") String applicationVersion,
            @Value("${insurance-ai.build.commit:unknown}") String gitCommit,
            @Value("${insurance-ai.build.time:unknown}") String buildTime,
            @Value("${insurance-ai.rag.vector-table:vector_store}") String vectorTable) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.embeddingModelPort = Objects.requireNonNull(embeddingModelPort, "embeddingModelPort must not be null");
        this.applicationVersion = applicationVersion;
        this.gitCommit = gitCommit;
        this.buildTime = buildTime;
        this.vectorTable = vectorTable;
    }

    @Override
    public void contribute(Info.Builder builder) {
        EmbeddingModelDescriptor descriptor = embeddingModelPort.descriptor();

        Map<String, Object> deployment = new LinkedHashMap<>();
        deployment.put("applicationVersion", applicationVersion);
        deployment.put("gitCommit", gitCommit);
        deployment.put("buildTime", buildTime);
        // The CHAT provider - the one whose absence produced "[FAKE PROVIDER - not a real LLM
        // call]" in every answer (F33-001).
        deployment.put("chatProvider", properties.ai().provider().name().toLowerCase(java.util.Locale.ROOT));
        // Read from the live adapter, not from the property: this is what makes the value
        // trustworthy. If configuration and reality ever diverge again, they diverge visibly.
        deployment.put("embeddingProvider", descriptor.provider());
        deployment.put("embeddingModel", descriptor.model());
        deployment.put("embeddingModelVersion", descriptor.modelVersion());
        deployment.put("embeddingDimensions", descriptor.dimensions());
        deployment.put("similarityMetric", descriptor.similarityMetric().name());
        // Which vector space is being queried. A 1024-dim model against the 1536-dim
        // `vector_store` would return nothing at all, so this pair is the single most useful
        // thing to see side by side.
        deployment.put("vectorStoreIdentity", vectorTable + " (" + descriptor.dimensions() + "d)");

        builder.withDetail("deployment", deployment);
    }
}
