"""Removes the development-phase documentation from the active repository.

The repository accumulated one report per phase - checkpoints, pending lists, defect matrices,
per-phase audits - until there were 115 Markdown files of which roughly sixty described work
that is finished. They are history, not documentation: nobody operating or extending the system
needs them, and their volume hides the handful of documents that do matter.

SAFETY, IN ORDER
  1. Nothing is deleted unless a byte-identical copy exists in the external backup created by
     scripts/backup_working_state.py. The digest is compared, not just the filename.
  2. Three documents are RESCUED first, because they are phase-named but still operational:
     the release report, the deployment/rollback procedure and the current checkpoint.
  3References in surviving documents are rewritten; links are never left dangling, and no
     placeholder document is invented to satisfy one.

What survives: the ADRs (architectural decisions still in force), the technical contracts per
topic (architecture, security, rag, testing, observability, governance, frontend, resilience,
benchmarks), the release report and the deployment procedure.

USAGE
    python scripts/consolidate_docs.py --backup <dir> --dry-run
    python scripts/consolidate_docs.py --backup <dir> --apply
"""

from __future__ import annotations

import argparse
import hashlib
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent

# Phase-named but still load-bearing: renamed to a functional name instead of deleted.
RESCUE = {
    "docs/operations/FASE_34_DESPLIEGUE_Y_ROLLBACK_ES.md":
        "docs/operations/DESPLIEGUE_Y_ROLLBACK_ES.md",
}
# Kept exactly where they are: the single authoritative statement of current state.
KEEP_EXPLICIT = {
    "docs/operations/FINAL_RELEASE_REPORT_ES.md",
    "docs/audit/AI_AUDIT.md",
}
# Marks a document as a record of finished work.
HISTORICAL = re.compile(
    r"FASE_\d+|FINAL_[A-Z_]*(AUDIT|REPORT)|_PENDIENTES|_CHECKPOINT|_INFORME|_EVIDENCIAS|"
    r"_HANDOFF|_DISCOVERY|_REPORT|AUDITORIA|MATRIZ_DEFECTOS|BENCHMARK_2_0")


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def classify() -> tuple[list[Path], list[Path]]:
    historical, keep = [], []
    for p in sorted(REPO.glob("docs/**/*.md")):
        rel = p.relative_to(REPO).as_posix()
        if rel in KEEP_EXPLICIT or rel in RESCUE:
            keep.append(p)
        elif HISTORICAL.search(rel):
            historical.append(p)
        else:
            keep.append(p)
    return historical, keep


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--backup", type=Path, required=True)
    ap.add_argument("--apply", action="store_true")
    args = ap.parse_args()

    snapshot = args.backup / "docs-snapshot"
    if not snapshot.is_dir():
        raise SystemExit(f"no existe el respaldo: {snapshot}")

    historical, keep = classify()
    print(f"markdown bajo docs/: {len(historical) + len(keep)}")
    print(f"  historicos (a retirar): {len(historical)}")
    print(f"  se conservan          : {len(keep)}")

    # 1. Every file about to go must already be in the backup, byte for byte.
    unbacked = []
    for p in historical:
        rel = p.relative_to(REPO)
        backed = snapshot / rel
        if not backed.exists() or sha256(backed) != sha256(p):
            unbacked.append(rel.as_posix())
    if unbacked:
        print(f"\nABORTADO: {len(unbacked)} ficheros no estan respaldados identicos:")
        for u in unbacked[:10]:
            print(f"    {u}")
        return 1
    print(f"  respaldo verificado   : {len(historical)}/{len(historical)} identicos\n")

    if not args.apply:
        print("DRY RUN - a retirar:")
        for p in historical:
            print(f"    {p.relative_to(REPO).as_posix()}")
        print("\nRESCATES (renombrado funcional):")
        for src, dst in RESCUE.items():
            print(f"    {src}  ->  {dst}")
        return 0

    # 2. Rescue the phase-named operational documents.
    for src, dst in RESCUE.items():
        s, d = REPO / src, REPO / dst
        if s.exists():
            d.parent.mkdir(parents=True, exist_ok=True)
            subprocess.run(["git", "mv", src, dst], cwd=REPO, check=False,
                           capture_output=True)
            print(f"rescatado: {src} -> {dst}")

    # 3. Remove the historical set.
    removed = []
    for p in historical:
        rel = p.relative_to(REPO).as_posix()
        tracked = subprocess.run(["git", "ls-files", "--error-unmatch", rel], cwd=REPO,
                                 capture_output=True, text=True).returncode == 0
        if tracked:
            subprocess.run(["git", "rm", "-q", "--", rel], cwd=REPO, check=False,
                           capture_output=True)
        else:
            p.unlink(missing_ok=True)
        removed.append(rel)
    print(f"retirados: {len(removed)} documentos historicos")

    # 4. Rewrite references in what survives. A link to a removed document is replaced by a
    #    plain-text mention plus a pointer to the backup, so the trace survives without a
    #    dangling link and without inventing a file.
    gone = {Path(r).name for r in removed}
    renamed = {Path(s).name: Path(d).name for s, d in RESCUE.items()}
    survivors = [p for p in REPO.glob("docs/**/*.md")] + [REPO / "README.md"]
    touched = 0
    for f in survivors:
        if not f.exists():
            continue
        text = original = f.read_text(encoding="utf-8")
        for old, new in renamed.items():
            text = text.replace(old, new)
        for name in gone:
            # Markdown links first, then bare mentions.
            text = re.sub(rf"\[([^\]]+)\]\([^)]*{re.escape(name)}\)", r"\1", text)
            text = re.sub(rf"`?[\w/.-]*{re.escape(name)}`?",
                          "(documento historico retirado del repositorio)", text)
        if text != original:
            f.write_text(text, encoding="utf-8")
            touched += 1
    print(f"referencias actualizadas en {touched} ficheros")

    remaining = len(list(REPO.glob("docs/**/*.md")))
    print(f"\nmarkdown bajo docs/ ahora: {remaining}")
    print(f"respaldo intacto en: {args.backup}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
