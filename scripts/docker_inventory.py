"""Classifies every container on this machine by ACCREDITED provenance.

The machine hosts several unrelated projects, so "it uses a PostgreSQL image" is not evidence of
ownership. Each container is classified from its own labels and state, never from its image name:

  com.docker.compose.project      -> which Compose project created it
  org.testcontainers              -> created by a test run, not by a deployment
  org.testcontainers.sessionId    -> which test session; an unknown/old session is an orphan
  State.Running                   -> an orphan that is RUNNING may belong to a live suite

Anything that cannot be tied to this repository is reported as `otro-proyecto` or
`procedencia-no-acreditada` and is never proposed for deletion.

USAGE
    python scripts/docker_inventory.py              # report only
    python scripts/docker_inventory.py --json       # machine-readable
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys

THIS_PROJECT = "insurance-knowledge-assistant"
CANDIDATE_PROJECT = "insurance-ai-candidate"
QUALITY_PROJECT = "insurance-ai-quality"

# The ONLY images this repository's test suites request, read off the source rather than guessed:
# TestcontainersConfiguration.java (pgvector, kafka) and KeycloakJwtValidationTest (keycloak).
#
# This list is what makes a deletion accreditable. Being a Testcontainers orphan is NOT enough:
# this machine also runs ibtracer, bps and xestionpca, whose suites leave orphans of their own
# (postgres:16.8-alpine, postgres:17-alpine, localstack, elasticmq, mockserver). Those are
# reported and never proposed for deletion.
OWN_TESTCONTAINERS_IMAGES = {
    "pgvector/pgvector:pg16",
    "apache/kafka:latest",
    "apache/kafka:4.3.1",
    "quay.io/keycloak/keycloak:26.0",
}

# Compose projects that belong to OTHER work on this machine. Named explicitly so they are never
# touched, matching the standing instruction about ibtracer, ibmmq, keycloak-local and bbdd-local.
FOREIGN_MARKERS = (
    "ibtracer", "ibmmq", "ibm-messaging", "xestionpca", "bps", "localstack",
    "elasticmq", "mssql", "sqlserver",
)


def inspect_all() -> list[dict]:
    ids = subprocess.run(["docker", "ps", "-aq"], capture_output=True, text=True).stdout.split()
    if not ids:
        return []
    raw = subprocess.run(["docker", "inspect", *ids], capture_output=True, text=True).stdout
    return json.loads(raw)


def classify(c: dict) -> tuple[str, str]:
    """Returns (category, reason). Only two categories are ever deletable."""
    name = c["Name"].lstrip("/")
    labels = c.get("Config", {}).get("Labels") or {}
    image = c.get("Config", {}).get("Image", "")
    running = c.get("State", {}).get("Running", False)
    project = labels.get("com.docker.compose.project", "")
    is_tc = "org.testcontainers" in labels or any(
        k.startswith("org.testcontainers") for k in labels
    )

    if name == THIS_PROJECT:
        return "runtime-permanente", "el contenedor del despliegue actual"

    if project == THIS_PROJECT and name.startswith("insurance-ai-"):
        return "despliegue-legado", f"proyecto compose {project}; conservar para el rollback"

    if project == CANDIDATE_PROJECT:
        return "candidato-migracion", f"proyecto compose {project}; validacion ya terminada"

    if project == QUALITY_PROJECT or "sonarqube" in name:
        return "herramienta-opcional", f"proyecto compose {project or '(sonarqube)'}"

    if is_tc or "ryuk" in image:
        session = labels.get("org.testcontainers.sessionId", "(sin sessionId)")
        reuse_hash = labels.get("org.testcontainers.hash")
        own = image in OWN_TESTCONTAINERS_IMAGES or "ryuk" in image
        if running:
            # "En ejecucion" is not the same as "en uso". withReuse(true) leaves containers running
            # on purpose so a later JVM can adopt them, so a running container with NO Maven or
            # Surefire JVM alive is a leftover, not an active fixture. Deciding this by process
            # rather than by container state is what lets the cleanup be both safe and complete.
            if not own:
                return "testcontainers-otro-proyecto", f"EN EJECUCION, imagen ajena {image}"
            if test_process_running():
                return "testcontainers-activo", f"EN EJECUCION con suite viva, sesion {session}"
            return "testcontainers-huerfano", (
                f"EN EJECUCION sin ninguna suite viva: sobrante de withReuse, imagen {image}"
            )
        if not own:
            return "testcontainers-otro-proyecto", (
                f"imagen {image} NO la usa ninguna suite de este repo; sesion {session}"
            )
        why = f"imagen {image}, sesion {session}"
        if reuse_hash:
            why += f", hash de reuso {reuse_hash[:12]} (withReuse lo excluyo de Ryuk)"
        return "testcontainers-huerfano", why

    blob = f"{name} {image} {project}".lower()
    if any(m in blob for m in FOREIGN_MARKERS):
        return "otro-proyecto", f"marcador externo en '{name}' / {image}"

    if project and project != THIS_PROJECT:
        return "otro-proyecto", f"proyecto compose {project}"

    # An unlabelled container created from an image this repo's tests also use. Unlabelled means
    # Testcontainers did not create it, or its labels were lost: not accreditable either way.
    if image in OWN_TESTCONTAINERS_IMAGES:
        return "procedencia-no-acreditada", (
            f"imagen {image} coincide con las de este repo pero NO tiene etiquetas que lo prueben"
        )

    return "procedencia-no-acreditada", f"sin etiquetas de proyecto; imagen {image}"


DELETABLE = {"testcontainers-huerfano", "candidato-migracion"}


def test_process_running() -> bool:
    """True if a Maven/Surefire JVM is alive, i.e. a suite may still own its containers.

    PowerShell rather than wmic: wmic is gone from current Windows 11 builds. If the query itself
    fails the answer is "unknown", and unknown must count as running - refusing to delete is
    recoverable, deleting a container out from under a live suite is not.
    """
    # Restricted to java.exe on purpose. Matching the command line alone matched this very query
    # and the shell running it, so the guard reported a live suite that did not exist. Maven and
    # the Surefire fork are both JVMs, so this is the precise test.
    query = (
        "Get-CimInstance Win32_Process | "
        "Where-Object { $_.Name -eq 'java.exe' -and "
        "$_.CommandLine -match 'surefire|maven|mvnw' } | "
        "Measure-Object | Select-Object -ExpandProperty Count"
    )
    result = subprocess.run(["powershell", "-NoProfile", "-Command", query],
                            capture_output=True, text=True)
    if result.returncode != 0:
        print("AVISO: no se pudo comprobar si hay suites activas; se asume que si.",
              file=sys.stderr)
        return True
    return result.stdout.strip() not in {"0", ""}


def remove(rows: list[dict], include_running: bool) -> int:
    """Removes ONLY the accredited categories. Never prunes, never touches volumes."""
    if test_process_running():
        print("ABORTADO: hay un proceso Maven/Surefire vivo; sus contenedores pueden estar en uso.",
              file=sys.stderr)
        return 1

    targets = [r for r in rows if r["category"] in DELETABLE
               and (include_running or not r["running"])]
    if not targets:
        print("nada que eliminar")
        return 0

    for r in targets:
        verb = "parando y eliminando" if r["running"] else "eliminando"
        print(f"{verb} {r['name']}  ({r['category']}) - {r['reason']}")
        if r["running"]:
            subprocess.run(["docker", "stop", r["name"]], capture_output=True, text=True)
        result = subprocess.run(["docker", "rm", "-f", r["name"]], capture_output=True, text=True)
        if result.returncode != 0:
            print(f"  FALLO: {result.stderr.strip()[:120]}", file=sys.stderr)

    print(f"\n{len(targets)} contenedores residuales eliminados. "
          "Volumenes, despliegue legado y otros proyectos intactos.")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true")
    parser.add_argument("--clean", action="store_true",
                        help="elimina SOLO testcontainers-huerfano y candidato-migracion parados")
    parser.add_argument("--include-running", action="store_true",
                        help="incluye tambien los que esten en ejecucion (leftovers de withReuse); "
                             "se aborta si hay un proceso Maven/Surefire vivo")
    args = parser.parse_args()

    rows = []
    for c in inspect_all():
        category, reason = classify(c)
        rows.append({
            "name": c["Name"].lstrip("/"),
            "image": c.get("Config", {}).get("Image", ""),
            "running": c.get("State", {}).get("Running", False),
            "created": c.get("Created", "")[:19],
            "category": category,
            "reason": reason,
            "deletable": category in DELETABLE and not c.get("State", {}).get("Running", False),
        })

    if args.json:
        print(json.dumps(rows, indent=2))
        return 0

    if args.clean:
        return remove(rows, include_running=args.include_running)

    order = ["runtime-permanente", "despliegue-legado", "herramienta-opcional",
             "testcontainers-activo", "testcontainers-huerfano", "candidato-migracion",
             "testcontainers-otro-proyecto", "otro-proyecto", "procedencia-no-acreditada"]
    for category in order:
        group = [r for r in rows if r["category"] == category]
        if not group:
            continue
        mark = "  [ELIMINABLE]" if category in DELETABLE else ""
        print(f"\n== {category}  ({len(group)}){mark}")
        for r in sorted(group, key=lambda x: x["created"]):
            state = "UP " if r["running"] else "   "
            print(f"  {state}{r['name']:<34}{r['created']}  {r['image'][:42]}")
            if category in DELETABLE or category == "testcontainers-activo":
                print(f"      -> {r['reason']}")

    deletable = [r for r in rows if r["deletable"]]
    print(f"\nTotal: {len(rows)} contenedores. Eliminables acreditados: {len(deletable)}.")
    print("No eliminables: despliegue legado (rollback), activos, otros proyectos y "
          "procedencia no acreditada.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
