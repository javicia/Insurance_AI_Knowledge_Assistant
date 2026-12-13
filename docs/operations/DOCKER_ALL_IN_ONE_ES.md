# Despliegue All-in-One: un unico contenedor

Este documento describe el despliegue actual de la aplicacion: **una sola imagen, un solo
contenedor permanente, un solo punto de entrada publico**. Sustituye al despliegue de diez
contenedores, que queda archivado y operativo como via de vuelta.

No se ha eliminado ningun volumen, ningun documento y ningun embedding. Los datos no se han
movido: el contenedor monta los mismos volumenes que ya existian.

---

## 1. Comandos definitivos

```bash
# Arrancar (exactamente UN contenedor)
docker compose up -d

# Estado, con el veredicto de salud
docker compose ps

# Logs de todos los servicios, prefijados por servicio
docker compose logs -f

# Parar, dejando que cada servicio vacie sus buffers (ver stop_grace_period)
docker compose stop

# Reconstruir la imagen
docker compose build

# Salud detallada, servicio por servicio
docker exec insurance-knowledge-assistant /usr/local/bin/healthcheck.sh
```

La aplicacion queda en **http://localhost:8000/assistant**. El emisor OIDC sigue en
**http://localhost:8180**.

### Herramientas opcionales (perfiles: no arrancan con `up -d`)

```bash
docker compose --profile quality up -d sonarqube   # SonarQube en 127.0.0.1:9000
```

### Rollback

El despliegue anterior **no se ha borrado**: sus contenedores estan parados, no eliminados, y su
definicion esta archivada.

```bash
docker compose stop
docker compose -f docker/legacy/docker-compose.multicontainer.yml start
```

Probado de verdad, en los dos sentidos: ver seccion 5.

---

## 2. Antes y despues

| | Antes | Despues |
|---|---|---|
| Contenedores en ejecucion | 10 | **1** |
| Ficheros Compose en la raiz | 4 | **1** |
| Puertos publicados | 8000, 8180, 8080, 8082, 8083, 9000, 16686, 5433, 9094 | **8000, 8180** |
| Base de datos alcanzable desde el host | si (5433) | **no** |
| Backend / gateway alcanzables directamente | si (8080 / 8082) | **no** |
| Volumenes de datos | 4 | 4 (los mismos, reutilizados en sitio) |
| Imagen | 5 imagenes distintas + 5 descargadas | **1 imagen, 1,86 GB** |
| Memoria en reposo | ~3,0 GB entre 10 contenedores | **1,65 GB** (limite 4,5 GB) |
| Jaeger UI | si | no (visor de desarrollo; el collector si esta) |
| Kafka UI | si | no (herramienta de desarrollo) |

Lo que **no** ha cambiado: Angular, Spring Boot, Spring AI, el Gateway, nginx con
ModSecurity/OWASP CRS, PostgreSQL con pgvector, Kafka, Keycloak y el collector de OpenTelemetry.
No se ha sustituido nada por mocks, ni Kafka por una cola en memoria, ni PostgreSQL por una base
embebida.

### Segmentacion: es mejor que antes, no peor

El despliegue anterior publicaba el backend (8080) y el gateway (8082) "para comodidad del
desarrollador". Dentro de un contenedor esos puertos son loopback y no se publican, que es la
segmentacion que la arquitectura describia desde el principio:

```
5432 cerrado   9092 cerrado   8080 cerrado   8082 cerrado   4318 cerrado
```

---

## 3. Que hay dentro, y quien lo supervisa

PID 1 es **s6-overlay**, no un script. La diferencia importa por tres razones concretas: recoge
los procesos huerfanos (un `tail -f /dev/null` los acumula como zombies), propaga SIGTERM a cada
servicio (sin eso `docker stop` acaba siendo `docker kill`), y entiende la diferencia entre
"arrancado" y "listo".

El grafo de arranque no usa esperas fijas. Cada servicio pregunta al siguiente por su propia
interfaz de disponibilidad:

```
init-dirs ─┬─ postgres ─ postgres-ready ─┬─ keycloak ─ keycloak-ready ─┐
           ├─ kafka ──── kafka-ready ────┤                             ├─ backend ─ backend-ready
           └─ otel                       └─────────────────────────────┘        │
init-frontend ───────────────────────────────────────────── nginx ─ gateway-ready ─ gateway
```

Tiempos medidos en el arranque sobre los volumenes reales:

| servicio | listo en |
|---|---|
| postgres | 8 s |
| keycloak | 10 s |
| kafka | 27 s |
| backend | 18 s |
| gateway | 7 s |
| nginx | 2 s |

