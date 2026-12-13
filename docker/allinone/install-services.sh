#!/bin/bash
# Builds the s6-rc service tree for the all-in-one image.
#
# WHY s6-overlay AND NOT A START SCRIPT OR supervisord
# ----------------------------------------------------
# A shell script that backgrounds processes and ends in `tail -f /dev/null` fails at exactly the
# moments that matter: it does not reap orphaned grandchildren (they accumulate as zombies under
# PID 1), it does not forward SIGTERM so `docker stop` becomes `docker kill` after the grace
# period, and it reports the container as healthy while any service inside is dead.
#
# supervisord fixes the restart story but is still a poor PID 1 - it was written to be supervised
# by init, not to be init - and it has no notion of "service B must not start until service A is
# READY", only "started".
#
# s6-overlay gives all three: a correct PID 1 that reaps, ordered startup through a dependency
# graph, and readiness notification so a dependent service waits for the thing it needs to be
# usable rather than merely running.
#
# WHY THE TREE IS GENERATED HERE INSTEAD OF COMMITTED AS ~40 FILES
# ----------------------------------------------------------------
# s6-rc's source format is one directory per service with a handful of one-line files. Checked in
# literally it is forty files whose relationships are invisible; written here the whole dependency
# graph and every readiness probe is readable in one place.
set -euo pipefail

SV=/etc/s6-overlay/s6-rc.d
mkdir -p "$SV/user/contents.d"

# ---------------------------------------------------------------------------- helpers

# longrun <name> <dependencies...> - a supervised process. The run script is appended by caller.
new_longrun() {
  local name="$1"; shift
  mkdir -p "$SV/$name/dependencies.d"
  echo longrun > "$SV/$name/type"
  for dep in "$@"; do touch "$SV/$name/dependencies.d/$dep"; done
  touch "$SV/user/contents.d/$name"
}

# kill_after <name> <milliseconds> - bound how long a service may take to stop.
#
# NOT optional, and not a safety net: without a timeout-kill file s6-supervise sends SIGTERM and
# then waits FOREVER. Measured on this image: every service tore down in 57 s except Kafka, which
# took 280 s on its own, so `docker stop` blew through a 300 s grace period and the container was
# SIGKILLed - exit 137 - after s6 had reported every service stopped cleanly.
#
# The value per service is chosen by what a SIGKILL would cost:
#   postgres  generous. The one service that must never be killed mid-write; measured at 27 s.
#   kafka     crash-safe by design - it replays its log - so a bounded kill is acceptable.
#   keycloak  measured at 17 s; its store is an H2 file it reopens.
#   backend / gateway  stateless JVMs, measured under 10 s.
#   nginx / otel       sub-second.
kill_after() {
  echo "$2" > "$SV/$1/timeout-kill"
}

# oneshot <name> <dependencies...> - runs once to completion, used for ordering and readiness.
new_oneshot() {
  local name="$1"; shift
  mkdir -p "$SV/$name/dependencies.d"
  echo oneshot > "$SV/$name/type"
  for dep in "$@"; do touch "$SV/$name/dependencies.d/$dep"; done
  touch "$SV/user/contents.d/$name"
}

# ------------------------------------------------------------------ 1. directories and ownership
# A oneshot rather than Dockerfile RUN: the data directories live on volumes that are mounted at
# RUNTIME, so their ownership cannot be fixed at build time.
new_oneshot init-dirs
cat > "$SV/init-dirs/up" <<'EOF'
/usr/local/bin/init-dirs.sh
EOF

# ------------------------------------------------------------------------------- 2. postgresql
new_longrun postgres init-dirs
kill_after postgres 120000
cat > "$SV/postgres/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
s6-setuidgid postgres
/usr/lib/postgresql/16/bin/postgres -D /var/lib/postgresql/data -c config_file=/etc/postgresql/postgresql.conf
EOF

# Readiness, not liveness: `pg_isready` answers "accepting connections", which is what every
# dependent service actually needs. A started postmaster still rejects connections during
# recovery, and that window is where naive sleeps fail.
new_oneshot postgres-ready postgres
cat > "$SV/postgres-ready/up" <<'EOF'
# 600 s, and the number comes from a measurement on the real data directory, not from caution.
#
# After an unclean stop PostgreSQL fsyncs the ENTIRE data directory before it begins redo. On this
# host that was logged at "syncing data directory (fsync), elapsed time: 190.90 s" and still had
# not finished, so a 180 s budget expired on a recovery that was going to succeed - and because a
# failed oneshot stops the container (S6_BEHAVIOUR_IF_STAGE2_FAILS=2), the cutover killed its own
# database mid-recovery. The data was never at risk, redo restarts from the same checkpoint, but
# the container could not start.
#
# The unclean stop was not this image's doing: the multi-container deployment declared no
# stop_grace_period, so `docker compose stop` gave the postmaster Docker's default 10 s and then
# SIGKILLed it - something that had been happening on every stop of the old stack. This deployment
# declares 180 s precisely so the recovery path stops being the normal path.
/usr/local/bin/wait-for.sh postgres 600 pg_isready -h 127.0.0.1 -p 5432 -U insurance_ai -d insurance_ai
EOF

