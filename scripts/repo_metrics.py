"""Measures the repository, so "before and after" is a comparison and not an impression.

Run before and after the reengineering with the same command; the JSON it writes is diffable.
Everything here is counted from the files on disk - nothing is estimated.

USAGE
    python scripts/repo_metrics.py --label before
    python scripts/repo_metrics.py --label after --compare <before.json>
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
OUT_DIR = REPO / "benchmarks" / "results"
SKIP = {"node_modules", "target", ".git", "dist", ".angular", "__pycache__",
        "playwright-report", "playwright-report-fase36", "test-results", "_dump",
        "target-audit", "backups", "test-data", "benchmarks"}

# Comments tying code to the development process rather than to behaviour. These are what the
# cleanup removes; counting them is how we show it happened.
HISTORICAL = re.compile(
    r"\b(FASE|Fase|fase)\s*\d+|\bbloque\s*\d+|\bBlock\s*[A-Z0-9]\b|checkpoint|"
    r"\bF3[0-9]-\d+|\bDEF-\d+|\badv-\d+\b|FT-\d+", re.IGNORECASE)


def walk(*suffixes: str) -> list[Path]:
    out: list[Path] = []
    for path in REPO.rglob("*"):
        if not path.is_file() or path.suffix not in suffixes:
            continue
        if any(part in SKIP for part in path.relative_to(REPO).parts):
            continue
        out.append(path)
    return out


def java_metrics(files: list[Path]) -> dict:
    classes = methods = lines = blank = comment = 0
    type_decl = re.compile(r"^\s*(public|protected|private)?\s*(final |abstract |static )*"
                           r"(class|interface|enum|record)\s+\w+")
    method_decl = re.compile(r"^\s{4}(public|protected|private)\s+(?!class|interface|enum|record)"
                             r"[\w<>\[\],.?\s]+\s+\w+\s*\(")
    for f in files:
        in_block = False
        for raw in f.read_text(encoding="utf-8", errors="replace").splitlines():
            lines += 1
            s = raw.strip()
            if not s:
                blank += 1
                continue
            if in_block:
                comment += 1
                if "*/" in s:
                    in_block = False
                continue
            if s.startswith("/*"):
                comment += 1
                in_block = "*/" not in s
                continue
            if s.startswith("//"):
                comment += 1
                continue
            if type_decl.match(raw):
                classes += 1
            if method_decl.match(raw):
                methods += 1
    return {"files": len(files), "types": classes, "methods": methods,
            "lines": lines, "blankLines": blank, "commentLines": comment,
            "codeLines": lines - blank - comment}


def historical_comments(files: list[Path]) -> tuple[int, Counter]:
    total = 0
    per_ext: Counter[str] = Counter()
    for f in files:
        hits = 0
        for raw in f.read_text(encoding="utf-8", errors="replace").splitlines():
            s = raw.strip()
            is_comment = s.startswith(("//", "*", "/*", "#", "--", "<!--"))
            if is_comment and HISTORICAL.search(s):
                hits += 1
        if hits:
            total += hits
            per_ext[f.suffix] += hits
    return total, per_ext


def containers() -> dict:
    proc = subprocess.run(["docker", "ps", "--format", "{{.Names}}"],
                          capture_output=True, text=True, encoding="utf-8", errors="replace")
    names = [n for n in proc.stdout.split() if n.startswith("insurance-ai")]
    mem = subprocess.run(
        ["docker", "stats", "--no-stream", "--format", "{{.Name}} {{.MemUsage}}"],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    usage = {ln.split()[0]: " ".join(ln.split()[1:])
             for ln in mem.stdout.splitlines() if ln.startswith("insurance-ai")}
    return {"projectContainers": len(names), "names": sorted(names), "memory": usage}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--label", default="snapshot")
    ap.add_argument("--compare", type=Path, default=None)
    args = ap.parse_args()

    java = walk(".java")
    ts = walk(".ts")
    code_files = walk(".java", ".ts", ".py", ".sql", ".yaml", ".yml", ".sh", ".ps1",
                      ".html", ".css", ".scss")
    hist_total, hist_per_ext = historical_comments(code_files)

    main_java = [f for f in java if "/src/main/" in f.as_posix()]
    test_java = [f for f in java if "/src/test/" in f.as_posix()]
    spec_ts = [f for f in ts if f.name.endswith(".spec.ts")]

    data = {
        "label": args.label,
        "measuredAt": datetime.now(timezone.utc).isoformat(),
        "java": {"main": java_metrics(main_java), "test": java_metrics(test_java)},
        "typescript": {"files": len(ts), "specFiles": len(spec_ts),
                       "lines": sum(len(f.read_text(encoding='utf-8', errors='replace')
                                        .splitlines()) for f in ts)},
        "markdown": {
            "total": len(walk(".md")),
            "underDocs": len([p for p in walk(".md") if p.relative_to(REPO).parts[0] == "docs"]),
            "adr": len([p for p in walk(".md") if "/adr/" in p.as_posix()]),
            "atRoot": len([p for p in walk(".md") if len(p.relative_to(REPO).parts) == 1]),
        },
        "scripts": {"python": len(walk(".py")), "sql": len(walk(".sql")),
                    "shell": len(walk(".sh")) + len(walk(".ps1"))},
        "docker": {"composeFiles": len(list(REPO.glob("docker-compose*.yml"))
                                       + list(REPO.glob("compose*.y*ml"))),
                   "dockerfiles": len([p for p in REPO.rglob("Dockerfile*")
                                       if not any(x in p.parts for x in SKIP)])},
        "historicalComments": {"total": hist_total, "byExtension": dict(hist_per_ext)},
        "runtime": containers(),
    }

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / f"repo-metrics-{args.label}.json"
    out.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")

    j = data["java"]
    print(f"[{args.label}]")
    print(f"  java main : {j['main']['files']:>4} ficheros  {j['main']['types']:>4} tipos  "
          f"{j['main']['methods']:>5} metodos  {j['main']['codeLines']:>6} lineas de codigo")
    print(f"  java test : {j['test']['files']:>4} ficheros  {j['test']['types']:>4} tipos  "
          f"{j['test']['codeLines']:>6} lineas de codigo")
    print(f"  typescript: {data['typescript']['files']:>4} ficheros "
          f"({data['typescript']['specFiles']} spec)  {data['typescript']['lines']:>6} lineas")
    m = data["markdown"]
    print(f"  markdown  : {m['total']:>4} total  {m['underDocs']} bajo docs/  "
          f"{m['adr']} ADR  {m['atRoot']} en raiz")
    s = data["scripts"]
    print(f"  scripts   : {s['python']} py  {s['sql']} sql  {s['shell']} shell")
    print(f"  docker    : {data['docker']['composeFiles']} compose  "
          f"{data['docker']['dockerfiles']} Dockerfile  "
          f"{data['runtime']['projectContainers']} contenedores en marcha")
    print(f"  comentarios historicos: {hist_total}  {dict(hist_per_ext)}")
    print(f"  -> {out}")

    if args.compare and args.compare.exists():
        before = json.loads(args.compare.read_text(encoding="utf-8"))
        print(f"\ndelta frente a [{before['label']}]:")
        def d(path: list[str], label: str):
            a = before, data
            vals = []
            for root in a:
                cur = root
                for k in path:
                    cur = cur.get(k, {}) if isinstance(cur, dict) else 0
                vals.append(cur if isinstance(cur, (int, float)) else 0)
            print(f"    {label:<28} {vals[0]:>7} -> {vals[1]:>7}  ({vals[1] - vals[0]:+})")
        d(["java", "main", "types"], "tipos java main")
        d(["java", "main", "methods"], "metodos java main")
        d(["java", "main", "codeLines"], "lineas codigo java main")
        d(["java", "test", "codeLines"], "lineas codigo java test")
        d(["typescript", "lines"], "lineas typescript")
        d(["markdown", "total"], "markdown")
        d(["markdown", "adr"], "ADR")
        d(["scripts", "python"], "scripts python")
        d(["docker", "composeFiles"], "ficheros compose")
        d(["historicalComments", "total"], "comentarios historicos")
        d(["runtime", "projectContainers"], "contenedores")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