La salud **no** pregunta al supervisor. s6 sigue vivo precisamente para reiniciar lo que se haya
muerto, asi que "s6 esta arriba" habria informado de un contenedor sano con PostgreSQL caido. El
`healthcheck.sh` interroga a los siete servicios; Ollama se comprueba pero **no es critico**,
porque corre en el host y reiniciar PostgreSQL, Kafka y Keycloak no lo levanta.

---

## 4. Validacion: que se ha medido

### Datos (sobre los volumenes reales, contra la base capturada antes del cutover)

14 de 14 metricas identicas: 37 documentos, 37 versiones, 1.661 chunks, 1.661 vectores
`vector_store_bge_m3`, 1.661 en `vector_store`, 4.470 registros de auditoria, 11 ambitos de
corpus, 13 migraciones Flyway aplicadas, 1024 dimensiones, pgvector 0.8.6.

El planificador usa el indice HNSW (`Index Scan using vector_store_bge_m3_hnsw_index`), asi que
la recuperacion semantica funciona, no solo las filas.

### Comportamiento del contenedor: 16/16

```
PID 1 es el supervisor s6                            OK  (s6-svscan)
sin procesos zombie tras huerfanar un hijo           OK  (0 zombies)
healthcheck interroga a cada servicio critico        OK
healthcheck sale 0 con todo arriba                   OK
Ollama se evalua como NO critico                     OK
ningun puerto interno publicado al host              OK
el contenedor NO muere al morir un servicio          OK
s6 reinicia el gateway matado                        OK  (10 s)
el gateway vuelve a responder tras el reinicio       OK
el contenedor reinicia y vuelve a healthy            OK
document_chunks sobrevive al reinicio                OK  (1661 -> 1661)
la parada ordenada cabe en el grace declarado        OK  (95,7 s de 180 s)
PostgreSQL registra una parada ordenada              OK
vuelve a healthy tras arrancar de nuevo              OK
no hace recuperacion de WAL tras una parada limpia   OK
```

### Seguridad en el camino real

ModSecurity carga **914 reglas** del CRS dentro del contenedor. Comprobado a traves del edge:

| peticion | resultado |
|---|---|
| `GET /` (SPA) | 200 |
| `GET /api/v1/documents` sin token | **401** |
| SQLi `id=1' OR '1'='1` | **403** |
| XSS `q=<script>alert(1)</script>` | **403** |
| `GET /healthz` (sonda, ModSecurity off) | 200 |

### Navegador real

Suite de sistema completa en **Google Chrome instalado** (`channel: 'chrome'`, no Chromium):
**49/49 en 7,0 min**, incluyendo el flujo OAuth2 Authorization Code + PKCE real contra Keycloak,
la matriz de autorizacion por rol a traves de WAF + gateway, y preguntas reales al asistente
contra Ollama.

```bash
cd e2e && npx playwright test -c playwright.fase36.config.ts
```

### Lo que NO se ha podido volver a medir, y por que

La suite de backend se ejecuto y recogio los **744 tests esperados**, con este resultado:

```
Tests run: 744, Failures: 0, Errors: 127, Skipped: 0
```

**Cero fallos de asercion.** Los 127 errores no son 127 problemas: son 17 contextos de Spring que
no pudieron arrancar y que arrastran a todas las clases que los comparten. Agrupados por causa
raiz, todas son de infraestructura de test:

| causa | veces |
|---|---|
| `Timed out waiting for log output matching '.*database system is ready to accept connections.*'` (pgvector) | 15 |
| `Timed out waiting for URL to be accessible (.../health/ready)` (Keycloak) | 2 |

(`embedding provider down` y `lexical down` son excepciones que los propios tests provocan a
proposito; esos tests pasan.)

Es decir: Testcontainers no consigue que `pgvector/pgvector:pg16` este listo dentro de su plazo de
arranque por defecto (60 s). Comprobado por separado, arrancando esa imagen a mano en esta
maquina: `initdb` mas el arranque real tardan **entre 60 y 100 s**, por encima de ese plazo. Se
reintento con la maquina en reposo -el all-in-one parado- y fallo igual, asi que no es contencion
del contenedor nuevo sino velocidad de disco del host. Es el mismo modo de fallo ya documentado
en esta sesion (119 errores de Testcontainers por un daemon caido, sin regresion de codigo).

Que si consta:

