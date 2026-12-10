/**
 * Outbound ports (driven side): repository, vector search, embedding, LLM provider and
 * messaging contracts, implemented by outbound adapters. Populated incrementally as each
 * bounded context is implemented (see {@code PROJECT_DISCOVERY.md} delivery plan):
 * {@link com.rag.springai.insuranceai.ports.outbound.DocumentRepository},
 * document-processing and messaging ports,
 * {@link com.rag.springai.insuranceai.ports.outbound.EmbeddingModelPort},
 * {@link com.rag.springai.insuranceai.ports.outbound.VectorSearchPort},
 * {@link com.rag.springai.insuranceai.ports.outbound.VectorIndexPort} and
 * {@link com.rag.springai.insuranceai.ports.outbound.LlmProvider},
 * {@link com.rag.springai.insuranceai.ports.outbound.LexicalSearchPort} and
 * {@link com.rag.springai.insuranceai.ports.outbound.RerankerPort}.
 */
package com.rag.springai.insuranceai.ports.outbound;
