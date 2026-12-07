#!/usr/bin/env python3
"""FASE 35 (bloque 2) - Por que la rama LEXICA no fundamenta los falsos NO_ANSWER.

    python scripts/fase35_lexical_evidence_diagnosis.py

`fase34_threshold_diagnosis.py` ya midio la rama semantica y cerro esa puerta: los falsos
NO_ANSWER no tienen ningun chunk por encima de 0,65 y bajar el umbral hasta alcanzarlos lo pondria
0,1534 por debajo del caso correcto mas debil. Esa via esta descartada con datos.

Lo que nunca se midio es la OTRA rama. `SufficientEvidencePolicy` acepta evidencia por similitud
semantica O por via lexica, y la via lexica exige TRES condiciones simultaneas:

    rank >= min-rank (0,05)   Y   cobertura >= min-term-coverage (0,60)   Y   0 lexemas ausentes

El diagnostico del backend para FT-050 dice `semanticCandidates=0 lexicalCandidates=8`: la rama
lexica SI devolvio ocho candidatos y ninguno califico como evidencia. Saber CUAL de las tres
condiciones los rechaza es la diferencia entre corregir la causa y tocar un numero al azar.

Este script reproduce la consulta exacta de `PostgresLexicalSearchAdapter` (misma configuracion
`spanish_unaccent`, mismos lexemas OR-ados, misma exclusion de documentos sinteticos) y, para cada
caso, imprime los lexemas de la pregunta, cuales faltan del corpus entero, y el mejor candidato
segun rank y segun cobertura.

SOLO LECTURA. No escribe en la base de datos ni cambia ninguna configuracion.
"""

from __future__ import annotations

import csv
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DATASET = REPO / "docs" / "testing" / "evaluation_dataset.csv"
TABLE = "public.vector_store_bge_m3"
CONFIG = "spanish_unaccent"

MIN_RANK = 0.05
MIN_TERM_COVERAGE = 0.60
# insurance-ai.rag.lexical.top-k. El adaptador ordena por rank y corta aqui.
TOP_K = 8

# FT-090 se excluye a proposito: la medida de FASE 34 lo dejo con un chunk a 0,6778, por encima del
# umbral, y su correccion (preserveEvidence) ya esta aplicada. Los que siguen abiertos son ocho.
FALSE_NO_ANSWER = ["FT-050", "FT-073", "FT-077", "FT-199", "FT-200", "FT-207", "FT-219", "FT-226"]
GROUNDED_CONTROL = ["FT-001", "FT-002", "FT-010", "FT-030", "FT-213", "FT-220", "FT-224"]


def psql(sql: str) -> list[list[str]]:
    result = subprocess.run(
        ["docker", "exec", "-i", "insurance-ai-postgres", "psql", "-U", "insurance_ai",
         "-d", "insurance_ai", "-v", "ON_ERROR_STOP=1", "-tAF\t", "-c", sql],
        capture_output=True, text=True, encoding="utf-8")
    if result.returncode != 0:
        sys.exit(f"consulta fallo: {result.stderr.strip()[:400]}")
    return [line.split("\t") for line in result.stdout.strip().splitlines() if line]


def quote(text: str) -> str:
    """Literal SQL. La pregunta viene del dataset del repositorio, no de una entrada de usuario,
    pero se escapa igualmente: un apostrofo en una pregunta romperia la consulta."""
    return "'" + text.replace("'", "''") + "'"


