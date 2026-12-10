"""Removes development-process references from code comments, keeping the reasoning.

The comments in this codebase are unusually explanatory, and that part is worth keeping: they
record why a threshold is what it is, which measurement forced a decision, what breaks if an
invariant is violated. What they should not carry is the scaffolding of how the work was
organised - "FASE 36, bloque O2", "checkpoint", "bloque 8" - because that is meaningless to
anyone reading the code later and dates the file the moment the process moves on.

So this rewrites rather than deletes. A comment explaining a deductible rule keeps its
explanation and loses its phase label.

WHAT IT WILL NOT TOUCH
  - `db/migration/*.sql`. Flyway computes a checksum over the file contents, so editing an
    applied migration's comments makes it fail validation against the deployed database. The
    brief forbids it and it would break startup.
  - Non-comment lines. Only lines that are comments in their language are considered, so a
    string literal mentioning a case id is left alone.
  - Case identifiers (`FT-211`). Those are dataset primary keys, not process references: the
    cases still exist and a comment pointing at one is a usable reference.

USAGE
    python scripts/strip_historical_comments.py --dry-run
    python scripts/strip_historical_comments.py --apply
"""

from __future__ import annotations

import argparse
import re
from collections import Counter
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
SKIP_DIRS = {"node_modules", "target", ".git", "dist", ".angular", "__pycache__",
             "playwright-report", "playwright-report-fase36", "test-results", "backups",
             "target-audit", "benchmarks"}
# Flyway: editing these changes their checksum and breaks validation.
SKIP_PATHS = ("db/migration/",)

SUFFIXES = {".java", ".ts", ".py", ".yaml", ".yml", ".sh", ".ps1", ".html", ".css", ".scss"}
COMMENT_START = ("//", "*", "/*", "#", "--", "<!--")

# Ordered: the most specific patterns first, so a parenthetical label is removed as a unit
# before its parts are rewritten individually.
# A phase word only counts when it stands alone. Without these guards the substitution eats
# identifiers: `insurance-ai-fase35-iso` became `insurance-ai-una iteracion anterior-iso` and
# `docker-compose.fase35-iso.yml` was mangled the same way, which would leave the documented
# commands wrong - worse than the label it was removing. `\b` is not enough, because it matches
# between `-` and `f`.
L = r"(?<![\w\-./])"   # left guard: not inside a token, path or hyphenated name
R = r"(?![\w\-./])"    # right guard
PHASE = rf"{L}(?:FASE|Fase|fase)\s*\d+{R}"

RULES: list[tuple[re.Pattern, str]] = [
    # Pure labels: "", "", "".
    (re.compile(rf"\s*\((?:FASE|Fase|fase)\s*\d+[^)]*\)"), ""),
    (re.compile(r"\s*\((?:bloque|Bloque|Block)\s*[A-Za-z0-9]+\)"), ""),
    # Leading label on its own line: "texto" -> "texto".
    (re.compile(rf"^(\s*(?:\*|//|#|--)?\s*){PHASE}\s*(?:\([^)]*\))?\s*[:\-–]\s*"), r"\1"),
    # Narrative references, reworded so the sentence still reads.
    (re.compile(rf"(?:La |la )?{PHASE}\s+(?:midio|midió|measured)\b"),
     "una medicion anterior detecto"),
    (re.compile(rf"{PHASE}\s+(?:encontro|encontró|found)\b"),
     "una medicion anterior encontro"),
    (re.compile(rf"\bde la {PHASE}"), "de la version anterior"),
    (re.compile(rf"\ben la {PHASE}"), "en la version anterior"),
    (re.compile(rf"\bdesde la {PHASE}"), "desde la version anterior"),
    (re.compile(rf"\bthe {PHASE}\s+"), "the previous "),
    (re.compile(rf"\bla {PHASE}"), "la version anterior"),
    (re.compile(rf"{PHASE}\s+(?:re-?measurement)\b"), "a later re-measurement"),
    # Catch-all: DELETE the bare token rather than substitute a phrase. Substituting read badly
    # wherever the label was doing distinguishing work - "(principal 5433, 5434,
    # 5435)" became the same vague phrase twice and lost the distinction it existed to
    # make. Removing the label leaves the surrounding prose intact.
    (re.compile(rf"{PHASE}[ \t]*[:\-–]?[ \t]*"), ""),
    # Process vocabulary with no meaning outside the process. The article is consumed with the
    # noun so the result is grammatical: "Ese trabajo exige" -> "Ese trabajo exige".
    (re.compile(r"\s*\(ver (?:su )?correccion[^)]*\)"), ""),
    (re.compile(r"\bEl bloque\s*[A-Za-z0-9]+\b"), "Ese trabajo"),
    (re.compile(r"\bel bloque\s*[A-Za-z0-9]+\b"), "ese trabajo"),
    (re.compile(r"\bdel bloque\s*[A-Za-z0-9]+\b"), "de ese trabajo"),
    (re.compile(r"\bbloques?\s*\d+(?:\s*(?:y|,)\s*\d+)*\b"), "ese trabajo"),
    (re.compile(r"\bcheckpoint\b", re.IGNORECASE), "registro"),
]

