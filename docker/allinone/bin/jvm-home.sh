#!/bin/bash
# Prints the JAVA_HOME for a requested Temurin major version.
#
# Resolved rather than hardcoded: Adoptium's Debian packages install to an architecture-suffixed
# directory (temurin-21-jre-amd64 on x86_64, -arm64 elsewhere), and assuming the unsuffixed name
# failed with a bare exit 127 that said nothing about a path. Fails loudly instead.
set -euo pipefail

major="$1"
for candidate in /usr/lib/jvm/temurin-"${major}"-jre* /usr/lib/jvm/temurin-"${major}"*; do
  if [ -x "$candidate/bin/java" ]; then
    echo "$candidate"
    exit 0
  fi
done
echo "FATAL: no se encontro un JRE Temurin ${major} en /usr/lib/jvm" >&2
exit 1
