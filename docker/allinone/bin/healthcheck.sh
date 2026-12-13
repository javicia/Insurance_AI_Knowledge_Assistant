#!/bin/bash
# Container health. Deliberately asks every critical service, not the supervisor.
#
# "s6 is still running" is not health: s6 stays up precisely so it can restart a dead service, so
# a supervisor-based check reports healthy while PostgreSQL is down and every question fails. The
# brief calls this out, and the current multi-container deployment already learned it once - the
# aggregate /actuator/health said UP with Ollama stopped.
#
# Ollama is probed but NOT fatal. It runs on the Windows host, outside this container's control,
# and the application is designed to degrade rather than die when the model is unreachable:
# marking the container unhealthy would make Docker restart PostgreSQL, Kafka and Keycloak over
# an external dependency they have nothing to do with.
set -uo pipefail

fail=0
note() { echo "$1"; }

check() {
  local name="$1"; shift
  if "$@" >/dev/null 2>&1; then
    note "  OK        $name"
  else
    note "  CRITICO   $name"
    fail=1
  fi
}

soft_check() {
  local name="$1"; shift
  if "$@" >/dev/null 2>&1; then
    note "  OK        $name"
  else
    note "  DEGRADADO $name (no critico)"
  fi
}

check "postgres"  pg_isready -h 127.0.0.1 -p 5432 -U insurance_ai -d insurance_ai
check "kafka"     /opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server 127.0.0.1:9092
check "keycloak"  curl -fsS -o /dev/null --max-time 5 http://127.0.0.1:8180/realms/insurance-ai/.well-known/openid-configuration
check "backend"   curl -fsS -o /dev/null --max-time 10 http://127.0.0.1:8080/actuator/health/liveness
check "gateway"   curl -fsS -o /dev/null --max-time 5 http://127.0.0.1:8082/actuator/health
# The public edge, through the WAF, which is the only path a browser uses.
check "edge"      curl -fsS -o /dev/null --max-time 5 http://127.0.0.1:8000/

soft_check "ollama (host)" curl -fsS -o /dev/null --max-time 5 "${OLLAMA_PROBE_URL:-http://host.docker.internal:11434/api/tags}"

exit "$fail"
