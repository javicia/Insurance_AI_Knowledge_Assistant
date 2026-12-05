# FASE 34 — Handoff para Claude Code

Este documento acompaña al encargo de FASE 34 (el prompt completo lo pega el propietario). Lo escribió la sesión que hizo la auditoría de FASE 33 desde el navegador, que **no puede compilar ni desplegar**. Reparto acordado:

- **Claude Code (terminal de Windows/WSL):** implementa, compila, ejecuta tests, reconstruye y despliega, bloque a bloque.
- **Sesión de navegador:** verifica cada bloque en Chrome real contra `http://localhost:8000` y anota el resultado en el checkpoint.

## Protocolo entre las dos sesiones

1. Al terminar un bloque, Claude Code actualiza `docs/operations/FASE_34_CHECKPOINT_ES.md`: estado `LISTO PARA VERIFICAR EN NAVEGADOR`, ficheros tocados, tests ejecutados con su resultado y qué contenedores se reconstruyeron.
2. El propietario pide a la sesión de navegador «verifica el bloque X».
3. La sesión de navegador ejecuta las comprobaciones de la columna «Verificación en navegador» y escribe `VERIFICADO` o `RECHAZADO` con la evidencia.
4. Un defecto solo pasa a cerrado con las dos cosas: test automatizado en verde y verificación en navegador.

## Hechos comprobados leyendo el repositorio (22-nov, HEAD `5ef94de`)

No son suposiciones; cada uno indica el fichero.

1. **Trampa de reconstrucción.** `application.yaml` tiene ahora `embedding-provider: ${INSURANCE_AI_EMBEDDING_PROVIDER:openai}` y `spring.ai.model.embedding: ${SPRING_AI_MODEL_EMBEDDING:openai}`. El servicio `backend` de `docker-compose.yml` solo define `INSURANCE_AI_PROVIDER` (por defecto `fake`) y `OPENAI_API_KEY: not-configured`. Reconstruir la imagen con el código actual y el compose actual dejaría chat `fake` con embeddings `openai` y una clave falsa: o no arranca o falla en la primera consulta. **Hay que tocar el compose antes de reconstruir.**
2. **No hay Ollama en el compose.** Solo aparece en `scripts/run_fase31_backend.sh` como `http://localhost:11434` (proceso del host). Desde un contenedor hay que llegar con `host.docker.internal` u otra vía; comprobarlo, no asumirlo.
3. **No existe adaptador de chat local.** En `adapters/outbound/llm/` solo hay `AnthropicLlmAdapter` y `OpenAiLlmAdapter`, más el fake. El backend aislado de FASE 31/32 también usaba `--insurance-ai.ai.provider=fake`. El 96,08 % de FASE 32 mide recuperación y decisión de grounding, nunca generación.
4. **El backend aislado apunta a otra base**: `localhost:5435/fase31_eval`, tabla `vector_store_bge_m3`, 1.650 vectores. La base principal (`insurance-ai-postgres`, 5433) tiene 44 documentos y 2.037 embeddings fake. Son corpus distintos.
5. **Sin identidad de build.** `backend/pom.xml` no tiene `build-info` ni plugin de git. Actuator expone `health,info,metrics`; `SecurityConfiguration` deja públicos `/actuator/health/**` y exige `GOVERNANCE_READ` para el resto de `/actuator/**`.
6. **Ruta del WAF.** `waf/conf/default.conf.template` solo envía `/api/` al gateway. El gateway solo tiene cinco rutas (`chat`, `documents`, `governance`, `audit`, `evaluation`) con predicado de método; `/api/health` necesita ruta nueva y decidir si es pública.
7. **Dockerfile del backend** compila dentro de la imagen con `-DskipTests`; no recibe el commit como argumento.
8. **Migraciones**: V1 a V10. V10 crea la tabla paralela BGE-M3.

## Lo que hay que averiguar con Docker (Bloque A, nadie lo ha visto aún)

```bash
docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'
docker inspect insurance-ai-backend --format '{{.Image}} {{.Created}} {{.Config.Image}}'
docker image inspect $(docker inspect insurance-ai-backend --format '{{.Image}}') --format '{{.Created}} {{.RepoDigests}}'
docker inspect insurance-ai-backend --format '{{range .Config.Env}}{{println .}}{{end}}' | grep -viE 'key|password|secret'
docker logs insurance-ai-backend --since 2026-11-22T22:04:00Z --until 2026-11-22T22:06:30Z
docker logs insurance-ai-gateway --since 2026-11-22T22:04:00Z --until 2026-11-22T22:06:30Z
docker inspect insurance-ai-backend --format '{{.RestartCount}} {{.State.StartedAt}} {{.State.OOMKilled}}'
ollama list && ollama ps
```

Los dos `docker logs` son la única forma de explicar F33-010; hacedlo pronto, antes de que roten.
Base de datos, solo lectura: recuento de `document`, chunks y filas por tabla vectorial, `flyway_schema_history`, y documentos cuyo nombre empieza por «Bench » con su fecha y metadatos (F33-008).

## Punteros de causa raíz ya localizados

| Defecto | Dónde |
|---|---|
| F33-003 | `waf/conf/default.conf.template`; `frontend/src/app/core/services/health.service.ts` (cualquier error → `DOWN`) |
| F33-004 | `features/audit/pages/audit-page/audit-page.ts:33`, `features/evaluation/pages/evaluation-page/evaluation-page.ts:40` y `:51` |
| F33-005 | `layout/sidebar/sidebar.html` (sin condición por rol), `core/auth/auth.guard.ts` (solo autenticación), `AuthService.hasAnyRole` sin usar |
| F33-006/016 | `adapters/inbound/rest/ChatRequest.java` (record sin validación), `ChatController` sin `@Valid` |
| F33-007 | `core/auth/auth.service.ts` `initialize()` sin `try/catch`, llamado desde `provideAppInitializer` |
| F33-008 | `benchmarks/run_benchmark.py:360` (`name = f"Bench {pdf.stem}"`) |
| F33-011 | `redirect_uri` raíz; no se guarda la ruta pedida |
| F33-012 | `core/interceptors/error.interceptor.ts` |
| F33-013 | `features/assistant/components/chat-composer/` (el textarea se deshabilita al enviar) |
| F33-017 | `adapters/inbound/rest/evaluation/EvaluationController.java` `getRun` |
| F33-018 | `message-bubble.html` (sin detalles técnicos en `grounded`), `citation-card.html` (sin enlace) |

## Avisos

- La suite `e2e/audit/fase33-audit.spec.ts` (16 tests) **nunca se ha ejecutado**; esperad errores de selector. En particular, el test de F33-003 usa `getByRole('status')`, que puede resolver más de un elemento.
- Durante la auditoría hubo tráfico ajeno contra el backend principal (se ve en Audit). Si hay otra sesión o un benchmark lanzado, coordinad antes de reconstruir contenedores.
- El panel de navegador integrado de la app de Claude no carga esta aplicación (bloquea la petición a `:8180`); la verificación se hace con Chrome.
- Cuentas de prueba: `e2e/support/users.ts`.