- La misma suite dio **744/0/0** antes en esta sesion, sobre el mismo codigo de aplicacion.
- El bloque Docker **no ha tocado codigo de aplicacion**: solo `Dockerfile`, `.dockerignore`,
  `.gitattributes`, `docker/**`, `docker-compose.yml` y `scripts/**`.
- Los dos ficheros de `frontend/src` que aparecen modificados son de las correcciones de fugas de
  suscripcion anteriores en esta misma sesion, y estan **compilados dentro de la imagen** que
  acaba de pasar 49/49 en Chrome real.

Queda pendiente, por tanto, volver a pasar backend/gateway/frontend cuando el host este en
condiciones -o subir el `startupTimeout` de Testcontainers, que es una decision aparte y no de
este bloque-.

---

## 5. El rollback esta probado, no supuesto

Se ejecuto el ciclo completo: all-in-one -> legado -> all-in-one.

1. `docker compose stop`: parada en **86 s** con checkpoint limpio
   (`database system is shut down`).
2. `docker compose -f docker/legacy/docker-compose.multicontainer.yml start`:
   **PostgreSQL 16.15 abrio el directorio que habia escrito 16.16**, Flyway valido los 13
   scripts, `:8000` devolvio **200** y la API **401**, con 1.661 chunks y 4.470 registros de
   auditoria intactos.
3. Vuelta al all-in-one: healthy, 1.661 chunks.

La compatibilidad no es una suposicion: la **catalog version (202307071)** y el **system
identifier** son identicos en ambos sentidos, asi que la diferencia 16.15 -> 16.16 no es una
puerta de un solo sentido.

Lo que hace posible el rollback es una decision concreta de la imagen: **los UID de servicio
estan fijados a los que ya son dueños de los volumenes** (postgres 999, kafka 1000). Si no lo
estuvieran, el arranque habria hecho `chown -R` sobre los datos reales y el despliegue anterior
no habria podido volver a leerlos: PostgreSQL se niega a arrancar sobre un directorio que no le
pertenece. En el arranque se ve explicitamente:

```
[init] $PGDATA ya es de uid 999: no se toca
[init] kafka log.dirs ya es de uid 1000: no se toca
[init] /opt/keycloak/data accesible por grupo (propiedad intacta)
[init] $PGDATA ya contiene datos: NO se toca
```

Keycloak es la excepcion: uid 1000 ya es de Kafka, asi que corre como 1001 con **grupo primario
0** -el mismo con el que corre la imagen de quay- y accede por el bit de grupo. Un cambio de modo
se revierte; un `chown -R` de 155 MB, en la practica, no.

---

## 6. Defectos reales encontrados durante la migracion

Ninguno se descubrio leyendo: todos aparecieron ejecutando el contenedor contra datos reales.

| # | Defecto | Por que importaba |
|---|---|---|
| 1 | **CRLF en todos los `.sh`** | El checkout es Windows, asi que el shebang era `#!/bin/bash\r`, que el kernel no resuelve. `JAVA_HOME="$(jvm-home.sh 21)"` no fallaba: devolvia **cadena vacia**, Keycloak usaba el Java 25 del PATH y Byte Buddy lo rechazaba. El sintoma apuntaba a Java; la causa estaba en los finales de linea. Afectaba a los 8 lanzadores y al healthcheck. |
| 2 | **`env.js` y CSP grabados en la imagen** | Se perdia justo lo que esos ficheros existen para dar -reconfigurar sin reconstruir- y hacia imposible validar en otros puertos. Ahora se generan al arrancar, con `nginx -t` de comprobacion. |
| 3 | **El realm de Keycloak no se copiaba** | Con un volumen limpio habria salido un Keycloak sin realm `insurance-ai`: `keycloak-ready` agota su espera y el backend, que depende de el, no arranca nunca. |
| 4 | **Ruta del volumen de Kafka** | El broker vivo monta en `/var/lib/kafka/`**`data`**. Montar un nivel mas arriba habria dejado `log.dirs` vacio, Kafka habria formateado un cluster nuevo y el estado reutilizado se habria abandonado en silencio. |
| 5 | **UID de servicio distintos** | Medido: 999 / 1000 / 1000:0. La imagen usaba los que quedaran libres, asi que el arranque habria hecho `chown -R` de los datos **reales** y el rollback habria muerto con el cutover. |
| 6 | **Locale de PostgreSQL** | El mas grave. Las cinco bases son `en_US.utf8` y el paquete `locales` solo genera `C.UTF-8`. PostgreSQL arrancaba, recuperaba y **rechazaba todas las conexiones**: contenedor "arriba", nginx respondiendo, supervisor contento y producto muerto. Invisible en una instalacion limpia. |
| 7 | **`backend-ready` sondeaba `readiness`** | Incluye el indicador del modelo de embeddings: con Ollama parado el contenedor se habria negado a arrancar por una dependencia externa que PostgreSQL, Kafka y Keycloak no necesitan. Es el mismo error que el despliegue anterior ya cometio y corrigio. |
| 8 | **Keycloak: dos colectores de basura y una opcion de build** | `kc.sh` ya pone un colector en `JAVA_OPTS`; añadir otro impide arrancar la JVM. Y `--health-enabled` es opcion de build: `start --optimized` la rechaza. En ambos casos s6 reiniciaba Keycloak en bucle mientras el contenedor seguia en `health: starting`. |
| 9 | **Ningun servicio tenia `timeout-kill`** | Sin ese fichero, s6-supervise manda SIGTERM y espera **para siempre**. Medido: todo tardaba 57 s en parar **menos Kafka, que tardaba 280 s solo**, porque un unico broker pide un relevo de liderazgo que nunca puede ocurrir. `docker stop` se pasaba de 300 s y acababa en SIGKILL (exit 137). Corregido en la causa (`controlled.shutdown.enable=false`) y en la estructura (`timeout-kill` por servicio). |
| 10 | **`stop_grace_period` ausente** | Docker da **10 s** por defecto y luego SIGKILL. Esto venia pasando tambien en el despliegue anterior, que no lo declaraba: su postmaster se moria a golpes en cada parada, y por eso el primer arranque del all-in-one tuvo que hacer `fsync` del directorio completo (medido: >190 s) y recuperacion automatica. |

