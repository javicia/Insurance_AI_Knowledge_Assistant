#!/bin/bash
# Keycloak 26 on Temurin 21, NOT 25.
#
# Keycloak 26's supported Java matrix is 17 and 21. Quarkus refuses to start on a JVM it does not
# recognise, and guessing 25 would trade a deterministic second JRE (~180 MB in the image) for a
# build-and-fail cycle plus a fragile deployment. The Spring applications keep 25.
#
# `start` with an explicit hostname, not start-dev: dev mode disables hostname verification and
# would hand out issuer URLs that the browser cannot resolve through the edge.
set -euo pipefail

export JAVA_HOME="$(/usr/local/bin/jvm-home.sh 21)"
# Heap bounds only - NO collector flag. Keycloak's own kc.sh already puts a collector in JAVA_OPTS,
# so appending a second one makes the JVM refuse to start outright with "Multiple garbage
# collectors selected", and s6 then restarts it forever: the container stayed "health: starting"
# while Keycloak crash-looped, which is how this was found.
# The explicit ceiling still matters - inside one cgroup a percentage-based heap would let this
# JVM claim what PostgreSQL, Kafka and the two Spring applications need.
export JAVA_OPTS_APPEND="-Xms96m -Xmx512m ${KEYCLOAK_JAVA_OPTS:-}"

# --import-realm on every start, not only the first: Keycloak's default strategy skips realms that
# already exist, so a restored volume keeps its own users and clients while an empty one gets a
# working identity provider. init-dirs.sh stages the export into the volume beforehand.
#
# No --health-enabled: it is a BUILD-time option and `start --optimized` rejects it outright
# ("not usable with pre-built image"), which crash-looped Keycloak while the container sat in
# "health: starting". Nothing here needs it - both the s6 readiness probe and the container health
# check ask for the realm's OIDC discovery document instead, which is the stronger question: it
# proves the realm EXISTS, where /health/ready only proves Keycloak is running. The
# multi-container deployment needed /health precisely because its probe could not tell the two
# apart.
exec /opt/keycloak/bin/kc.sh start \
  --optimized \
  --import-realm \
  --http-enabled=true \
  --http-port=8180 \
  --hostname-strict=false \
  --proxy-headers=xforwarded
