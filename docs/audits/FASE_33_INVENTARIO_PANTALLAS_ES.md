# FASE 33 — Inventario de pantallas

Rutas reales según `frontend/src/app/app.routes.ts` y navegación: no existen pantallas de Administración, Perfil ni Configuración. Cualquier otra ruta redirige a `/assistant`.

| Pantalla | Ruta | Elementos | Llamadas | Autoridad backend | Estado |
|---|---|---|---|---|---|
| Login (Keycloak) | `:8180/realms/insurance-ai/...` | Usuario, contraseña, mostrar contraseña, Sign In | — | — | Probada |
| AI Assistant | `/assistant` | Cuadro de texto, Send, New chat, burbujas (grounded, no-answer, blocked, error), tarjetas de fuente, «View technical details» | `POST /api/chat` | CHAT_READ | Probada |
| Documents | `/documents` | Zona drag & drop, Browse files, nombre, Type, Classification, Product, Country, Language, Upload, «This session's uploads» | `POST /api/documents`, `GET /api/documents/{id}` | DOCUMENT_UPLOAD | Solo lectura del formulario; sin listado de documentos |
| Governance | `/governance` | Ficha del sistema, supervisión humana, Model Registry, Prompt Registry (paneles), Risk Assessments (paneles) | 4 GET de `/api/governance/...` | GOVERNANCE_READ | Probada; sin acciones de escritura |
| Audit | `/audit` | Tabla (timestamp, trace, provider, outcome, latency, security), panel de detalle | `GET /api/audit/recent?limit=50` | AUDIT_READ | Probada; sin filtros ni paginación |
| Evaluation | `/evaluation` | Run evaluation, tarjetas de ejecución con 6 métricas y tabla de casos | `GET /api/evaluation/runs/recent?limit=10`, `POST /api/evaluation/runs` | EVALUATION_READ / EXECUTE | Lectura probada; ejecución no |
| Shell | todas | Cabecera (estado, menú de cuenta con Sign out), sidebar (5 enlaces, estado, proveedor, entorno) | `GET /actuator/health` cada 30 s, governance | — | Probada |

## Roles reales

| Usuario | Rol | Autoridades | Ve en el menú | Puede usar |
|---|---|---|---|---|
| alice.user | AI_USER | CHAT_READ, DOCUMENT_UPLOAD, GOVERNANCE_READ | 5 entradas | Assistant, Documents, Governance |
| bob.governance | AI_GOVERNANCE_ADMIN | GOVERNANCE_READ, GOVERNANCE_WRITE | 5 entradas | Governance |
| carol.auditor | AI_AUDITOR | AUDIT_READ | 5 entradas | Audit |
| dave.evaluator | AI_EVALUATION_ADMIN | EVALUATION_READ, EVALUATION_EXECUTE | 5 entradas | Evaluation |
