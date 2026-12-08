package com.rag.springai.insuranceai.adapters.shared.persistence;

import com.rag.springai.insuranceai.domain.rag.RetrievalFilter;

import java.util.List;

/**
 * Translates a {@link RetrievalFilter} into parameterized {@code vector_store.metadata} {@code
 * WHERE} conditions (brief FASE 6 section 7: "Application: RetrievalFilter. Adapter: SQL WHERE
 * conditions. Never: Application -&gt; SQL"). Shared by {@code PgVectorStoreAdapter} and {@code
 * PostgresLexicalSearchAdapter} - both retrieval branches must honor the same filter fields the
 * same way, or hybrid fusion would silently combine differently-filtered candidate sets.
 *
 * <p>Every value is bound as a JDBC parameter, never string-concatenated into the SQL text -
 * {@code query}/{@code question} text is the only untrusted input in this pipeline and it never
 * reaches this class.
 */
public final class RetrievalFilterSql {

    private RetrievalFilterSql() {
    }

    /**
     * FASE 34 (F33-008). Excludes chunks belonging to a document version listed in
     * {@code excluded_document_versions}, unconditionally and on every query.
     *
     * <p>That table holds the seven synthetic documents the ingestion benchmark left in the
     * production corpus - 376 of 2.037 chunks, 18,46 %. They were not harmless: measured on the
     * FASE 34 run of 255 cases, they occupied <b>22,8 % of all citation slots</b>, appeared in
     * <b>76,7 % of grounded answers</b>, and in <b>30 cases pushed the expected document out of
     * the top-8 entirely</b>. Someone verifying an answer was being shown duplicated synthetic
     * text as evidence.
     *
     * <p>It lives here, in the one helper both retrieval branches share, for the reason this
     * class's own Javadoc already gives: if the semantic and lexical branches filtered differently,
     * hybrid fusion would silently combine differently-filtered candidate sets. Excluding in only
     * one branch would be worse than not excluding at all.
     *
     * <p>Not a name match. The table is populated by provenance - the execution marker the
     * benchmark writes into its own generated PDFs - so a legitimate document that happened to be
     * called "Bench …" is untouched. And it deletes nothing: emptying the table restores the
     * previous behaviour exactly.
     */
    private static final String EXCLUDE_SYNTHETIC = """
             AND NOT EXISTS (
                SELECT 1 FROM excluded_document_versions x
                WHERE x.document_version_id = (metadata ->> 'documentVersionId')::uuid)""";

    /**
     * FASE 36 (bloque 3). Excludes chunks whose document version is registered as
     * {@code TEST_FIXTURE} in {@code document_corpus_scope}.
     *
     * <p>Eleven of the 37 documents in the main corpus arrived from E2E and earlier-phase test
     * runs. They were not inert: in the FASE 35 anti-overfitting battery, <em>"¿Me cubre el seguro
     * la rotura de una tubería en el baño de casa?"</em> came back {@code DOCUMENT_GROUNDED} with
     * {@code Home Premium Policy} - a HOME insurance test fixture - among its eight citations. The
     * functional corpus is motor insurance; a home-insurance fixture must never be able to support
     * an answer from this assistant.
     *
     * <p><b>Why a separate table from {@link #EXCLUDE_SYNTHETIC}.</b> The two statements mean
     * different things and merging them would destroy information. That one says "this is
     * synthetic rubbish that should never have been here"; this one says "this is a legitimate
     * test fixture that does not belong to the functional corpus". Test documents must stay
     * available to the tests that need them, so the scope is <em>named</em> rather than listed as
     * excluded - naming it is what makes including it again a configuration decision instead of a
     * data change.
     *
     * <p>Identified by provenance, never by language: the source filename is not among the 26
     * curated corpus PDFs, and the document has a single chunk where curated ones have 42 to 156.
     * See {@code V13__test_fixture_corpus_scope.sql} for the full reasoning, including the
     * document a laxer criterion would have isolated by mistake.
     */
    private static final String EXCLUDE_TEST_FIXTURES = """
             AND NOT EXISTS (
                SELECT 1 FROM document_corpus_scope s
                WHERE s.document_version_id = (metadata ->> 'documentVersionId')::uuid
                  AND s.scope = 'TEST_FIXTURE')""";

    /**
     * Appends {@code AND metadata ->> 'field' = ?} conditions (one per non-null filter field) to
     * {@code sql} and the matching values, in the same order, to {@code params}. Always appends
     * the synthetic-document exclusion ({@link #EXCLUDE_SYNTHETIC}) and, unless
     * {@code includeTestFixtures} is set, the test-fixture exclusion
     * ({@link #EXCLUDE_TEST_FIXTURES}). Neither binds a parameter.
     *
     * <p><b>Why {@code includeTestFixtures} is a parameter and not a {@link RetrievalFilter}
     * field.</b> {@code RetrievalFilter} models <em>metadata restrictions a caller asks for</em>
     * (this document, this page, this classification). Which corpus the deployment serves is not
     * that: it is a property of the environment, decided once at configuration time, and no
     * caller in the application layer should be able to vary it per question. Putting it on the
     * record would also have meant touching 7 construction sites and 37 {@code none()} calls to
     * express something none of them care about.
     */
    public static void appendConditions(StringBuilder sql, List<Object> params, RetrievalFilter filter,
            boolean includeTestFixtures) {
        sql.append(EXCLUDE_SYNTHETIC);
        if (!includeTestFixtures) {
            sql.append(EXCLUDE_TEST_FIXTURES);
        }
        if (filter.documentId() != null) {
            sql.append(" AND metadata ->> 'documentId' = ?");
            params.add(filter.documentId().toString());
        }
        if (filter.documentVersionId() != null) {
            sql.append(" AND metadata ->> 'documentVersionId' = ?");
            params.add(filter.documentVersionId().toString());
        }
        if (filter.documentType() != null) {
            sql.append(" AND metadata ->> 'documentType' = ?");
            params.add(filter.documentType().name());
        }
        if (filter.documentClassification() != null) {
            sql.append(" AND metadata ->> 'documentClassification' = ?");
            params.add(filter.documentClassification().name());
        }
        if (filter.page() != null) {
            sql.append(" AND (metadata ->> 'page')::int = ?");
            params.add(filter.page());
        }
        if (filter.section() != null) {
            sql.append(" AND metadata ->> 'section' = ?");
            params.add(filter.section());
        }
    }
}
