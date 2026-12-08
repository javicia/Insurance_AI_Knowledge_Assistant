#!/usr/bin/env python3
"""Imprime la identidad del despliegue y el estado del corpus (FASE 36).

    python scripts/fase36_deployment_identity.py

Existe como script y no como una linea de shell porque el `python -c` con varias lineas se rompe
en este entorno (Git-bash sobre Windows mangla el citado), y la identidad del artefacto es
precisamente el dato que no conviene leer mal.

SOLO LECTURA.
"""

from __future__ import annotations

import json
import subprocess
import sys
import urllib.parse
import urllib.request

KEYCLOAK = "http://localhost:8180/realms/insurance-ai"
BACKEND = "http://localhost:8080"
EDGE = "http://localhost:8000"

FIELDS = ("gitCommit", "buildTime", "applicationVersion", "chatProvider", "embeddingProvider",
          "embeddingModel", "embeddingDimensions", "similarityMetric", "vectorStoreIdentity")


def token() -> str:
    body = urllib.parse.urlencode({
        "grant_type": "password", "client_id": "insurance-ai-e2e-test",
        "client_secret": "e2e-test-dev-secret-never-used-in-production",
        "username": "alice.user", "password": "alice-password",
    }).encode()
    request = urllib.request.Request(f"{KEYCLOAK}/protocol/openid-connect/token", data=body)
    request.add_header("Content-Type", "application/x-www-form-urlencoded")
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)["access_token"]


def get(url: str, bearer: str | None = None) -> dict:
    headers = {"Authorization": f"Bearer {bearer}"} if bearer else {}
    request = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(request, timeout=20) as response:
        return json.load(response)


def psql(sql: str) -> str:
    result = subprocess.run(
        ["docker", "exec", "insurance-ai-postgres", "psql", "-U", "insurance_ai",
         "-d", "insurance_ai", "-tA", "-c", sql],
        capture_output=True, text=True, encoding="utf-8")
    return result.stdout.strip()


def main() -> int:
    print("== Identidad del despliegue ==")
    try:
        info = get(f"{BACKEND}/actuator/info", token()).get("deployment", {})
        for field in FIELDS:
            print(f"  {field:22} {info.get(field)}")
    except Exception as error:  # noqa: BLE001
        print(f"  no se pudo leer /actuator/info: {type(error).__name__}")
        return 1

    print("\n== Salud ==")
    for label, url in (("agregado", f"{BACKEND}/actuator/health"),
                       ("readiness", f"{BACKEND}/actuator/health/readiness"),
                       ("liveness", f"{BACKEND}/actuator/health/liveness"),
                       ("borde", f"{EDGE}/api/health")):
        try:
            print(f"  {label:10} {get(url).get('status')}")
        except Exception as error:  # noqa: BLE001
            print(f"  {label:10} ERROR {type(error).__name__}")

    print("\n== Corpus e integridad ==")
    print("  documentos/chunks/vectores : " + psql(
        "SELECT (SELECT count(*) FROM documents)||'/'||(SELECT count(*) FROM document_chunks)"
        "||'/'||(SELECT count(*) FROM vector_store_bge_m3)"))
    print("  excluidos (sinteticos)     : " + psql("SELECT count(*) FROM excluded_document_versions"))
    print("  aislados (TEST_FIXTURE)    : " + psql(
        "SELECT count(*) FROM document_corpus_scope WHERE scope='TEST_FIXTURE'"))
    print("  huerfanos                  : " + psql(
        "SELECT 'chunks_sin_version='||(SELECT count(*) FROM document_chunks c WHERE NOT EXISTS"
        "(SELECT 1 FROM document_versions v WHERE v.id=c.document_version_id))||"
        "' vectores_sin_chunk='||(SELECT count(*) FROM vector_store_bge_m3 x WHERE NOT EXISTS"
        "(SELECT 1 FROM document_chunks c WHERE c.id=x.id))"))
    print("  migraciones Flyway         : " + psql(
        "SELECT count(*)||' aplicadas, '||count(*) FILTER (WHERE success)||' correctas, "
        "ultima='||max(version::numeric) FROM flyway_schema_history"))
    print("  identidad de embeddings    : " + psql(
        "SELECT vector_table||' | '||provider||' '||model||' | '||dimensions||'d | '"
        "||similarity_metric||' | chunks '||corpus_chunk_count FROM embedding_identity"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
