#!/bin/bash
# Blocks until a service reports READY, by asking the service itself.
#
#   wait-for.sh <name> <timeout-seconds> <command...>
#
# The command is the service's own readiness interface - `pg_isready`, an OIDC discovery
# document, an actuator readiness endpoint - never a sleep. The distinction is the whole point:
# a started process is not an available service, and an available service is not a ready one.
# PostgreSQL accepts a TCP connection while still in recovery; Keycloak serves HTTP for a long
# while before its realm exists; the backend answers /actuator/health/liveness before Flyway has
# finished. Sleeping long enough to cover the worst case makes every start slow and still fails
# on a bad day.
#
# On timeout this exits non-zero, which makes s6-rc fail the dependent service rather than start
# it against something that is not there.
set -uo pipefail

name="$1"; shift
timeout="$1"; shift

# Some probes are not cheap. `kafka-broker-api-versions.sh` starts a JVM per attempt, so at the
# default 2 s interval it launched 29 JVMs that competed for CPU with the broker they were waiting
# for - the probe was starving its own subject, and Kafka missed a 120 s budget it had met in 26 s
# when the machine was quieter. Callers with an expensive probe raise this.
interval="${WAIT_FOR_INTERVAL:-2}"

start=$(date +%s)
attempt=0
until "$@" >/dev/null 2>&1; do
  attempt=$((attempt + 1))
  elapsed=$(($(date +%s) - start))
  if [ "$elapsed" -ge "$timeout" ]; then
    echo "[readiness] $name NO esta listo tras ${elapsed}s (${attempt} intentos): $*" >&2
    exit 1
  fi
  # A fixed interval. Backoff would only delay the common case.
  sleep "$interval"
done

echo "[readiness] $name listo en $(($(date +%s) - start))s"
