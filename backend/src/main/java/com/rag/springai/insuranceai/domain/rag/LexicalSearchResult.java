package com.rag.springai.insuranceai.domain.rag;

import com.rag.springai.insuranceai.domain.document.ChunkMetadata;
import com.rag.springai.insuranceai.domain.document.DocumentChunkId;
import com.rag.springai.insuranceai.domain.document.DocumentId;
import com.rag.springai.insuranceai.domain.document.DocumentVersionId;

import java.util.Objects;

/**
 * A chunk returned by {@code LexicalSearchPort}, ranked by PostgreSQL full-text search relevance
 * (brief FASE 6 section 3). Deliberately a separate type from {@link RetrievedChunk}, not a
 * relabeling of it: {@code lexicalScore} is a {@code ts_rank_cd} value (unbounded, PostgreSQL's
 * own ranking scale), never comparable to {@link RetrievedChunk#similarityScore()}'s cosine
 * similarity ([-1, 1]) without going through {@code ScoreFusion} first - see
 * {@code docs/rag/HYBRID_SEARCH.md} section on why the two scores are never mixed directly.
 *
 * <p><b>{@code queryTermCount}/{@code matchedTermCount} (FASE 28):</b> how many distinct lexemes
 * the query produced, and how many of them this chunk actually contains. They exist because
 * {@code lexicalScore} cannot answer the only question that matters for grounding: {@code
 * ts_rank_cd} is unnormalized and incomparable across queries, so a high rank proves a chunk
 * ranked well <em>among the rows that matched this query</em>, never that the chunk substantively
 * covers the question. Measured: an out-of-corpus question ("does my HOME insurance cover
 * flooding") scored {@code ts_rank_cd} 2.0 - 40x the configured {@code min-rank} - against an
 * auto-policy chunk, purely because both mention "cubrir" and "seguro". Its {@link
 * #termCoverage()} was 0.40, against 0.67-1.00 for in-corpus questions. Coverage separates them;
 * rank does not.
 */
public record LexicalSearchResult(DocumentChunkId chunkId, DocumentId documentId, DocumentVersionId documentVersionId,
        String content, ChunkMetadata metadata, double lexicalScore, int queryTermCount, int matchedTermCount,
        int corpusAbsentTermCount) {

    public LexicalSearchResult {
        Objects.requireNonNull(chunkId, "chunkId must not be null");
        Objects.requireNonNull(documentId, "documentId must not be null");
        Objects.requireNonNull(documentVersionId, "documentVersionId must not be null");
        Objects.requireNonNull(content, "content must not be null");
        Objects.requireNonNull(metadata, "metadata must not be null");
        if (queryTermCount < 0 || matchedTermCount < 0 || matchedTermCount > queryTermCount) {
            throw new IllegalArgumentException("matchedTermCount must be within [0, queryTermCount], got "
                    + matchedTermCount + " of " + queryTermCount);
        }
    }

    /**
     * Whether the question contains at least one lexeme that appears in <b>no chunk of the whole
     * corpus</b> (FASE 34, FT-148).
     *
     * <p>A property of the question against the corpus, not of this chunk - every row of a given
     * search carries the same value. It is here because grounding is decided per candidate and
     * this is the signal that stops {@link #termCoverage()} from being misread.
     *
     * <p><b>Why it matters.</b> «¿Puedo pagar la prima con criptomonedas?» has four lexemes:
     * {@code criptomoned}, {@code pag}, {@code prim}, {@code pued}. {@code criptomoned} appears in
     * 0 chunks; the other three are everywhere. A chunk about «4.1 Primera prima y primas
     * sucesivas» therefore reaches 0,75 coverage and used to ground an answer about a payment
     * method the documentation never mentions. Coverage counts every lexeme equally, so the one
     * term that carried the entire question weighed the same as {@code pued}.
     *
     * <p>The corpus cannot answer about a concept it never mentions, so a question containing such
     * a term must not be grounded <em>lexically</em>. The semantic branch is unaffected and still
     * free to ground it - which is the right split, because that branch can recognise a synonym
     * the FTS dictionary cannot.
     *
     * <p>Note this is NOT the IDF-weighted coverage that FASE 32 specified. Measured here:
     * {@code pedrisc} appears in 9 chunks and {@code graniz} in 46, so the pedrisco/granizo
     * equivalence never depended on a zero-occurrence term and is untouched by this rule. IDF
     * weighting would have been a larger change with a continuous threshold to calibrate; this is
     * a binary fact about the corpus.
     */
    public boolean questionMentionsSomethingAbsentFromTheCorpus() {
        return corpusAbsentTermCount > 0;
    }

    /**
     * The fraction of the question's distinct lexemes this chunk contains, in {@code [0, 1]} -
     * the query-length-normalized evidence signal {@code lexicalScore} is not. {@code 0.0} when
     * the query carried no searchable lexemes at all (an all-stopword question), which is
     * correctly "no lexical evidence" rather than a division by zero.
     */
    public double termCoverage() {
        return queryTermCount == 0 ? 0.0 : (double) matchedTermCount / queryTermCount;
    }
}