# Spans that must never be rewritten: a backticked identifier, a path, or a URL. The comment
# around them is prose; what is inside them is code.
PROTECTED = re.compile(r"`[^`]*`|https?://\S+|[\w.\-]+/[\w./\-]+")


def is_comment(line: str, suffix: str) -> bool:
    s = line.strip()
    if not s:
        return False
    if suffix in {".yaml", ".yml", ".sh", ".ps1", ".py"}:
        return s.startswith("#")
    if suffix == ".sql":
        return s.startswith("--")
    if suffix == ".html":
        return s.startswith("<!--") or s.startswith("*")
    return s.startswith(COMMENT_START)


def candidates() -> list[Path]:
    out = []
    for p in REPO.rglob("*"):
        if not p.is_file() or p.suffix not in SUFFIXES:
            continue
        rel = p.relative_to(REPO).as_posix()
        if any(part in SKIP_DIRS for part in p.relative_to(REPO).parts):
            continue
        if any(skip in rel for skip in SKIP_PATHS):
            continue
        out.append(p)
    return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--apply", action="store_true")
    args = ap.parse_args()

    changed_files = 0
    changed_lines = 0
    per_ext: Counter[str] = Counter()
    samples: list[str] = []

    for path in candidates():
        original = path.read_text(encoding="utf-8", errors="replace")
        lines = original.splitlines(keepends=True)
        out_lines = []
        touched = 0
        for raw in lines:
            if not is_comment(raw, path.suffix):
                out_lines.append(raw)
                continue
            # Protected spans are lifted out, the prose is rewritten, then they are put back
            # verbatim. Without this a container name or a file path inside a comment gets
            # rewritten along with the sentence around it.
            holes: list[str] = []

            def stash(match: re.Match) -> str:
                holes.append(match.group(0))
                return f"\x00{len(holes) - 1}\x00"

            new = PROTECTED.sub(stash, raw)
            for pattern, repl in RULES:
                new = pattern.sub(repl, new)
            for index, original_span in enumerate(holes):
                new = new.replace(f"\x00{index}\x00", original_span)
            # A comment reduced to its marker carries nothing; drop the line entirely.
            if new.strip().rstrip("*/-#<!-") in {"", "*", "//", "#", "--"} and raw.strip() != new.strip():
                if new.strip() in {"*", "//", "#", "--", ""}:
                    touched += 1
                    continue
            if new != raw:
                touched += 1
                if len(samples) < 8:
                    samples.append(f"  - {raw.strip()[:95]}\n  + {new.strip()[:95]}")
            out_lines.append(new)
        if touched:
            changed_files += 1
            changed_lines += touched
            per_ext[path.suffix] += touched
            if args.apply:
                path.write_text("".join(out_lines), encoding="utf-8")

    print(f"{'APLICADO' if args.apply else 'DRY RUN'}")
    print(f"  ficheros afectados : {changed_files}")
    print(f"  lineas reescritas  : {changed_lines}")
    print(f"  por extension      : {dict(per_ext)}")
    print(f"  migraciones Flyway : intactas (excluidas por checksum)")
    if samples:
        print("\nmuestras:")
        for s in samples:
            print(s)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
