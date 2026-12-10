"""Lists SonarQube issues with file and line, so they can actually be fixed.

The aggregated view groups by rule, which is right for seeing shape but useless for repair.
This prints one line per issue with its location.

USAGE
    python scripts/sonar_issue_locations.py --types BUG
    python scripts/sonar_issue_locations.py --types VULNERABILITY,SECURITY_HOTSPOT
"""

from __future__ import annotations

import argparse
import json
import urllib.parse
import urllib.request
from base64 import b64encode
from pathlib import Path

HOST = "http://localhost:9000"
TOKEN_FILE = Path("D:/Javier/Proyectos/_rag_springai_backups/oplog/sonar.token")


def call(path: str, params: dict) -> dict:
    token = TOKEN_FILE.read_text(encoding="utf-8").strip()
    url = f"{HOST}{path}?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url)
    req.add_header("Authorization", "Basic " + b64encode(f"{token}:".encode()).decode())
    with urllib.request.urlopen(req, timeout=60) as resp:
        return json.load(resp)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--types", default="BUG")
    ap.add_argument("--projects", default="insurance-ai-backend,insurance-ai-gateway")
    args = ap.parse_args()

    for project in args.projects.split(","):
        params = {"components": project, "resolved": "false", "ps": 500,
                  "types": args.types}
        try:
            data = call("/api/issues/search", params)
        except urllib.error.HTTPError as e:  # type: ignore[name-defined]
            print(f"{project}: HTTP {e.code}")
            continue
        issues = data.get("issues", [])
        print(f"\n=== {project}: {len(issues)} {args.types} ===")
        for i in issues:
            where = i.get("component", "").split(":")[-1]
            print(f"  {where}:{i.get('line', '?')}")
            print(f"    [{i.get('rule')}] {i.get('message', '')[:160]}")
    return 0


if __name__ == "__main__":
    import urllib.error  # noqa: E402
    raise SystemExit(main())
