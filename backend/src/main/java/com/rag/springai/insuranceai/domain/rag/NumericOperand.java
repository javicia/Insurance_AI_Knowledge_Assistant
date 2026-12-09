package com.rag.springai.insuranceai.domain.rag;

import java.util.Objects;

/**
 * A number together with what it <em>means</em>: its role in an insurance calculation and where
 * it came from (FASE 36, bloque O2).
 *
 * <p><b>The defect this type exists to close, measured on the deployed system.</b> Asked
 * <em>"con una franquicia de 600 € y un daño peritado de 5.000 €, ¿cuál es la indemnización?"</em>
 * (correct: 4.400 €), the assistant answered:
 *
 * <blockquote>"se aplica el límite de 5.000 € […] lo que deja un saldo de 5.000 − 300 =
 * <b>4.700 €</b> (aplicando la franquicia de <b>300 €</b>)"</blockquote>
 *
 * <p>and {@link NumericClaimVerifier} <b>accepted it</b>. Not through a bug: 300 € really is in
 * the retrieved conditions, so 5.000 − 300 really is derivable from the evidence. The verifier
 * compared <em>values</em>, and by that standard the answer was sound. What it could not see is
 * that 300 € is the deductible of a <em>different</em> policy variant, and the user had supplied
 * their own.
 *
 * <p>So the missing information was never arithmetic. It was that a figure has a <b>role</b>
 * (deductible, assessed damage, market value, limit) and a <b>provenance</b> (the asker said it,
 * the contract says it, we computed it), and that substituting one role's value for another's is
 * wrong even when the subtraction is right. A verifier that only knows values cannot express that
 * objection; this record makes it expressible.
 *
 * <p><b>Deliberately not a pricing engine.</b> The brief forbids building one, and it would be
 * outside an informational assistant's remit. There is no premium, no tariff, no risk factor here
 * - only the handful of quantities the curated corpus actually states and the dataset actually
 * asks about. {@link Role} is closed for that reason: an unrecognised quantity becomes
 * {@link Role#UNKNOWN} and is handled conservatively rather than guessed into a role it may not
 * have.
 */
public record NumericOperand(NumericFigure figure, Role role, Provenance provenance,
        String sourceReference) {

    /**
     * What a quantity is, in the vocabulary the corpus uses.
     *
     * <p>Only roles that change the arithmetic are modelled. {@code UNKNOWN} is not a failure
     * state and is expected to be the commonest value: most figures in a passage are incidental,
     * and inventing a role for them is precisely the guess this type exists to avoid.
     */
    public enum Role {
        /** Franquicia - the amount the insured bears in each claim. */
        DEDUCTIBLE,
        /** Daño peritado - the assessed cost of the damage. */
        ASSESSED_DAMAGE,
        /** Valor venal - the vehicle's market value. */
        MARKET_VALUE,
        /** Coste de reparación. */
        REPAIR_COST,
        /** Límite o sublímite de indemnización por cobertura o siniestro. */
        COVERAGE_LIMIT,
        /** Umbral porcentual documentado, p. ej. el 75 % de pérdida total. */
        THRESHOLD_PERCENT,
        /** Indemnización - a RESULT, never an input. */
        INDEMNITY,
        /** A quantity whose role could not be read from the surrounding text. */
        UNKNOWN
    }

    /**
     * Where a quantity came from. This is what makes a conflict detectable: the same role arriving
     * from {@link #USER_SUPPLIED} and {@link #CONTRACT_RETRIEVED} with different values is the
     * situation that produced the 4.700 € answer.
     */
    public enum Provenance {
        /** Stated by the user in the question - a hypothesis they are entitled to pose. */
        USER_SUPPLIED,
        /** Read from a retrieved contractual passage. */
        CONTRACT_RETRIEVED,
        /** A constant of a documented business rule (the 75 % total-loss threshold). */
        BUSINESS_RULE_CONSTANT,
        /** Produced by this application's own deterministic arithmetic. */
        CALCULATED,
        /** Provenance not established. */
        UNKNOWN
    }

    public NumericOperand {
        Objects.requireNonNull(figure, "figure must not be null");
        Objects.requireNonNull(role, "role must not be null");
        Objects.requireNonNull(provenance, "provenance must not be null");
        sourceReference = sourceReference == null ? "" : sourceReference;
    }

    public static NumericOperand of(NumericFigure figure, Role role, Provenance provenance) {
        return new NumericOperand(figure, role, provenance, "");
    }

    /**
     * Whether this and {@code other} are the same role filled with different quantities - the
     * shape of a genuine contradiction.
     *
     * <p>{@link Role#UNKNOWN} never conflicts with anything. Two unroled figures differing in
     * value is the normal state of any document and reporting it would bury real findings, which
     * is the same reasoning that keeps bare counts out of {@link NumericFigure#isMaterial()}.
     */
    public boolean conflictsWith(NumericOperand other) {
        if (other == null || role == Role.UNKNOWN || other.role() != role) {
            return false;
        }
        // Same unit only, and this is a correction of a measured defect rather than a
        // precaution. The first version compared with NumericFigure#matches alone, which is
        // false whenever the units differ - so a 9.000 € market value "conflicted" with a 15 %
        // figure that happened to sit near the same cue, and one real question produced fourteen
        // conflicts including `DEDUCTIBLE: 300 € vs 20 %`. A quantity in another unit is not a
        // contradicting value for this role; it is evidence the role was misread, and acting on
        // it manufactures contradictions out of noise.
        if (figure.unit() != other.figure().unit()) {
            return false;
        }
        return !figure.matches(other.figure());
    }

    public boolean hasRole(Role candidate) {
        return role == candidate;
    }

    @Override
    public String toString() {
        return figure + " [" + role + " / " + provenance + "]";
    }
}
