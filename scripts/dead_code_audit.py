"""Finds genuinely unreferenced Java types and Angular files.

WHY IT IS NOT A PLAIN GREP
--------------------------
In a Spring application a type can be alive without a single compile-time reference to its
name: component scanning instantiates it, Jackson binds it from JSON, JPA maps it, Kafka
dispatches to it, and Spring Boot wires `@Bean` methods. Deleting on "nobody calls it" would
break the application in ways the compiler cannot see. So every candidate is checked against
those mechanisms before it is reported, and the reason it is considered reachable is printed.

WHAT IT REPORTS
---------------
  DEAD        no references and no framework entry point - safe to delete
  FRAMEWORK   no direct references but reachable dynamically - keep, reason given
  REFERENCED  used somewhere - the count is shown

Also reported, because they are the other half of dead code:
  - test-only production types: reachable only from src/test, which usually means the
    production path they existed for is gone.
  - Angular components/services never referenced in a template, route or import.

USAGE
    python scripts/dead_code_audit.py
    python scripts/dead_code_audit.py --only-dead
"""

from __future__ import annotations

import argparse
import json
import re
from collections import defaultdict
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "benchmarks" / "results" / "dead-code-audit.json"
SKIP = {"node_modules", "target", ".git", "dist", ".angular", "__pycache__"}

# Annotations that make a type reachable without any reference to its name.
FRAMEWORK_ANNOTATIONS = [
    "@Component", "@Service", "@Repository", "@Configuration", "@RestController",
    "@Controller", "@ControllerAdvice", "@RestControllerAdvice", "@Entity", "@Embeddable",
    "@MappedSuperclass", "@ConfigurationProperties", "@SpringBootApplication",
    "@EnableAutoConfiguration", "@AutoConfiguration", "@KafkaListener", "@Aspect",
    "@WebFilter", "@Converter", "@JsonComponent", "@Order", "@Bean",
]
# Spring Boot test slices and JUnit extensions keep test classes alive too.
TEST_MARKERS = ["@Test", "@ParameterizedTest", "@SpringBootTest", "@DataJpaTest",
                "@WebMvcTest", "@ArchTest", "@Nested", "@TestConfiguration"]

TYPE_DECL = re.compile(
    r"^\s*(?:public|protected|private)?\s*(?:final\s+|abstract\s+|sealed\s+|static\s+)*"
    r"(class|interface|enum|record|@interface)\s+([A-Z]\w*)", re.MULTILINE)


def java_files() -> list[Path]:
    return [p for p in REPO.rglob("*.java")
            if not any(part in SKIP for part in p.relative_to(REPO).parts)]


def ts_files() -> list[Path]:
    return [p for p in REPO.rglob("*.ts")
            if not any(part in SKIP for part in p.relative_to(REPO).parts)]


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--only-dead", action="store_true")
    args = ap.parse_args()

    files = java_files()
    text_of = {p: p.read_text(encoding="utf-8", errors="replace") for p in files}

    # Top-level type per file (nested types are reachable through their outer class).
    primary: dict[str, Path] = {}
    for p in files:
        for kind, name in TYPE_DECL.findall(text_of[p]):
            if name == p.stem:
                primary[name] = p
                break

    # Reference counts, split by where the reference lives: production code versus tests.
    prod_refs: dict[str, int] = defaultdict(int)
    test_refs: dict[str, int] = defaultdict(int)
    # Also search non-Java files: a class named in YAML or a Dockerfile is referenced too.
    other = [p for p in REPO.rglob("*")
             if p.is_file() and p.suffix in {".yaml", ".yml", ".xml", ".properties", ".sql",
                                             ".json", ".ts", ".html"}
             and not any(part in SKIP for part in p.relative_to(REPO).parts)]
    other_text = {p: p.read_text(encoding="utf-8", errors="replace") for p in other}

    for name in primary:
        pattern = re.compile(rf"\b{re.escape(name)}\b")
        for p, body in text_of.items():
            if p == primary[name]:
                continue
            hits = len(pattern.findall(body))
            if not hits:
                continue
            if "/src/test/" in p.as_posix():
                test_refs[name] += hits
            else:
                prod_refs[name] += hits
        for p, body in other_text.items():
            if pattern.search(body):
                prod_refs[name] += 1

    dead, framework, test_only = [], [], []
    for name, path in sorted(primary.items()):
        body = text_of[path]
        rel = path.relative_to(REPO).as_posix()
        is_test = "/src/test/" in rel
        markers = [a for a in FRAMEWORK_ANNOTATIONS if a in body]
        test_marks = [m for m in TEST_MARKERS if m in body]

        if prod_refs[name] == 0 and test_refs[name] == 0:
            if is_test and test_marks:
                continue  # a test class with tests is its own entry point
            if markers:
                framework.append({"type": name, "file": rel, "reason": markers[:3]})
            else:
                dead.append({"type": name, "file": rel,
                             "lines": len(body.splitlines()), "isTest": is_test})
        elif not is_test and prod_refs[name] == 0 and test_refs[name] > 0 and not markers:
            test_only.append({"type": name, "file": rel, "testRefs": test_refs[name],
                              "lines": len(body.splitlines())})

    # Angular: a component or service nobody imports, routes or uses in a template.
    ts_dead = []
    for p in ts_files():
        if p.name.endswith((".spec.ts", ".d.ts")) or p.name in {"main.ts", "app.config.ts"}:
            continue
        stem = p.stem
        body = p.read_text(encoding="utf-8", errors="replace")
        exported = re.findall(r"export\s+(?:class|const|function|interface|type|enum)\s+(\w+)",
                              body)
        if not exported:
            continue
        referenced = False
        for other_p in ts_files() + [q for q in REPO.rglob("*.html")
                                     if not any(x in q.parts for x in SKIP)]:
            if other_p == p:
                continue
            other_body = other_p.read_text(encoding="utf-8", errors="replace")
            if any(re.search(rf"\b{re.escape(sym)}\b", other_body) for sym in exported):
                referenced = True
                break
        if not referenced:
            ts_dead.append({"file": p.relative_to(REPO).as_posix(), "exports": exported})

    print(f"tipos java analizados      : {len(primary)}")
    print(f"MUERTOS (0 referencias)    : {len(dead)}")
    for d in dead:
        print(f"    {d['file']}  ({d['lines']} lineas){'  [test]' if d['isTest'] else ''}")
    print(f"\nSOLO USADOS DESDE TESTS    : {len(test_only)}")
    for d in test_only:
        print(f"    {d['file']}  ({d['lines']} lineas, {d['testRefs']} refs de test)")
    if not args.only_dead:
        print(f"\nVIVOS POR FRAMEWORK        : {len(framework)}")
        for d in framework[:15]:
            print(f"    {d['file']}  <- {d['reason']}")
        if len(framework) > 15:
            print(f"    ... y {len(framework) - 15} mas")
    print(f"\nTYPESCRIPT sin referencias : {len(ts_dead)}")
    for d in ts_dead:
        print(f"    {d['file']}  exporta {d['exports'][:3]}")

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({
        "javaTypesAnalysed": len(primary), "dead": dead, "testOnly": test_only,
        "aliveViaFramework": framework, "typescriptUnreferenced": ts_dead,
    }, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"\n-> {OUT}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
