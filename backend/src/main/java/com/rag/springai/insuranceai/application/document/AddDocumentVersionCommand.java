package com.rag.springai.insuranceai.application.document;

import com.rag.springai.insuranceai.domain.document.DocumentId;
import com.rag.springai.insuranceai.domain.document.EffectivePeriod;
import com.rag.springai.insuranceai.domain.document.VersionNumber;

import java.util.Arrays;
import java.util.Objects;

/**
 * Adds a new version to an already-registered {@code Document}.
 *
 * <p>The three object methods are written out for the same reason as in
 * {@link RegisterDocumentCommand}: a record holding a {@code byte[]} gets generated versions that
 * compare the array by reference, so byte-identical content reports itself unequal, and
 * {@code toString()} prints an address instead of a size. The content length is logged, never the
 * bytes - this carries an uploaded document.
 */
public record AddDocumentVersionCommand(DocumentId documentId, VersionNumber versionNumber, byte[] content,
        EffectivePeriod effectivePeriod) {

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AddDocumentVersionCommand(
                DocumentId otherId, VersionNumber otherVersion, byte[] otherContent,
                EffectivePeriod otherPeriod))) {
            return false;
        }
        return Objects.equals(documentId, otherId)
                && Objects.equals(versionNumber, otherVersion)
                && Arrays.equals(content, otherContent)
                && Objects.equals(effectivePeriod, otherPeriod);
    }

    @Override
    public int hashCode() {
        return 31 * Objects.hash(documentId, versionNumber, effectivePeriod)
                + Arrays.hashCode(content);
    }

    @Override
    public String toString() {
        return "AddDocumentVersionCommand[documentId=" + documentId
                + ", versionNumber=" + versionNumber
                + ", contentBytes=" + (content == null ? 0 : content.length)
                + ", effectivePeriod=" + effectivePeriod + "]";
    }
}
