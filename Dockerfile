# All-in-one image: the whole Insurance Knowledge Assistant in a single permanent container.
#
# WHY ONE BASE AND NOT COPIED BINARIES
# ------------------------------------
# The components this replaces ship on five different distributions: the WAF on Debian 13,
# pgvector on Debian 12, Keycloak on RHEL 9.5, Kafka on Alpine 3.23 and Temurin on Ubuntu 24.04.
# Copying compiled binaries between them is fragile - different glibc, different library paths -
# so everything is installed from the chosen base's own ecosystem instead.
#
# The base is Debian 12 (bookworm), and that is forced by the data, not by taste: the existing
# $PGDATA was written by pgvector/pgvector:pg16, which is Debian 12 running PostgreSQL 16. A
# different base means a different PostgreSQL packaging and a data directory that may refuse to
# start - the one failure that would lose the corpus, 1.661 embeddings and 4.470 audit records.
#
# pgvector itself is copied from the official image rather than installed from PGDG, because
# PGDG currently offers 1.0.0 while the live database has extension version 0.8.6. Same distro
# and same PostgreSQL major, so the module is binary-compatible, and the extension version is
# preserved exactly instead of being silently upgraded under the vectors.

# ============================================================ stage 1: backend jar
FROM eclipse-temurin:25-jdk-noble AS backend-build
WORKDIR /src
# Wrapper and POM first: dependency resolution is the slow half and only needs to rerun when the
# POM changes, not on every source edit.
COPY backend/.mvn/ .mvn/
COPY backend/mvnw backend/pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY backend/src/ src/
# Tests are NOT run here. They need Testcontainers, which needs a Docker socket, and mounting the
# socket into a build is both a privilege escalation and forbidden by the brief. The suite runs
# on the host, where it already passes 744/744.
RUN ./mvnw -B -q -DskipTests package && cp target/*.jar /tmp/backend.jar

# ============================================================ stage 2: gateway jar
FROM eclipse-temurin:25-jdk-noble AS gateway-build
WORKDIR /src
COPY gateway/.mvn/ .mvn/
COPY gateway/mvnw gateway/pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY gateway/src/ src/
RUN ./mvnw -B -q -DskipTests package && cp target/*.jar /tmp/gateway.jar

# ============================================================ stage 3: Angular bundle
FROM node:22-slim AS frontend-build
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json ./
# `npm ci` for a reproducible tree; omit=dev would drop the Angular compiler the build needs.
#
# --legacy-peer-deps is required, not cosmetic: npm 10's strict peer resolver aborts on this
# lockfile with "Cannot read properties of null (reading 'edgesOut')". The same flag was needed
# to install @vitest/coverage-v8 on the host, so this keeps the image's dependency tree
# resolving exactly the way the committed lockfile was produced.
RUN npm ci --no-audit --no-fund --legacy-peer-deps
COPY frontend/ ./
RUN npm run build -- --configuration production

# ============================================================ stage 4: pgvector module
# Only the extension artefacts are taken, and only from the image that produced the live data.
FROM pgvector/pgvector:pg16 AS pgvector-src

# ============================================================ stage 5: runtime
FROM debian:bookworm-slim AS runtime

ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    PGDATA=/var/lib/postgresql/data \
    KAFKA_VERSION=4.3.1 \
    KEYCLOAK_VERSION=26.0.7 \
    S6_OVERLAY_VERSION=3.2.0.2 \
    OTELCOL_VERSION=0.114.0 \
    # Give every service a chance to shut down cleanly before s6 escalates. Two JVMs, a broker
    # and a database all need to flush.
    S6_KILL_GRACETIME=15000 \
    S6_SERVICES_GRACETIME=15000 \
    # A failing oneshot (a readiness probe that timed out) must stop the container, not leave it
    # running with a half-started stack reporting success.
    S6_BEHAVIOUR_IF_STAGE2_FAILS=2 \
    S6_KEEP_ENV=1

# ---- OS packages: nginx + ModSecurity + CRS + PostgreSQL 16, all native to this distro.
# ModSecurity is a real Debian module here (libnginx-mod-http-modsecurity), which is why this
# base was viable at all - building the connector from source was the main risk and it is gone.
RUN set -eux; \
    apt-get update; \
    apt-get install -y --no-install-recommends \
        ca-certificates curl gnupg xz-utils procps tini \
        nginx libnginx-mod-http-modsecurity modsecurity-crs \
        locales; \
    install -d /usr/share/postgresql-common/pgdg; \
    curl -fsSL -o /usr/share/postgresql-common/pgdg/apt.postgresql.org.asc \
        https://www.postgresql.org/media/keys/ACCC4CF8.asc; \
    echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] http://apt.postgresql.org/pub/repos/apt bookworm-pgdg main" \
        > /etc/apt/sources.list.d/pgdg.list; \
    curl -fsSL https://packages.adoptium.net/artifactory/api/gpg/key/public \
        | gpg --dearmor -o /usr/share/keyrings/adoptium.gpg; \
    echo "deb [signed-by=/usr/share/keyrings/adoptium.gpg] https://packages.adoptium.net/artifactory/deb bookworm main" \
        > /etc/apt/sources.list.d/adoptium.list; \
    apt-get update; \
    # `postgres` is created HERE, with uid 999, BEFORE postgresql-16 is installed:
    # postgresql-common only creates the account if it is missing, so the package adopts this one.
    # 999 is the uid that owns the existing $PGDATA (measured in the pgvector image), and matching
    # it is what keeps the cutover reversible - PostgreSQL refuses to start on a data directory it
    # does not own, so chowning the real data would strip the previous stack of the ability to read
    # it. Renumbering afterwards with usermod was the first attempt and it hung for minutes on this
    # filesystem, since it rewrites the home directory and every file it can find.
    # The GID is left to the system: gid 999 is already systemd-journal in this base image, and
    # PostgreSQL's startup check is on the data directory's OWNER, not its group.
    groupadd -r postgres; \
    useradd -r -u 999 -g postgres -d /var/lib/postgresql -s /bin/bash postgres; \
    apt-get install -y --no-install-recommends \
        postgresql-16 postgresql-client-16 \
        temurin-25-jre temurin-21-jre; \
    test "$(id -u postgres)" = 999 || { echo "FATAL: postgres no quedo en uid 999" >&2; exit 1; }; \
    rm -rf /var/lib/apt/lists/*

# ---- en_US.UTF-8, because the existing cluster was created with it.
#
# Found by running the candidate against a copy of the real $PGDATA: PostgreSQL recovered, started
# and then refused EVERY connection with "database locale is incompatible with operating system".
# All five databases are collate=en_US.utf8 ctype=en_US.utf8 (the default of the official postgres
# image), the `locales` package only generates C.UTF-8 by default, and a collation the OS cannot
# provide is a hard error rather than a fallback.
#
# This is the failure mode the brief most wanted avoided: the container reports itself up, nginx
# answers, the supervisor is happy, and the product is dead because no connection to the database
# can be opened. It is also invisible to a clean install, which creates its own cluster.
#
# A separate layer on purpose: the apt layer above takes over an hour on this host and must not be
# invalidated by a locale fix.
RUN set -eux; \
    echo "en_US.UTF-8 UTF-8" >> /etc/locale.gen; \
    locale-gen; \
    locale -a | grep -qx 'en_US.utf8' \
        || { echo "FATAL: en_US.utf8 no se genero; el cluster existente no abriria" >&2; exit 1; }

# ---- pgvector 0.8.6, from the image that wrote the existing vectors.
COPY --from=pgvector-src /usr/lib/postgresql/16/lib/vector.so /usr/lib/postgresql/16/lib/
COPY --from=pgvector-src /usr/share/postgresql/16/extension/vector* /usr/share/postgresql/16/extension/

# ---- s6-overlay: correct PID 1, child reaping, signal propagation, ordered startup.
RUN set -eux; \
    arch="$(dpkg --print-architecture)"; \
    case "$arch" in amd64) s6arch=x86_64 ;; arm64) s6arch=aarch64 ;; *) echo "arch $arch no soportada" >&2; exit 1 ;; esac; \
    curl -fsSL -o /tmp/s6-noarch.tar.xz \
        "https://github.com/just-containers/s6-overlay/releases/download/v${S6_OVERLAY_VERSION}/s6-overlay-noarch.tar.xz"; \
    curl -fsSL -o /tmp/s6-arch.tar.xz \
        "https://github.com/just-containers/s6-overlay/releases/download/v${S6_OVERLAY_VERSION}/s6-overlay-${s6arch}.tar.xz"; \
    tar -C / -Jxpf /tmp/s6-noarch.tar.xz; \
    tar -C / -Jxpf /tmp/s6-arch.tar.xz; \
    rm /tmp/s6-*.tar.xz

# ---- Kafka and Keycloak: JVM tarballs, so they run on the JREs already installed.
RUN set -eux; \
    curl -fsSL -o /tmp/kafka.tgz \
        "https://downloads.apache.org/kafka/${KAFKA_VERSION}/kafka_2.13-${KAFKA_VERSION}.tgz" \
     || curl -fsSL -o /tmp/kafka.tgz \
        "https://archive.apache.org/dist/kafka/${KAFKA_VERSION}/kafka_2.13-${KAFKA_VERSION}.tgz"; \
    mkdir -p /opt/kafka; tar -C /opt/kafka --strip-components=1 -xzf /tmp/kafka.tgz; rm /tmp/kafka.tgz; \
    # Kafka ships Windows scripts and its own test fixtures; neither belongs in a runtime image.
    rm -rf /opt/kafka/bin/windows /opt/kafka/site-docs; \
    curl -fsSL -o /tmp/keycloak.tgz \
        "https://github.com/keycloak/keycloak/releases/download/${KEYCLOAK_VERSION}/keycloak-${KEYCLOAK_VERSION}.tar.gz"; \
    mkdir -p /opt/keycloak; tar -C /opt/keycloak --strip-components=1 -xzf /tmp/keycloak.tgz; rm /tmp/keycloak.tgz

# ---- OpenTelemetry collector binary only (no package manager, no extra layers).
RUN set -eux; \
    arch="$(dpkg --print-architecture)"; \
    curl -fsSL -o /tmp/otelcol.tar.gz \
        "https://github.com/open-telemetry/opentelemetry-collector-releases/releases/download/v${OTELCOL_VERSION}/otelcol-contrib_${OTELCOL_VERSION}_linux_${arch}.tar.gz"; \
    tar -C /usr/local/bin -xzf /tmp/otelcol.tar.gz otelcol-contrib; rm /tmp/otelcol.tar.gz

# ---- Service accounts. Every process runs as its own unprivileged user; only s6 is root, and
#      only so it can drop privileges per service. No process runs the container privileged.
#      The UIDs are PINNED to the ones that own the existing volumes, which is what makes the
#      cutover reversible. Measured, not guessed: postgres is 999:999 in the pgvector image,
#      appuser is 1000:1000 in apache/kafka, and keycloak is 1000:0 in the quay image.
#
#      If these differed, init-dirs.sh would chown the real data to this image's UIDs and the
#      PREVIOUS stack could no longer read it - PostgreSQL refuses to start on a data directory it
#      does not own - so the rollback would be gone precisely when it was needed. Matching the
#      UIDs also skips a recursive chown over a 155 MB data directory and a 1,1 GB Kafka log on
#      every single start.
#
#      Keycloak is the one that cannot match: uid 1000 is already Kafka's, and two users cannot
#      share it. It gets 1001 with PRIMARY GROUP 0 instead - the same group the quay image runs
#      with - so init-dirs.sh grants access with chmod g+w and leaves ownership at 1000:0. A mode
#      change is reversible in a way a chown is not: the old Keycloak still owns its files.
#      `postgres` is already uid 999: it is created in the apt layer above, before postgresql-16.
RUN set -eux; \
    groupadd -r -g 1000 kafka && useradd -r -u 1000 -g kafka -d /var/lib/kafka -s /usr/sbin/nologin kafka; \
    useradd  -r -u 1001 -g 0  -d /opt/keycloak -s /usr/sbin/nologin keycloak; \
    groupadd -r app      && useradd -r -g app      -d /opt/app          -s /usr/sbin/nologin app; \
    install -d -o postgres -g postgres -m 0750 /var/lib/postgresql /var/run/postgresql; \
    install -d -o kafka    -g kafka    -m 0750 /var/lib/kafka/data /var/lib/kafka/logs; \
    install -d -o keycloak -g 0        -m 0770 /opt/keycloak/data; \
    install -d -o app      -g app      -m 0750 /opt/app /var/lib/otel; \
    install -d -m 0755 /etc/kafka /etc/otel /etc/postgresql

# ---- Keycloak augmentation. Bakes the provider and feature set so `start --optimized` does not
#      re-augment on every boot; this host measured Quarkus' augmentation phase at ~10 minutes,
#      which is the difference between a container that boots and one that looks hung.
#
# Placed HERE, above every COPY of application code and scripts, and resolving the JVM inline
# instead of calling jvm-home.sh, for one reason: as the last layer it was invalidated by any
# edit to any script, so every one-line fix below cost ten minutes of Keycloak. Nothing in this
# step depends on the repository, so it has no business sitting downstream of it.
#
# Temurin 21, not 25: Keycloak 26 supports Java 17 and 21, and Byte Buddy rejects class file
# version 69 outright. The glob is required because Adoptium's Debian packages install to
# /usr/lib/jvm/temurin-21-jre-amd64, with the architecture suffix.
RUN set -eux; \
    for candidate in /usr/lib/jvm/temurin-21-jre* /usr/lib/jvm/temurin-21*; do \
        [ -x "$candidate/bin/java" ] && { export JAVA_HOME="$candidate"; break; }; \
    done; \
    test -n "${JAVA_HOME:-}" || { echo "FATAL: sin JRE Temurin 21" >&2; exit 1; }; \
    "$JAVA_HOME/bin/java" -version; \
    /opt/keycloak/bin/kc.sh build --db=dev-file; \
    # Group 0, not a `keycloak` group: there is none. Keycloak's primary group is root so it can
    # reach its data volume through the group bit without a chown - see the service accounts above.
    chown -R keycloak:0 /opt/keycloak

# ---- Application artefacts from the build stages.
COPY --from=backend-build  --chown=app:app /tmp/backend.jar  /opt/app/backend.jar
COPY --from=gateway-build  --chown=app:app /tmp/gateway.jar  /opt/app/gateway.jar
COPY --from=frontend-build /src/dist/frontend/browser/ /usr/share/nginx/html/

# The realm (clients, roles, test users) as data, staged OUTSIDE /opt/keycloak/data because that
# path is a volume: on a restored volume the image's copy is masked, which is correct - the
# restored realm wins - and on an empty one run-keycloak.sh stages this file so a clean start
# still yields a working identity provider instead of a Keycloak with no realm.
COPY --chown=keycloak:0 infra/keycloak/realm-export.json /opt/keycloak-import/realm-export.json

# ---- Configuration.
COPY docker/allinone/conf/postgresql.conf docker/allinone/conf/pg_hba.conf /etc/postgresql/
COPY docker/allinone/conf/kafka-server.properties /etc/kafka/server.properties
COPY docker/allinone/otel/config.yaml /etc/otel/config.yaml
COPY docker/allinone/nginx/edge.conf /etc/nginx/conf.d/default.conf
COPY docker/allinone/nginx/csp-header.conf /etc/nginx/conf.d/csp-header.conf
COPY docker/allinone/nginx/security-headers.conf /etc/nginx/includes/security-headers.conf
COPY docker/allinone/nginx/modsecurity-include.conf /etc/nginx/modsecurity-include.conf
COPY docker/allinone/bin/ /usr/local/bin/
COPY docker/allinone/install-services.sh /tmp/install-services.sh

# Steps are separate RUNs on purpose. The first attempt combined them and the failure report was
# a forty-line shell command with one line of real cause buried in it.
#
# The CR strip is not cosmetic. The build context is a Windows checkout, so every script arrived
# with CRLF and the kernel read the shebang as "/bin/bash\r", which does not exist: the launchers
# reported "not found" and `JAVA_HOME="$(jvm-home.sh 21)"` silently became empty, so Keycloak
# built against Java 25 and Byte Buddy rejected it. Stripping here rather than relying on the
# checkout keeps the image correct whatever core.autocrlf the host has configured.
RUN set -eux; \
    sed -i 's/\r$//' /usr/local/bin/*.sh /tmp/install-services.sh; \
    chmod +x /usr/local/bin/*.sh /tmp/install-services.sh; \
    for s in /usr/local/bin/*.sh /tmp/install-services.sh; do \
        head -1 "$s" | grep -qx '#!/bin/bash' \
            || { echo "FATAL: shebang ilegible en $s" >&2; exit 1; }; \
    done; \
    sed -i 's/\r$//' /etc/postgresql/*.conf /etc/kafka/server.properties /etc/otel/config.yaml; \
    chown -R postgres:postgres /etc/postgresql; \
    rm -f /etc/nginx/sites-enabled/default

# nginx: load the ModSecurity module and resolve the CRS location instead of assuming it.
# Everything here FAILS LOUDLY if a path is missing - a WAF that silently starts without rules
# is worse than one that does not start, because the suite would still pass on the paths that do
# not involve an attack.
RUN set -eux; \
    # The Debian package already registers the module in /etc/nginx/modules-enabled, so it must
    # NOT be loaded again: nginx rejects a duplicate load_module outright
    # ("module is already loaded"), which is how the previous build failed. Verified rather than
    # assumed, because a WAF whose module quietly failed to load would pass every test that is
    # not an attack.
    test -f /etc/nginx/modules-enabled/50-mod-http-modsecurity.conf \
        || { echo "FATAL: el paquete no registro el modulo ModSecurity" >&2; exit 1; }; \
    sed -i 's|include /etc/nginx/conf.d/\*.conf;|modsecurity on;\n\tmodsecurity_rules_file /etc/nginx/modsecurity-include.conf;\n\tinclude /etc/nginx/conf.d/default.conf;|' \
        /etc/nginx/nginx.conf; \
    grep -q modsecurity_rules_file /etc/nginx/nginx.conf \
        || { echo "FATAL: no se inyecto modsecurity_rules_file" >&2; exit 1; }; \
    crs_setup="$(find /usr/share /etc -name 'crs-setup.conf*' -print -quit)"; \
    rules_dir="$(dirname "$(find /usr/share /etc -path '*rules*' -name 'REQUEST-942*' -print -quit)")"; \
    test -n "$crs_setup" -a -d "$rules_dir" \
        || { echo "FATAL: OWASP CRS no encontrado (setup=$crs_setup rules=$rules_dir)" >&2; exit 1; }; \
    { echo "Include ${crs_setup}"; echo "Include ${rules_dir}/*.conf"; } \
        > /etc/nginx/modsecurity-crs-path.conf; \
    echo "CRS resuelto: setup=${crs_setup} rules=${rules_dir}"; \
    nginx -t

RUN /tmp/install-services.sh && rm /tmp/install-services.sh

# Only the public edge and the OIDC issuer. PostgreSQL, Kafka, the backend, the gateway and the
# collector listen on loopback inside the container and are NOT published - the brief forbids
# exposing the database and administrative ports, and the browser only ever needs these two.
#
# Keycloak stays on its own port rather than moving behind the edge because the issuer URL
# (http://localhost:8180/realms/insurance-ai) is baked into the realm, the Angular OIDC config,
# the CSP connect-src and `iss` validation in both Spring applications. Re-routing it is a
# separate change with real regression risk across login, PKCE and JWT validation.
EXPOSE 8000 8180

# Kafka's mount point is /var/lib/kafka/data, not /var/lib/kafka, because that is where the
# existing volume's contents live: the multi-container broker mounted kafka-data at
# /var/lib/kafka/data, so meta.properties and every partition directory sit at the volume's ROOT.
# Mounting one level up would leave log.dirs pointing at an empty directory, Kafka would format a
# fresh cluster, and the reused volume's state would be silently abandoned.
VOLUME ["/var/lib/postgresql/data", "/var/lib/kafka/data", "/opt/keycloak/data", "/var/lib/otel"]

# Asks every critical service, never the supervisor: s6 stays up precisely so it can restart a
# dead service, so "s6 is alive" would report healthy with PostgreSQL down.
#
# The start period covers the WORST legitimate start, not the typical one: after an unclean
# stop PostgreSQL fsyncs the whole data directory before redo, measured at over 190 s on this
# host, and marking the container unhealthy during a recovery that is going to succeed would
# restart it and start the recovery over.
HEALTHCHECK --interval=30s --timeout=25s --start-period=660s --retries=5 \
    CMD /usr/local/bin/healthcheck.sh

ENTRYPOINT ["/init"]
