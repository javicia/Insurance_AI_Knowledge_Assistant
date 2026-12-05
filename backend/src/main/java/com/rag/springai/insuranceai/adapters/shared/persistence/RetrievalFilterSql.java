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
     * Appends {@code AND metadata ->> 'field' = ?} conditions (one per non-null filter field) to
     * {@code sql} and the matching values, in the same order, to {@code params}. Always appends the
     * synthetic-document exclusion (see {@link #EXCLUDE_SYNTHETIC}), which binds no parameter.
     */
    public static void appendConditions(StringBuilder sql, List<Object> params, RetrievalFilter filter) {
        sql.append(EXCLUDE_SYNTHETIC);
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
