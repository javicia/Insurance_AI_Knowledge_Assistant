"""Checks whether the 255-case dataset expects documents the product no longer retrieves.

WHY
---
FASE 36 block 3 isolated eleven test fixtures from retrieval, and the Chrome suite then showed
what that can do to a test written earlier: `03-assistant.spec.ts` asserted a grounded answer
for "Is water damage from a burst pipe covered?", whose ONLY supporting chunks live in two of
those eleven files. The assertion was asking the product to ground an answer on documents it
is now required to ignore.

The same trap applies to the 255-case benchmark, and with real consequences for the numbers:
the FASE 36 run regressed classification from 0,9725 to 0,949 with GROUNDED falling 146 -> 140,
and "the expected document is now out of scope" is a candidate explanation that has to be
either confirmed or ruled out before anyone reads that regression as a quality loss.

So this script maps every case's `expected_document` onto the deployed corpus and reports which
ones resolve ONLY to isolated fixtures. A case in that set cannot be answered by design, and
scoring it as a retrieval failure measures the dataset, not the pipeline.

It is read-only. It does not modify the dataset - relabelling cases to improve a metric is
exactly what the brief forbids.

USAGE
    python scripts/fase36_dataset_fixture_dependency.py
"""

from __future__ import annotations

import csv
import json
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DATASET = REPO / "docs" / "testing" / "evaluation_dataset.csv"


def psql(sql: str) -> list[list[str]]:
    proc = subprocess.run(
        ["docker", "exec", "insurance-ai-postgres", "psql", "-U", "insurance_ai",
         "-d", "insurance_ai", "-t", "-A", "-F", "\x1f", "-c", sql],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        raise SystemExit(f"psql failed:\n{proc.stderr}")
    return [line.split("\x1f") for line in proc.stdout.splitlines() if line.strip()]


def main() -> int:
    rows = list(csv.DictReader(DATASET.open(encoding="utf-8")))
    print(f"dataset: {len(rows)} cases from {DATASET.name}")

    isolated = {r[0] for r in psql(
        "SELECT source FROM document_corpus_scope WHERE scope = 'TEST_FIXTURE';")}
    print(f"isolated as TEST_FIXTURE: {len(isolated)} sources")

    # The matching rule is the HARNESS's, not one invented here, and that correction matters:
    # a first version of this script matched `expected_document` against the fixture SOURCE
    # (the pdf filename) and failed to resolve 183 of 255 cases, which would have made any
    # verdict worthless. run_quality.py compares the slug against `document_slug()` of the
    # `document` field of each returned source - that is the document's DISPLAY NAME from the
    # `documents` table, not a filename and not vector metadata (`documentName` is absent from
    # the metadata entirely).
    corpus = psql(
        "SELECT d.name, coalesce(s.scope, 'FUNCTIONAL') "
        "FROM documents d "
        "JOIN document_versions dv ON dv.document_id = d.id "
        "LEFT JOIN document_corpus_scope s ON s.document_version_id = dv.id "
        "GROUP BY 1, 2;")
    scope_of: dict[str, str] = {name: scope for name, scope in corpus}
    print(f"documents in the corpus: {len(scope_of)} "
          f"({sum(1 for v in scope_of.values() if v == 'TEST_FIXTURE')} isolated)\n")

    def slug(text: str) -> str:
        return "-".join(part for part in
                        "".join(c if c.isalnum() else " " for c in text.lower()).split())

    by_slug = {slug(name): (name, sc) for name, sc in scope_of.items()}

    findings: dict[str, list[str]] = defaultdict(list)
    for row in rows:
        expected = (row.get("expected_document") or "").strip()
        if not expected:
            continue
        # A `;`-separated SET of acceptable documents, exactly as relevant_documents() reads it.
        wanted = [slug(part) for part in expected.split(";") if part.strip()]
        resolved = {w: by_slug[w] for w in wanted if w in by_slug}
        unresolved = [w for w in wanted if w not in by_slug]
        if not resolved:
            findings["no-matching-document"].append(
                f"{row['id']} ({row['expected_grounding']}) -> {expected}")
            continue
        scopes = {sc for _, sc in resolved.values()}
        if scopes == {"TEST_FIXTURE"}:
            findings["only-isolated-fixtures"].append(
                f"{row['id']} ({row['expected_grounding']}) -> {expected}")
        elif "TEST_FIXTURE" in scopes:
            findings["partly-isolated"].append(f"{row['id']} -> {expected}")
        if unresolved:
            findings["partially-unresolved-slugs"].append(
                f"{row['id']} -> unknown slug(s): {unresolved}")

    blocked = findings["only-isolated-fixtures"]
    print(f"cases whose expected document resolves ONLY to isolated fixtures: {len(blocked)}")
    for line in blocked:
        print(f"    {line}")
    print(f"\ncases with a partly-isolated expectation: {len(findings['partly-isolated'])}")
    for line in findings["partly-isolated"][:20]:
        print(f"    {line}")
    print(f"\ncases whose expected_document matches NO document in the corpus: "
          f"{len(findings['no-matching-document'])}")
    for line in findings["no-matching-document"][:25]:
        print(f"    {line}")
    print(f"\ncases with at least one unresolvable slug among several: "
          f"{len(findings['partially-unresolved-slugs'])}")
    for line in findings["partially-unresolved-slugs"][:15]:
        print(f"    {line}")

    # Stated with its own coverage, because a verdict from a matcher that resolves little is
    # not a verdict. The first version of this script resolved 72 of 255 and would have
    # "ruled out" the hypothesis on the strength of its own failure to match.
    unmatched = len(findings["no-matching-document"])
    coverage = (len(rows) - unmatched) / len(rows) if rows else 0
    print(f"\nresolution coverage: {len(rows) - unmatched}/{len(rows)} cases "
          f"({coverage:.1%}) resolved to at least one real document")

    if blocked:
        verdict = ("CONFIRMED: the dataset expects isolated fixtures, so part of the GROUNDED "
                   "drop is the dataset and not the pipeline.")
    elif coverage < 0.95:
        verdict = (f"INCONCLUSIVE: only {coverage:.1%} of cases resolved, too few to rule the "
                   "hypothesis out.")
    else:
        verdict = ("RULED OUT: every expected document resolves to a FUNCTIONAL document, so "
                   "block 3's fixture isolation did NOT cause the GROUNDED drop. A different "
                   "explanation is required.")
    print(f"\n{verdict}")

    out = REPO / "benchmarks" / "results" / "fase36_dataset_fixture_dependency.json"
    out.write_text(json.dumps({
        "dataset": DATASET.name, "cases": len(rows),
        "isolatedSources": sorted(isolated),
        "onlyIsolatedFixtures": blocked,
        "partlyIsolated": findings["partly-isolated"],
        "noMatchingDocument": findings["no-matching-document"],
        "partiallyUnresolvedSlugs": findings["partially-unresolved-slugs"],
        "verdict": verdict,
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"written: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
