package com.rag.springai.insuranceai.application.document;

import com.rag.springai.insuranceai.domain.document.DocumentMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentType;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;

/**
 * Registers a new {@code Document} together with its first {@code DocumentVersion}. Carries
 * raw content bytes so the use case can compute the {@code ContentHash} itself - callers never
 * compute hashes independently (brief section 6).
 *
 * <p><b>Why the three object methods are written out.</b> A record holding a {@code byte[]} gets
 * generated versions that compare the array by <em>reference</em>, so two commands carrying
 * byte-identical content report themselves unequal, and {@code toString()} prints an address.
 * Both are quietly wrong rather than loudly broken, which is the dangerous kind.
 *
 * <p>{@code toString()} prints the content <b>length</b> and never the bytes, deliberately: this
 * object carries an uploaded insurance document, and a command landing whole in a log line is
 * how document content leaks into log aggregation.
 */
public record RegisterDocumentCommand(String name, DocumentType type, DocumentMetadata metadata, byte[] content,
        Instant effectiveFrom) {

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof RegisterDocumentCommand(
                String otherName, DocumentType otherType, DocumentMetadata otherMetadata,
                byte[] otherContent, Instant otherFrom))) {
            return false;
        }
        return Objects.equals(name, otherName)
                && type == otherType
                && Objects.equals(metadata, otherMetadata)
                && Arrays.equals(content, otherContent)
                && Objects.equals(effectiveFrom, otherFrom);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(name, type, metadata, effectiveFrom) + Arrays.hashCode(content);
    }

    @Override
    public String toString() {
        return "RegisterDocumentCommand[name=" + name + ", type=" + type
                + ", metadata=" + metadata
                + ", contentBytes=" + (content == null ? 0 : content.length)
                + ", effectiveFrom=" + effectiveFrom + "]";
    }
}
