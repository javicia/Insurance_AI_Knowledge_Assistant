#!/bin/bash
# Spring Cloud Gateway, on Temurin 25. Measured at 280 MB in its own container under a 768 MB
# limit; 512 MB of heap is comfortable for a reactive proxy that holds no business state.
set -euo pipefail

JAVA_HOME="$(/usr/local/bin/jvm-home.sh 25)"
exec "$JAVA_HOME/bin/java" \
  -Xms96m -Xmx512m \
  -XX:+UseSerialGC \
  -XX:MaxMetaspaceSize=192m \
  -Djava.security.egd=file:/dev/urandom \
  ${GATEWAY_JAVA_OPTS:-} \
  -jar /opt/app/gateway.jar