def lexical_profile(question: str) -> dict:
    """Mide la rama lexica de UNA pregunta igual que la mide el backend."""
    q = quote(question)
    sql = f"""
        WITH query_lexemes AS (
            SELECT array_agg(DISTINCT lexeme) AS terms
            FROM unnest(tsvector_to_array(to_tsvector('{CONFIG}', {q}))) AS lexeme
        ), query_tsquery AS (
            SELECT terms,
                   (SELECT string_agg(quote_literal(term), ' | ')
                    FROM unnest(terms) AS term)::tsquery AS query
            FROM query_lexemes
        ), live AS (
            SELECT v.id, v.content_tsv, v.metadata
            FROM {TABLE} v
            WHERE NOT EXISTS (SELECT 1 FROM excluded_document_versions x
                              WHERE x.document_version_id = (v.metadata->>'documentVersionId')::uuid)
        ), absent AS (
            SELECT array_agg(term) AS missing
            FROM query_tsquery, unnest(query_tsquery.terms) AS term
            WHERE NOT EXISTS (SELECT 1 FROM live c WHERE c.content_tsv @@ quote_literal(term)::tsquery)
        ), scored AS (
            SELECT live.id,
                   ts_rank_cd(live.content_tsv, query_tsquery.query) AS rank,
                   cardinality(query_tsquery.terms) AS n_terms,
                   (SELECT count(*) FROM unnest(query_tsquery.terms) AS term
                    WHERE term = ANY (tsvector_to_array(live.content_tsv))) AS matched
            FROM live, query_tsquery
            WHERE live.content_tsv @@ query_tsquery.query
        ), window_the_adapter_returns AS (
            -- PostgresLexicalSearchAdapter: ORDER BY lexical_rank DESC, id LIMIT top-k(8).
            -- Esto es lo que el pipeline VE. Todo lo de fuera de estas 8 filas no existe para la
            -- politica de evidencia, por alta que sea su cobertura.
            SELECT * FROM scored ORDER BY rank DESC, id LIMIT {TOP_K}
        )
        SELECT (SELECT array_to_string(terms, ' ') FROM query_tsquery),
               (SELECT cardinality(terms) FROM query_tsquery),
               coalesce((SELECT array_to_string(missing, ' ') FROM absent), ''),
               (SELECT count(*) FROM scored),
               coalesce((SELECT round(max(rank)::numeric, 4) FROM window_the_adapter_returns), 0),
               coalesce((SELECT round(max(matched::numeric / n_terms), 4)
                         FROM window_the_adapter_returns), 0),
               coalesce((SELECT round(max(matched::numeric / n_terms), 4) FROM scored), 0);
    """
    lexemes, n_terms, missing, matches, best_rank, coverage_seen, coverage_corpus = psql(sql)[0]
    return {
        "lexemes": lexemes,
        "n_terms": int(n_terms),
        "missing": [m for m in missing.split(" ") if m],
        "matches": int(matches),
        "best_rank": float(best_rank),
        # Cobertura del mejor candidato DENTRO de la ventana que devuelve el adaptador.
        "best_coverage": float(coverage_seen),
        # Cobertura del mejor candidato en TODO el corpus. Si es mayor que la anterior, existe un
        # chunk mejor que el corte por rank tira antes de que nadie lo evalue.
        "best_coverage_corpus": float(coverage_corpus),
    }


def verdict(profile: dict) -> str:
    """Cual de las tres condiciones rechaza la evidencia lexica. En este orden porque el lexema
    ausente es la condicion dominante: anula la evidencia por muy alta que sea la cobertura."""
    reasons = []
    if profile["missing"]:
        reasons.append(f"lexema(s) ausente(s) del corpus: {' '.join(profile['missing'])}")
    if profile["best_coverage"] < MIN_TERM_COVERAGE:
        reasons.append(f"cobertura {profile['best_coverage']:.2f} < {MIN_TERM_COVERAGE}")
    if profile["best_rank"] < MIN_RANK:
        reasons.append(f"rank {profile['best_rank']:.4f} < {MIN_RANK}")
    return "CALIFICA como evidencia lexica" if not reasons else " | ".join(reasons)