El punto 10 explica un presupuesto que de otro modo parece exagerado: la espera de disponibilidad
de PostgreSQL es de 600 s porque, tras una parada sucia, el `fsync` del directorio completo en
este sistema de ficheros supera los 190 s, y un presupuesto corto mata una recuperacion que iba a
terminar bien. Con el `stop_grace_period` declarado, esa ruta deja de ser la habitual.

---

## 7. Decisiones de diseño que conviene no deshacer

- **Base Debian 12.** No es una preferencia: el `$PGDATA` existente lo escribio
  `pgvector/pgvector:pg16`, que es Debian 12 con PostgreSQL 16. Otra base significa otro
  empaquetado y un directorio de datos que puede negarse a arrancar.
- **`vector.so` copiado de la imagen oficial, no instalado de PGDG.** PGDG ofrece hoy 1.0.0 y la
  base viva tiene la extension 0.8.6; copiarlo preserva la version exacta en vez de actualizarla
  por debajo de los vectores.
- **Dos JRE en la imagen.** Keycloak 26 soporta Java 17 y 21; las aplicaciones Spring usan 25.
- **Un solo nginx.** El despliegue anterior tenia dos: el WAF y un segundo nginx sirviendo el
  bundle. Dentro de un contenedor el segundo salto es un proxy loopback a ficheros estaticos.
  ModSecurity sigue inspeccionando todo antes que nadie; se quita un proceso, no un control.
- **Keycloak conserva su puerto 8180.** El emisor esta grabado en el realm, en la configuracion
  OIDC de Angular, en `connect-src` del CSP y en la validacion de `iss` de backend y gateway.
- **`-Xmx` explicito por proceso, no `MaxRAMPercentage`.** Dentro de un contenedor el limite del
  cgroup cubre PostgreSQL, Kafka, Keycloak y dos JVM: un porcentaje dejaria que una reclamara la
  memoria que necesitan las demas.
- **`kc.sh build` por encima de todos los `COPY` del repositorio.** La augmentacion de Quarkus
  tarda ~7 min en esta maquina y no depende del codigo; abajo, cualquier correccion de una linea
  en un script costaba esos 7 minutos.

---

## 8. Limitaciones conocidas

- **Jaeger UI y Kafka UI no estan.** Son visores de desarrollo; el collector de OpenTelemetry si
  esta y sigue exportando, asi que no se pierden datos, solo las interfaces.
- **Ollama sigue fuera del contenedor**, nativo en el host. Los pesos ya viven en
  `D:\Javier\IA\Ollama\models` y duplicar ~3 GB en la imagen seria desperdicio.
- **Un contenedor es un dominio de fallo.** El supervisor reinicia servicios individuales y eso
  esta probado, pero el aislamiento entre componentes es menor que con diez contenedores. Es el
  intercambio que pide el objetivo.
- **TLS termina fuera.** El edge sirve HTTP en local, igual que antes.
