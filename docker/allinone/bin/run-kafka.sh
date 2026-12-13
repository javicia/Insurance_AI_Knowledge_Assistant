#!/bin/bash
# Kafka 4.3.1 in KRaft mode (no ZooKeeper), on Temurin 21 for the same support reason as Keycloak.
#
# 512 MB heap against the 915 MB the standalone container was using: that figure was an unbounded
# default on a 15,5 GB host, not a requirement. This deployment has one broker, one partition set
# and a single producer/consumer pair for document events.
set -euo pipefail

export JAVA_HOME="$(/usr/local/bin/jvm-home.sh 21)"
export KAFKA_HEAP_OPTS="-Xms128m -Xmx512m"
export LOG_DIR=/var/lib/kafka/logs

exec /opt/kafka/bin/kafka-server-start.sh /etc/kafka/server.properties
