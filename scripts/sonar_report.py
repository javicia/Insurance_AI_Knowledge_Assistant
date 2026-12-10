"""Reads the real metrics and Quality Gate from the local SonarQube server.

Every figure here comes from the server's own API. Nothing is estimated and nothing is restated
from a build log, because a quality gate reported from anywhere other than the server that
computed it is not evidence.

USAGE
    python scripts/sonar_report.py
    python scripts/sonar_report.py --issues insurance-ai-backend --limit 40
"""

from __future__ import annotations

import argparse
import json
import urllib.error
import urllib.request
from base64 import b64encode
from collections import Counter
from pathlib import Path

HOST = "http://localhost:9000"
TOKEN_FILE = Path("D:/Javier/Proyectos/_rag_springai_backups/oplog/sonar.token")

METRICS = [
    "bugs", "vulnerabilities", "code_smells", "security_hotspots",
    "reliability_rating", "security_rating", "sqale_rating",
    "cognitive_complexity", "complexity", "duplicated_lines_density",
    "coverage", "new_coverage", "new_duplicated_lines_density",
    "ncloc", "classes", "functions", "files", "sqale_index",
]
RATING = {"1.0": "A", "2.0": "B", "3.0": "C", "4.0": "D", "5.0": "E"}


def call(path: str, params: dict | None = None) -> dict:
    token = TOKEN_FILE.read_text(encoding="utf-8").strip()
    query = "&".join(f"{k}={urllib.parse.quote(str(v))}"
                     for k, v in (params or {}).items())
    url = f"{HOST}{path}" + (f"?{query}" if query else "")
    req = urllib.request.Request(url)
    req.add_header("Authorization", "Basic " + b64encode(f"{token}:".encode()).decode())
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.load(resp)


def projects() -> list[str]:
    return [c["key"] for c in call("/api/projects/search").get("components", [])]


def report(key: str) -> dict:
    data = call("/api/measures/component",
                {"component": key, "metricKeys": ",".join(METRICS)})
    measures = {m["metric"]: m.get("value") for m in
                data.get("component", {}).get("measures", [])}
    try:
        gate = call("/api/qualitygates/project_status", {"projectKey": key})
        status = gate.get("projectStatus", {})
    except urllib.error.HTTPError:
        status = {}
    return {"key": key, "measures": measures, "gate": status}


def main() -> int:
    import urllib.parse  # noqa: F401  (used by call via quote)

    ap = argparse.ArgumentParser()
    ap.add_argument("--issues", default=None)
    ap.add_argument("--limit", type=int, default=30)
    ap.add_argument("--types", default=None,
                    help="BUG, VULNERABILITY, CODE_SMELL")
    args = ap.parse_args()

    if args.issues:
        params = {"components": args.issues, "ps": 500, "resolved": "false"}
        if args.types:
            params["types"] = args.types
        data = call("/api/issues/search", params)
        issues = data.get("issues", [])
        by_rule: Counter[str] = Counter()
        by_sev: Counter[str] = Counter()
        for i in issues:
            by_rule[f"{i.get('rule')} | {i.get('message','')[:70]}"] += 1
            by_sev[i.get("severity", "?")] += 1
        print(f"{args.issues}: {data.get('total', len(issues))} incidencias abiertas")
        print(f"  por severidad: {dict(by_sev)}")
        print("\n  reglas mas frecuentes:")
        for rule, count in by_rule.most_common(args.limit):
            print(f"    {count:>4}  {rule}")
        return 0

    for key in projects():
        r = report(key)
        m = r["measures"]
        gate = r["gate"].get("status", "?")
        print(f"\n=== {key} ===")
        print(f"  Quality Gate            : {gate}")
        print(f"  Reliability / Security / Maintainability : "
              f"{RATING.get(m.get('reliability_rating'), '?')} / "
              f"{RATING.get(m.get('security_rating'), '?')} / "
              f"{RATING.get(m.get('sqale_rating'), '?')}")
        print(f"  bugs / vulnerabilidades / smells / hotspots : "
              f"{m.get('bugs')} / {m.get('vulnerabilities')} / "
              f"{m.get('code_smells')} / {m.get('security_hotspots')}")
        print(f"  cobertura               : {m.get('coverage')}%   "
              f"(codigo nuevo: {m.get('new_coverage')})")
        print(f"  duplicacion             : {m.get('duplicated_lines_density')}%   "
              f"(codigo nuevo: {m.get('new_duplicated_lines_density')})")
        print(f"  complejidad cognitiva / ciclomatica : "
              f"{m.get('cognitive_complexity')} / {m.get('complexity')}")
        print(f"  ncloc / ficheros / clases / funciones : {m.get('ncloc')} / "
              f"{m.get('files')} / {m.get('classes')} / {m.get('functions')}")
        print(f"  deuda tecnica (min)     : {m.get('sqale_index')}")
        failed = [c for c in r["gate"].get("conditions", [])
                  if c.get("status") == "ERROR"]
        for c in failed:
            print(f"  GATE FALLA: {c.get('metricKey')} {c.get('comparator')} "
                  f"{c.get('errorThreshold')} (actual {c.get('actualValue')})")
    return 0


if __name__ == "__main__":
    import urllib.parse
    raise SystemExit(main())
