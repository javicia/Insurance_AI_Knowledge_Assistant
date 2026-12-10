"""Takes a verifiable, dated backup of the repository state OUTSIDE the repository.

Why this exists: the reengineering that follows deletes historical documentation, dead code and
whole containers, and it runs on a working tree that carries a large amount of uncommitted work
(staged, unstaged and untracked). `git` alone would not protect it - nothing is committed, so
there is no object to go back to.

What it captures, in three layers so each can be restored independently:

  1. `repo.bundle`     - every git ref, i.e. the committed history.
  2. `staged.patch`    - the index against HEAD.
  3. `unstaged.patch`  - the working tree against the index.
  4. `untracked.zip`   - files git does not know about, excluding build output.
  5. `docs-snapshot/`  - a verbatim copy of every Markdown under docs/ and the repo root,
                         because those are what the consolidation step removes. Kept as files
                         rather than only inside a patch so they can be read without git.

A MANIFEST.txt records counts and a SHA-256 per artefact, and the script re-reads what it wrote
to confirm the digests match. A backup that is not verified is a hope, not a backup.

USAGE
    python scripts/backup_working_state.py
    python scripts/backup_working_state.py --verify-only <dir>
"""

from __future__ import annotations

import argparse
import hashlib
import shutil
import subprocess
import sys
import zipfile
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
# Deliberately a sibling of the repository, never inside it: a backup that lives in the tree
# being cleaned is the first thing a cleanup deletes.
BACKUP_ROOT = REPO.parent / "_rag_springai_backups"

EXCLUDE_DIRS = {"node_modules", "target", ".git", "dist", ".angular", "__pycache__",
                "playwright-report", "playwright-report-fase36", "test-results"}


def run(args: list[str], cwd: Path = REPO) -> str:
    proc = subprocess.run(args, cwd=cwd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace")
    if proc.returncode != 0 and "bundle" in " ".join(args):
        raise SystemExit(f"fallo: {' '.join(args)}\n{proc.stderr}")
    return proc.stdout


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--verify-only", type=Path, default=None)
    args = ap.parse_args()

    if args.verify_only:
        return verify(args.verify_only)

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H%M%SZ")
    out = BACKUP_ROOT / stamp
    out.mkdir(parents=True, exist_ok=True)
    print(f"respaldo en: {out}")

    artefacts: list[tuple[str, Path, str]] = []

    # 1. Committed history.
    bundle = out / "repo.bundle"
    run(["git", "bundle", "create", str(bundle), "--all"])
    artefacts.append(("historia git (todas las refs)", bundle, ""))

    # 2 and 3. The uncommitted work, as two separate patches so either can be applied alone.
    staged = out / "staged.patch"
    staged.write_text(run(["git", "diff", "--cached", "--binary"]), encoding="utf-8")
    artefacts.append(("indice frente a HEAD", staged, ""))

    unstaged = out / "unstaged.patch"
    unstaged.write_text(run(["git", "diff", "--binary"]), encoding="utf-8")
    artefacts.append(("arbol de trabajo frente al indice", unstaged, ""))

    # 4. Untracked files worth keeping.
    untracked_list = [line for line in
                      run(["git", "ls-files", "--others", "--exclude-standard"]).splitlines()
                      if line.strip()]
    kept = [p for p in untracked_list
            if not any(part in EXCLUDE_DIRS for part in Path(p).parts)]
    untracked_zip = out / "untracked.zip"
    with zipfile.ZipFile(untracked_zip, "w", zipfile.ZIP_DEFLATED) as zf:
        for rel in kept:
            source = REPO / rel
            if source.is_file():
                zf.write(source, rel)
    artefacts.append((f"{len(kept)} ficheros no rastreados", untracked_zip, ""))

    # 5. Every Markdown, verbatim and readable without git. This is the layer the documentation
    #    consolidation depends on: it must be possible to prove afterwards that nothing removed
    #    from the repository was lost.
    snapshot = out / "docs-snapshot"
    markdown = sorted(list(REPO.glob("*.md"))
                      + [p for p in REPO.glob("docs/**/*.md")
                         if not any(part in EXCLUDE_DIRS for part in p.parts)])
    for src in markdown:
        rel = src.relative_to(REPO)
        dest = snapshot / rel
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dest)
    adr = [p for p in markdown if "/adr/" in p.as_posix()]
    print(f"  markdown respaldados: {len(markdown)} (de los cuales {len(adr)} ADR)")

    # The manifest lists every Markdown by relative path, so the deletion step can be checked
    # against it line by line rather than by trusting a count.
    manifest = out / "MANIFEST.txt"
    lines = [f"respaldo del repositorio rag_springai_prueba",
             f"fecha UTC          : {stamp}",
             f"HEAD               : {run(['git', 'rev-parse', 'HEAD']).strip()}",
             f"rama               : {run(['git', 'rev-parse', '--abbrev-ref', 'HEAD']).strip()}",
             f"entradas git status: {len(run(['git', 'status', '--short']).splitlines())}",
             f"markdown           : {len(markdown)}",
             f"no rastreados      : {len(kept)}",
             "",
             "ARTEFACTOS (sha256):"]
    for label, path, _ in artefacts:
        lines.append(f"  {path.name:<18} {sha256(path)}  {path.stat().st_size:>12} B  {label}")
    lines += ["", "MARKDOWN RESPALDADOS:"]
    lines += [f"  {p.relative_to(REPO).as_posix()}" for p in markdown]
    manifest.write_text("\n".join(lines) + "\n", encoding="utf-8")

    print(f"  manifiesto: {manifest}")
    print()
    return verify(out)


def verify(out: Path) -> int:
    """Re-reads the backup and confirms it is complete and intact."""
    manifest = out / "MANIFEST.txt"
    if not manifest.exists():
        print(f"NO VERIFICADO: falta {manifest}")
        return 1
    text = manifest.read_text(encoding="utf-8")

    problems: list[str] = []
    for line in text.splitlines():
        parts = line.split()
        if len(parts) >= 4 and len(parts[1]) == 64 and (out / parts[0]).exists():
            actual = sha256(out / parts[0])
            if actual != parts[1]:
                problems.append(f"digest distinto en {parts[0]}")
        elif len(parts) >= 4 and len(parts[1]) == 64:
            problems.append(f"artefacto ausente: {parts[0]}")

    listed = [ln.strip() for ln in text.split("MARKDOWN RESPALDADOS:")[-1].splitlines()
              if ln.strip()]
    missing = [rel for rel in listed if not (out / "docs-snapshot" / rel).exists()]
    if missing:
        problems.append(f"{len(missing)} markdown listados pero no copiados: {missing[:5]}")

    bundle = out / "repo.bundle"
    if bundle.exists():
        check = subprocess.run(["git", "bundle", "verify", str(bundle)],
                               capture_output=True, text=True, encoding="utf-8",
                               errors="replace")
        if check.returncode != 0:
            problems.append(f"bundle invalido: {check.stderr.strip()[:200]}")

    print(f"verificando {out} ...")
    print(f"  markdown en el manifiesto : {len(listed)}")
    print(f"  markdown presentes        : {len(listed) - len(missing)}")
    if problems:
        for p in problems:
            print(f"  PROBLEMA: {p}")
        print("RESPALDO NO VERIFICADO")
        return 1
    print("RESPALDO VERIFICADO: artefactos intactos, bundle valido, markdown completos")
    return 0


if __name__ == "__main__":
    sys.exit(main())
