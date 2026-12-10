/**
 * Use cases for document registration, versioning, and ingestion pipeline orchestration:
 * {@link com.rag.springai.insuranceai.application.document.RegisterDocumentUseCase},
 * {@link com.rag.springai.insuranceai.application.document.AddDocumentVersionUseCase}
 * and {@link com.rag.springai.insuranceai.application.document.ProcessDocumentVersionUseCase}
 *. Wired to Spring as {@code @Service}
 * beans now that real outbound adapters exist to inject.
 */
package com.rag.springai.insuranceai.application.document;
