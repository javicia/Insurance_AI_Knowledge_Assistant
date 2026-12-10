"""Rebuilds an isolated copy of a backed-up working tree, for before/after comparison.

A backup of an uncommitted tree has three layers, and reconstructing it needs all three. The
first attempt applied only the two patches and silently produced a tree missing two test
classes - they were UNTRACKED at backup time and live in `untracked.zip`, not in any diff. The
comparison built on that tree would have "explained" a test-count difference that was really an
artefact of the reconstruction.

So this applies, in order: the bundle's commit, the staged patch, the unstaged patch, and the
untracked archive - then reports what each layer contributed so the result can be checked
rather than assumed.

USAGE
    python scripts/restore_baseline_copy.py --backup <dir> --into <dir>
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import zipfile
from pathlib import Path


def run(args: list[str], cwd: Path) -> tuple[int, str]:
    proc = subprocess.run(args, cwd=cwd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace")
    return proc.returncode, (proc.stdout + proc.stderr).strip()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--backup", type=Path, required=True)
    ap.add_argument("--into", type=Path, required=True)
    args = ap.parse_args()

    manifest = (args.backup / "MANIFEST.txt").read_text(encoding="utf-8")
    head = next(l.split(":", 1)[1].strip() for l in manifest.splitlines()
                if l.startswith("HEAD"))

    if args.into.exists():
        shutil.rmtree(args.into, ignore_errors=True)

    code, out = run(["git", "clone", "-q", str(args.backup / "repo.bundle"), str(args.into)],
                    Path.cwd())
    if code != 0:
        raise SystemExit(f"clone fallido: {out}")
    run(["git", "checkout", "-q", head], args.into)
    print(f"1. commit {head} restaurado")

    for name in ("staged.patch", "unstaged.patch"):
        patch = args.backup / name
        if patch.stat().st_size == 0:
            print(f"2. {name}: vacio, nada que aplicar")
            continue
        code, out = run(["git", "apply", "--whitespace=nowarn", str(patch)], args.into)
        print(f"2. {name}: {'aplicado' if code == 0 else 'FALLO ' + out[:200]}")

    # The layer the first attempt forgot. Untracked files appear in no diff at all.
    archive = args.backup / "untracked.zip"
    added = 0
    if archive.exists():
        with zipfile.ZipFile(archive) as zf:
            members = zf.namelist()
            zf.extractall(args.into)
            added = len(members)
    print(f"3. untracked.zip: {added} ficheros restaurados")

    java_tests = len(list((args.into / "backend/src/test").rglob("*.java")))
    print(f"\nclases de test java en la copia: {java_tests}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
