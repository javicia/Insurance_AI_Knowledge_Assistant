#!/bin/bash
# The Spring Boot backend, on Temurin 25.
#
# Heap sized from measurement, not habit: the separate container ran in a 1,5 GB limit and was
# using 370 MB. 768 MB of heap leaves headroom for the pgvector result sets without reserving
# memory that Ollama needs - the host has already dropped Docker and Ollama under load twice, and
# everything in this container now competes with a CPU-bound 3B model on the same machine.
#
# MaxRAMPercentage is deliberately NOT used: inside an all-in-one container the cgroup limit
# covers PostgreSQL, Kafka, Keycloak and two JVMs, so a percentage of it would let one JVM claim
# memory the others need. An explicit ceiling per process is the only honest division.
set -euo pipefail

JAVA_HOME="$(/usr/local/bin/jvm-home.sh 25)"
exec "$JAVA_HOME/bin/java" \
  -Xms128m -Xmx768m \
  -XX:+UseSerialGC \
  -XX:MaxMetaspaceSize=256m \
  -Djava.security.egd=file:/dev/urandom \
  -Dspring.profiles.active="${SPRING_PROFILES_ACTIVE:-}" \
  ${BACKEND_JAVA_OPTS:-} \
  -jar /opt/app/backend.jar
