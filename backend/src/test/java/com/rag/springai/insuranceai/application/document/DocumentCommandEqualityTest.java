package com.rag.springai.insuranceai.application.document;

import com.rag.springai.insuranceai.domain.document.DocumentId;
import com.rag.springai.insuranceai.domain.document.DocumentClassification;
import com.rag.springai.insuranceai.domain.document.DocumentMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentType;
import com.rag.springai.insuranceai.domain.document.EffectivePeriod;
import com.rag.springai.insuranceai.domain.document.VersionNumber;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The hand-written object methods on the two document commands.
 *
 * <p>Both records carry a {@code byte[]}, and a record's generated {@code equals} compares an
 * array by <b>reference</b>. Two commands holding byte-identical content therefore reported
 * themselves unequal, and {@code toString()} printed an array address. Neither throws, which is
 * what makes it worth pinning: the defect is silent, so only an assertion catches a regression.
 *
 * <p>{@code toString()} is asserted to carry the content <em>length</em> and never the bytes.
 * These commands hold uploaded insurance documents, and a command logged whole is how document
 * content reaches log aggregation.
 */
class DocumentCommandEqualityTest {

    private static final Instant FROM = Instant.parse("2026-01-01T00:00:00Z");

    private static RegisterDocumentCommand register(String name, byte[] content) {
        return new RegisterDocumentCommand(name, DocumentType.POLICY,
                new DocumentMetadata("auto", "ES", "es", DocumentClassification.INTERNAL,
                        "condiciones-generales.pdf"), content, FROM);
    }

    private static AddDocumentVersionCommand addVersion(byte[] content) {
        return new AddDocumentVersionCommand(DocumentId.generate(), VersionNumber.of(2, 0), content,
                EffectivePeriod.startingAt(FROM));
    }

    @Test
    void registerCommandsWithByteIdenticalContentAreEqual() {
        var first = register("Condiciones", new byte[] {1, 2, 3});
        // A DIFFERENT array object holding the same bytes - the whole point. Reusing the same
        // reference would pass even with the generated equals and prove nothing.
        var second = register("Condiciones", new byte[] {1, 2, 3});

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode(),
                "hashCode debe seguir a equals o los conjuntos y mapas se rompen");
    }

    @Test
    void registerCommandsDifferingOnlyInContentAreNotEqual() {
        assertNotEquals(register("Condiciones", new byte[] {1, 2, 3}),
                register("Condiciones", new byte[] {1, 2, 4}));
    }

    @Test
    void registerCommandsDifferingInAnyOtherFieldAreNotEqual() {
        assertNotEquals(register("Condiciones", new byte[] {1}),
                register("Exclusiones", new byte[] {1}));
    }

    @Test
    void addVersionCommandsWithByteIdenticalContentAreEqual() {
        var content = new byte[] {9, 8, 7};
        var id = DocumentId.generate();
        var version = VersionNumber.of(2, 0);
        var period = EffectivePeriod.startingAt(FROM);

        var first = new AddDocumentVersionCommand(id, version, content.clone(), period);
        var second = new AddDocumentVersionCommand(id, version, content.clone(), period);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
    }

    @Test
    void addVersionCommandsDifferingOnlyInContentAreNotEqual() {
        var id = DocumentId.generate();
        var version = VersionNumber.of(2, 0);
        var period = EffectivePeriod.startingAt(FROM);

        assertNotEquals(new AddDocumentVersionCommand(id, version, new byte[] {1}, period),
                new AddDocumentVersionCommand(id, version, new byte[] {2}, period));
    }

    @Test
    void neitherCommandEqualsAnUnrelatedObjectOrNull() {
        var command = register("Condiciones", new byte[] {1});

        assertNotEquals("Condiciones", command);
        assertNotEquals(null, command);
        assertEquals(command, command);
    }

    @Test
    void toStringReportsTheContentLengthAndNeverTheBytes() {
        // A recognisable byte so its decimal form can be searched for in the output.
        var text = register("Condiciones", new byte[] {42, 42, 42}).toString();

        assertTrue(text.contains("contentBytes=3"), () -> "debe indicar el tamano: " + text);
        assertFalse(text.contains("[B@"), () -> "no debe imprimir la direccion del array: " + text);
        assertFalse(text.contains("42"), () -> "no debe imprimir el contenido: " + text);
    }

    @Test
    void addVersionToStringAlsoReportsLengthOnly() {
        var text = addVersion(new byte[] {7, 7}).toString();

        assertTrue(text.contains("contentBytes=2"), () -> text);
        assertFalse(text.contains("[B@"), () -> text);
    }

    /** A null array must not make the object methods throw. */
    @Test
    void nullContentIsHandledWithoutThrowing() {
        var first = register("Condiciones", null);
        var second = register("Condiciones", null);

        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertTrue(first.toString().contains("contentBytes=0"));
        assertNotEquals(first, register("Condiciones", new byte[] {1}));
    }
}