def risk_scan() -> int:
    """Mide el riesgo de falso grounding ANTES de tocar el corte por rank.

    La correccion candidata es garantizar que el mejor candidato por cobertura llegue a evaluarse
    aunque el corte por rank lo tirara. Eso NO baja el liston: el candidato sigue teniendo que
    superar cobertura >= 0,60, rank >= 0,05 y cero lexemas ausentes.

    Pero si alguna pregunta que DEBE rechazarse tiene, en algun rincon del corpus, un chunk con
    cobertura >= 0,60 que hoy el corte por rank esconde, entonces la correccion lo sacaria a la luz
    y crearia un falso grounding. Los falsos grounding estan hoy a cero y costaron tres fases.
    Esto se mide antes, no despues.
    """
    rows = list(csv.DictReader(DATASET.open(encoding="utf-8")))
    must_refuse = [r for r in rows if r["expected_grounding"] == "NO_ANSWER"]
    print(f"== Riesgo de falso grounding: {len(must_refuse)} casos que DEBEN rechazar ==\n")

    exposed = []
    for case in must_refuse:
        p = lexical_profile(case["question"])
        qualifies_corpus = (p["best_coverage_corpus"] >= MIN_TERM_COVERAGE
                            and p["best_rank"] >= MIN_RANK and not p["missing"])
        qualifies_today = (p["best_coverage"] >= MIN_TERM_COVERAGE
                           and p["best_rank"] >= MIN_RANK and not p["missing"])
        if qualifies_corpus and not qualifies_today:
            exposed.append((case["id"], case["question"], p))
            print(f"  !! {case['id']}  cobertura corpus {p['best_coverage_corpus']:.4f} "
                  f"(vista {p['best_coverage']:.4f})  {case['question'][:60]}")

    print(f"\n  casos que la correccion expondria a fundamentar: {len(exposed)} de {len(must_refuse)}")
    if not exposed:
        print("  Ninguno. Garantizar que el mejor candidato por cobertura se evalue no puede")
        print("  convertir en GROUNDED ninguna pregunta que deba rechazarse, porque ninguna de")
        print("  las 58 tiene un chunk con cobertura suficiente escondido tras el corte por rank.")
    else:
        print("  La correccion NO es segura tal cual: crearia falsos grounding en esos casos.")
    return 0 if not exposed else 1


def main() -> int:
    if "--risk" in sys.argv:
        return risk_scan()

    questions = {r["id"]: r["question"] for r in csv.DictReader(DATASET.open(encoding="utf-8"))}

    def report(ids: list[str], label: str) -> None:
        print(f"\n== {label} ==")
        for case_id in ids:
            question = questions.get(case_id)
            if not question:
                print(f"  {case_id}: sin pregunta en el dataset")
                continue
            p = lexical_profile(question)
            print(f"\n  {case_id}  {question}")
            print(f"    lexemas ({p['n_terms']}) : {p['lexemes']}")
            print(f"    chunks que casan  : {p['matches']}")
            print(f"    mejor rank        : {p['best_rank']:.4f}  (min {MIN_RANK})")
            print(f"    cobertura VISTA   : {p['best_coverage']:.4f}  (min {MIN_TERM_COVERAGE})"
                  f"   <- dentro del top-{TOP_K} por rank")
            print(f"    cobertura CORPUS  : {p['best_coverage_corpus']:.4f}"
                  f"   <- mejor chunk que existe")
            if p["best_coverage_corpus"] > p["best_coverage"]:
                print(f"    !! el corte por rank descarta un chunk con"
                      f" {p['best_coverage_corpus']:.4f} de cobertura antes de evaluarlo")
            print(f"    ausentes          : {' '.join(p['missing']) or '(ninguno)'}")
            print(f"    -> {verdict(p)}")

    report(FALSE_NO_ANSWER, f"Falsos NO_ANSWER abiertos ({len(FALSE_NO_ANSWER)})")
    report(GROUNDED_CONTROL, "Grupo de control: casos que SI fundamentan")

    print("\n== Como leer esto ==")
    print("  Un caso rechazado por 'lexema ausente' no se arregla con umbrales: la regla FT-148")
    print("  existe precisamente para que una pregunta que menciona algo que no esta en el corpus")
    print("  no se fundamente con los demas terminos. Si el lexema ausente es una palabra")
    print("  funcional o una variante morfologica de algo que SI esta, la regla es demasiado")
    print("  estricta y eso es un defecto. Si es el nucleo de la pregunta, el NO_ANSWER es")
    print("  CORRECTO y el dataset es lo que esta mal etiquetado.")
    print("  El grupo de control dice cual de las dos cosas es, porque esos casos pasan por la")
    print("  misma regla.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
