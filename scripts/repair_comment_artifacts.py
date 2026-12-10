"""Repairs the comments the global phase-stripping rewrote badly.

Removing the phase labels was right; doing it with blanket regular expressions was not. The
substitutions left Spanish filler inside English sentences ("una medicion anterior detecto that
15,7 % of grounded answers..."), dangling fragments ("it ran for and"), empty parentheticals
("(brief section 33, )") and one case where a vague phrase replaced a concrete referent
("generation of ese trabajo" instead of "structured generation").

Every pair below was read in context and written by hand - that is the point. A second blanket
pass would repeat the original mistake.

USAGE
    python scripts/repair_comment_artifacts.py --apply
"""

from __future__ import annotations

import argparse
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

# (file, exact text to find, replacement). Reviewed individually against the surrounding prose.
REPAIRS: list[tuple[str, str, str]] = [
    # Empty parenthetical left by removing a phase label from a list.
    ("backend/src/main/java/com/rag/springai/insuranceai/adapters/inbound/kafka/DocumentProcessedEventListener.java",
     "(brief section 33, ):", "(brief section 33):"),
    # Spanish filler inside English sentences: the subject was "FASE NN measured/found".
    ("backend/src/main/java/com/rag/springai/insuranceai/adapters/outbound/embeddings/OllamaEmbeddingModelAdapter.java",
     "That independence is the whole point: una medicion anterior detecto that a local {@code bge-m3}",
     "That independence is the whole point: an earlier measurement showed that a local {@code bge-m3}"),
    ("backend/src/main/java/com/rag/springai/insuranceai/adapters/outbound/embeddings/OllamaEmbeddingModelAdapter.java",
     "period pays a model load that una medicion anterior detecto at <b>33 seconds</b>",
     "period pays a model load measured at <b>33 seconds</b>"),
    ("backend/src/main/java/com/rag/springai/insuranceai/application/rag/AskInsuranceKnowledgeUseCase.java",
     "Closes three of the four false groundings una medicion anterior detecto: a credential",
     "Closes three of the four false groundings measured earlier: a credential"),
    ("backend/src/main/java/com/rag/springai/insuranceai/application/rag/NumericClaimVerifier.java",
     "<p><b>The defect this closes, measured.</b> una medicion anterior encontro that <b>15,7 %</b>",
     "<p><b>The defect this closes, measured.</b> An earlier measurement found that <b>15,7 %</b>"),
    ("backend/src/test/java/com/rag/springai/insuranceai/application/rag/NumericClaimVerifierTest.java",
     "una medicion anterior detecto", "An earlier measurement recorded"),
    ("backend/src/test/java/com/rag/springai/insuranceai/application/rag/NumericClaimVerifierTest.java",
     "una medicion anterior encontro", "An earlier measurement found"),
    # A vague phrase replaced a concrete referent. "bloque 7" meant structured generation.
    ("backend/src/test/java/com/rag/springai/insuranceai/application/rag/OperandGroundingAcceptanceTest.java",
     "generation of ese trabajo, where the", "structured generation, where the"),
    ("backend/src/test/java/com/rag/springai/insuranceai/application/rag/OperandGroundingAcceptanceTest.java",
     "Closing it properly needs the structured\n     * generation of ese trabajo",
     "Closing it properly needs structured\n     * generation"),
    # `registro` is Spanish for "record" but the sentence is English and means the audit trail.
    ("backend/src/test/java/com/rag/springai/insuranceai/pipeline/DocumentarySecurityRealModelIntegrationTest.java",
     "claim, and recorded in the registro.", "claim, and recorded in the audit trail."),
    # The deletion removed the object of the sentence.
    ("backend/src/test/java/com/rag/springai/insuranceai/pipeline/DocumentarySecurityRealModelIntegrationTest.java",
     "It is not disabled: it ran for and",
     "It is not disabled: it ran for the recorded measurement and"),
    # `[bloque3]` is a literal the test prints; the comment must name the real marker.
    ("backend/src/test/java/com/rag/springai/insuranceai/pipeline/DocumentarySecurityRealModelIntegrationTest.java",
     "La linea [ese trabajo] de arriba es la evidencia.",
     "La linea de diagnostico de arriba es la evidencia."),
    ("backend/src/test/java/com/rag/springai/insuranceai/application/rag/InsuranceLineClassifierBuiltInDatasetTest.java",
     "was not the verifiers added in ese trabajo", "was not the verifiers added alongside it"),
    ("backend/src/main/java/com/rag/springai/insuranceai/application/rag/InsuranceLineClassifier.java",
     "of 67/68 and <em>no abstention in the logs</em>, which ruled out the verifiers of ese trabajo",
     "of 67/68 and <em>no abstention in the logs</em>, which ruled out the verifiers"),
]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--apply", action="store_true")
    args = ap.parse_args()

    applied = missed = 0
    for rel, find, replace in REPAIRS:
        path = REPO / rel
        if not path.exists():
            print(f"AUSENTE {rel}")
            missed += 1
            continue
        text = path.read_text(encoding="utf-8")
        if find not in text:
            print(f"NO ENCONTRADO en {Path(rel).name}: {find[:60]!r}")
            missed += 1
            continue
        if args.apply:
            path.write_text(text.replace(find, replace), encoding="utf-8")
        applied += 1

    print(f"\n{'aplicadas' if args.apply else 'coincidentes'}: {applied}/{len(REPAIRS)}"
          f"   sin coincidencia: {missed}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
