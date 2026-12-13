#!/bin/bash
# Prepares the mounted data directories. Runs at START, not at build: these paths are volumes,
# so whatever the image did to them is replaced by the volume's own contents and ownership.
set -euo pipefail

PGDATA=/var/lib/postgresql/data
# The mount point, and also Kafka's log.dirs. It is one level deeper than /var/lib/kafka because
# the multi-container broker mounted its volume at /var/lib/kafka/data: meta.properties and the
# partition directories are at the volume's ROOT, so this is the only path at which a reused
# volume is visible to Kafka.
KAFKADATA=/var/lib/kafka/data

own() { install -d -o "$2" -g "$3" -m "$4" "$1"; }

# Paths that are NOT volumes: the image owns them outright.
own /var/lib/postgresql        postgres postgres 0750
own /var/run/postgresql        postgres postgres 0755
own /var/lib/kafka             kafka    kafka    0755
own /var/lib/kafka/logs        kafka    kafka    0750
own /var/lib/otel              app      app      0750
own /var/log/nginx             root     root     0755
own /var/lib/nginx             www-data www-data 0755

# The volumes. A recursive chown here is the one thing that must NOT happen casually: these are
# the live deployment's own directories, and rewriting their ownership is what would strip the
# previous stack of the ability to read them - PostgreSQL refuses to start on a data directory it
# does not own, so the rollback would die with the cutover. The image's UIDs are pinned to the
# ones already on disk (999 postgres, 1000 kafka), so the expected case is that nothing is
# touched at all. The chown remains only for a genuinely FRESH volume, which Docker hands over
# as root-owned.
adopt() {
  local dir="$1" uid="$2" gid="$3" label="$4"
  [ -d "$dir" ] || return 0
  local current
  current="$(stat -c '%u' "$dir")"
  if [ "$current" = "$uid" ]; then
    echo "[init] $label ya es de uid $uid: no se toca"
  else
    echo "[init] $label es de uid $current, se esperaba $uid -> chown -R (volumen nuevo)"
    chown -R "$uid:$gid" "$dir"
  fi
}

adopt "$PGDATA"    999  999  "\$PGDATA"
adopt "$KAFKADATA" 1000 1000 "kafka log.dirs"

# Keycloak is the exception and gets a MODE change instead of a chown. Its files are 1000:0 and
# uid 1000 is already Kafka's, so this image runs Keycloak as 1001 with primary group 0 - the
# same group the quay image uses - and reaches its own data through the group bit. Ownership stays
# at 1000:0, so rolling back to the previous Keycloak needs nothing undone.
if [ -d /opt/keycloak/data ]; then
  if [ "$(stat -c '%u' /opt/keycloak/data)" = "0" ]; then
    echo "[init] /opt/keycloak/data es de root -> volumen nuevo, se adopta"
    chown -R keycloak:0 /opt/keycloak/data
  fi
  chmod -R g+rwX /opt/keycloak/data
  echo "[init] /opt/keycloak/data accesible por grupo (propiedad intacta)"
fi

# An empty volume means a first run: initdb has to create the cluster. A NON-empty one must be
# left strictly alone - running initdb over existing data is how a migration destroys a corpus.
#
# --locale=en_US.UTF-8, not C: it is what the existing cluster uses, and collation is not cosmetic.
# C sorts by byte value, so a clean install would order and compare Spanish text differently from
# the deployment this replaces, and text indexes built under one collation are not valid under the
# other.
if [ -d "$PGDATA" ] && [ -z "$(ls -A "$PGDATA" 2>/dev/null)" ]; then
  echo "[init] \$PGDATA vacio: creando cluster nuevo"
  su -s /bin/bash postgres -c \
    "/usr/lib/postgresql/16/bin/initdb -D $PGDATA --username=insurance_ai --auth-local=trust --auth-host=scram-sha-256 --encoding=UTF8 --locale=en_US.UTF-8"
  # The application's database and the pgvector extension. Done here rather than in a dump so a
  # clean start produces a usable system without manual steps.
  su -s /bin/bash postgres -c \
    "/usr/lib/postgresql/16/bin/pg_ctl -D $PGDATA -o '-c listen_addresses=127.0.0.1' -w start"
  su -s /bin/bash postgres -c \
    "/usr/lib/postgresql/16/bin/psql -v ON_ERROR_STOP=1 -c \"ALTER USER insurance_ai PASSWORD '${POSTGRES_PASSWORD:-insurance_ai}'\""
  su -s /bin/bash postgres -c \
    "/usr/lib/postgresql/16/bin/createdb -O insurance_ai insurance_ai" || true
  su -s /bin/bash postgres -c \
    "/usr/lib/postgresql/16/bin/psql -v ON_ERROR_STOP=1 -d insurance_ai -c 'CREATE EXTENSION IF NOT EXISTS vector'"
  su -s /bin/bash postgres -c "/usr/lib/postgresql/16/bin/pg_ctl -D $PGDATA -w stop"
  echo "[init] cluster inicializado"
else
  echo "[init] \$PGDATA ya contiene datos: NO se toca"
fi

# The realm, staged into the volume so `kc.sh start --import-realm` can find it.
# /opt/keycloak/data is a volume, so the image keeps its copy at /opt/keycloak-import and it is
# placed here on every start: without it a clean volume produced a Keycloak with no `insurance-ai`
# realm, keycloak-ready waited out its 180 s on the discovery document, and the backend - which
# depends on keycloak-ready - never started at all.
own /opt/keycloak/data/import keycloak 0 0770
install -o keycloak -g 0 -m 0660 \
  /opt/keycloak-import/realm-export.json /opt/keycloak/data/import/realm-export.json

# Kafka's KRaft storage needs formatting once, and only once. The guard reads meta.properties at
# log.dirs - where Kafka actually writes it - and not one level up, which is where it was looked
# for before and meant the guard was always true. A reused volume brings its own meta.properties
# with the cluster.id the existing topics belong to, so formatting must not be attempted: a new
# cluster.id against existing log segments is refused as an inconsistent cluster.
if [ ! -f "$KAFKADATA/meta.properties" ]; then
  echo "[init] formateando almacenamiento KRaft de Kafka (volumen vacio)"
  su -s /bin/bash kafka -c \
    "/opt/kafka/bin/kafka-storage.sh format -t ${KAFKA_CLUSTER_ID:-insurance-ai-cluster-1} -c /etc/kafka/server.properties --ignore-formatted"
else
  echo "[init] Kafka ya formateado (cluster.id=$(sed -n 's/^cluster.id=//p' "$KAFKADATA/meta.properties"))"
fi

echo "[init] directorios preparados"
