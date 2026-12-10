package com.rag.springai.insuranceai.adapters.shared.messaging;

/**
 * Wire payload for the {@code insurance.document.embedded} Kafka topic (the first
 * event that actually uses this topic name, previously reserved but unused since ).
 */
public record DocumentEmbeddedEvent(String documentId, String documentVersionId, int chunkCount) {
}