# -------------------------------------------------------------------------------------- 3. kafka
new_longrun kafka init-dirs
kill_after kafka 60000
cat > "$SV/kafka/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
s6-setuidgid kafka
importas -i HOME HOME
/usr/local/bin/run-kafka.sh
EOF

# 10 s between attempts, not the default 2: this probe starts a JVM every time it runs. At 2 s it
# launched 29 of them in 120 s, all competing for CPU with the broker they were waiting for, and
# Kafka missed a budget it had met in 26 s on a quieter machine. 300 s because everything here
# shares one container with two more JVMs, a database and the host's CPU-bound model.
new_oneshot kafka-ready kafka
cat > "$SV/kafka-ready/up" <<'EOF'
export WAIT_FOR_INTERVAL 10
/usr/local/bin/wait-for.sh kafka 300 /opt/kafka/bin/kafka-broker-api-versions.sh --bootstrap-server 127.0.0.1:9092
EOF

# ----------------------------------------------------------------------------------- 4. keycloak
# Depends on postgres-ready only for ordering fairness; it uses its own file store, so it does
# not actually need the database. Declared anyway so startup is deterministic under memory
# pressure rather than three JVMs racing each other.
new_longrun keycloak postgres-ready
kill_after keycloak 45000
cat > "$SV/keycloak/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
s6-setuidgid keycloak
/usr/local/bin/run-keycloak.sh
EOF

new_oneshot keycloak-ready keycloak
cat > "$SV/keycloak-ready/up" <<'EOF'
# 300 s. `kc.sh build` already ran at image build time, so `start --optimized` does not re-augment
# and this should take tens of seconds - but Quarkus augmentation was measured at ~10 minutes on
# this very host, so the margin reflects the machine rather than the happy path. The container
# dies if this expires, and the realm import runs within this window on a clean volume.
/usr/local/bin/wait-for.sh keycloak 300 curl -fsS -o /dev/null http://127.0.0.1:8180/realms/insurance-ai/.well-known/openid-configuration
EOF

# ------------------------------------------------------------------------------------ 5. backend
# Flyway runs inside the backend on startup, so "backend ready" implies "schema migrated".
new_longrun backend postgres-ready kafka-ready keycloak-ready
kill_after backend 30000
cat > "$SV/backend/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
s6-setuidgid app
/usr/local/bin/run-backend.sh
EOF

# LIVENESS, not readiness. S6_BEHAVIOUR_IF_STAGE2_FAILS=2 means a failed oneshot takes the whole
# container down, and `readiness` includes the embedding-model indicator: with the host's Ollama
# stopped it reports DOWN, so this probe would refuse to start PostgreSQL, Kafka and Keycloak over
# an external dependency none of them needs. That is the same mistake the multi-container
# deployment already made and corrected - its healthcheck was moved off the aggregate for exactly
# this reason - and it would break the designed degradation when the model is unreachable.
# Liveness still implies the schema is migrated: Flyway runs before the context is ready.
new_oneshot backend-ready backend
cat > "$SV/backend-ready/up" <<'EOF'
/usr/local/bin/wait-for.sh backend 420 curl -fsS -o /dev/null http://127.0.0.1:8080/actuator/health/liveness
EOF

# ------------------------------------------------------------------------------------ 6. gateway
new_longrun gateway backend-ready
kill_after gateway 30000
cat > "$SV/gateway/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
s6-setuidgid app
/usr/local/bin/run-gateway.sh
EOF

new_oneshot gateway-ready gateway
cat > "$SV/gateway-ready/up" <<'EOF'
/usr/local/bin/wait-for.sh gateway 240 curl -fsS -o /dev/null http://127.0.0.1:8082/actuator/health
EOF

# ------------------------------------------------------------------- 7. nginx: WAF + static front
# One nginx process serves both roles: the public edge on 8000 with ModSecurity, and the Angular
# bundle on an internal port. Two nginx instances would be two supervised processes for no
# architectural gain - the separation that matters (edge rules vs static assets) is expressed in
# the server blocks, and the request path is unchanged.
new_oneshot init-frontend
cat > "$SV/init-frontend/up" <<'EOF'
/usr/local/bin/init-frontend.sh
EOF

new_longrun nginx gateway-ready init-frontend
kill_after nginx 10000
cat > "$SV/nginx/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
/usr/sbin/nginx -g "daemon off;"
EOF

new_oneshot nginx-ready nginx
cat > "$SV/nginx-ready/up" <<'EOF'
/usr/local/bin/wait-for.sh nginx 120 curl -fsS -o /dev/null http://127.0.0.1:8000/
EOF

# --------------------------------------------------------------- 8. observability (otel collector)
# The minimum that keeps the audit/security-event pipeline working. Jaeger's UI is a development
# convenience and is NOT included: it would add a second long-running Java-free service and a
# published port for something no production path depends on. Traces are still exported by the
# collector, so dropping the UI loses a viewer, not the data.
new_longrun otel init-dirs
kill_after otel 10000
cat > "$SV/otel/run" <<'EOF'
#!/command/execlineb -P
fdmove -c 2 1
s6-setuidgid app
/usr/local/bin/otelcol-contrib --config /etc/otel/config.yaml
EOF

echo "servicios s6-rc creados:"
ls -1 "$SV/user/contents.d"
