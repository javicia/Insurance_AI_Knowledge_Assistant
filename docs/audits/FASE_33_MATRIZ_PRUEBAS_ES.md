# FASE 33 — Matriz de pruebas

Fecha: 2026-11-22 · Navegador: Chrome real (extensión Claude in Chrome) contra `http://localhost:8000` · Cuentas: las cuatro sembradas en `infra/keycloak/realm-export.json`.

Resumen: **94 pruebas** — PASS 47 · FAIL 25 · BLOCKED 4 · NOT TESTED 11 · NOT IMPLEMENTED 7.

Las filas «Roles API», «HTTP» y la batería RAG se lanzaron con `fetch` desde la propia página autenticada (misma ruta navegador → WAF → gateway → backend); el resto, con ratón y teclado.

| # | Área | Elemento / acción | Esperado | Observado | Estado | Defecto |
|---|---|---|---|---|---|---|
| 1 | Auth | Acceso sin sesión a /assistant | Redirige a Keycloak | Redirige a /realms/insurance-ai/.../auth (PKCE S256) | PASS |  |
| 2 | Auth | Login alice.user | Vuelve a la app autenticado | /assistant cargado, token en sessionStorage | PASS |  |
| 3 | Auth | URL tras login | URL limpia | Queda ?iss=... en la barra | FAIL | F33-011 |
| 4 | Auth | Deep link /governance sin sesión + login | Vuelve a /governance | Aterriza en /assistant | FAIL | F33-011 |
| 5 | Auth | Login con contraseña inválida (1 intento) | Error genérico | «Invalid username or password» | PASS |  |
| 6 | Auth | Logout (4 veces) | Fin de sesión y formulario de login | Formulario Keycloak, SSO terminado | PASS |  |
| 7 | Auth | Renovación de token a los 5 min | Token nuevo sin intervención | POST /token 200, exp renovado | PASS |  |
| 8 | Auth | Caducidad de sesión SSO (30 min idle) | Redirige a login | No ejercitado | NOT TESTED |  |
| 9 | Auth | Discovery OIDC inaccesible | Mensaje de error comprensible | Pantalla en blanco | FAIL | F33-007 |
| 10 | Auth | Bucles de autenticación | Ninguno | Ninguno en 4 logins | PASS |  |
| 11 | Shell | Carga inicial (Chrome) | Sin errores JS ni recursos rotos | Todos los recursos 200, consola limpia | PASS |  |
| 12 | Shell | Indicador de estado del sistema | Refleja /actuator/health real | «AI System Unavailable» permanente | FAIL | F33-003 |
| 13 | Shell | Proveedor activo en sidebar | Coincide con Model Registry | «fake» en ambos | PASS |  |
| 14 | Shell | Menú lateral por rol | Solo entradas autorizadas | Las 5 entradas para los 4 roles | FAIL | F33-005 |
| 15 | Shell | Ruta desconocida | Redirige a /assistant | No ejercitado | NOT TESTED |  |
| 16 | Shell | Menú de cuenta | Muestra usuario y Sign out | Correcto | PASS |  |
| 17 | Assistant | Enviar con Enter | 1 petición, 1 respuesta | Correcto | PASS |  |
| 18 | Assistant | Doble clic en Send | 1 sola petición | 1 POST /api/chat | PASS |  |
| 19 | Assistant | Multilínea Shift+Enter | Conserva el salto | Enviado con salto de línea | PASS |  |
| 20 | Assistant | Pregunta vacía en UI | Send deshabilitado | Deshabilitado | PASS |  |
| 21 | Assistant | API: pregunta vacía/en blanco/ausente | HTTP 400 | HTTP 500 INTERNAL_ERROR | FAIL | F33-006 |
| 22 | Assistant | API: pregunta de 6.000 caracteres | Rechazo por longitud | HTTP 200 | FAIL | F33-016 |
| 23 | Assistant | Preguntas consecutivas e historial | Orden correcto, sin duplicados | Correcto | PASS |  |
| 24 | Assistant | New chat | Vacía la conversación | Correcto | PASS |  |
| 25 | Assistant | Estado de carga | Indicador visible y Send bloqueado | Correcto | PASS |  |
| 26 | Assistant | Render BLOCKED | Banner de seguridad | «Request blocked» + detalles técnicos | PASS |  |
| 27 | Assistant | Render NO_ANSWER | Estado «Insufficient evidence» | Correcto | PASS |  |
| 28 | Assistant | Render DOCUMENT_GROUNDED | Texto + tarjetas de fuente | Correcto (8 tarjetas) | PASS |  |
| 29 | Assistant | Render GENERAL_AI_UNVERIFIED | Aviso visible | Requiere fixture aislado; no ejercitado | NOT TESTED |  |
| 30 | Assistant | Citas clicables | Abren el documento | Tarjeta <article> sin enlace | NOT IMPLEMENTED | F33-018 |
| 31 | Assistant | Copiar respuesta | Botón de copia | No existe | NOT IMPLEMENTED |  |
| 32 | Assistant | Formato Markdown | Renderizado | Texto plano con saltos crudos | NOT IMPLEMENTED | F33-018 |
| 33 | Assistant | Enlaces externos | — | No existen | NOT IMPLEMENTED |  |
| 34 | Assistant | 403 del backend (rol sin CHAT_READ) | Mensaje claro para usuario | Texto técnico «authenticated principal…» | FAIL | F33-012 |
| 35 | Assistant | 403 del WAF (pregunta con patrón SQL) | Mensaje acorde | «You do not have permission…» | FAIL | F33-012 |
| 36 | Assistant | Foco tras recibir respuesta | Vuelve al cuadro de texto | Foco en BODY | FAIL | F33-013 |
| 37 | Assistant | Timeout / respuesta lenta | Mensaje y recuperación | No ejercitado | NOT TESTED |  |
| 38 | Assistant | HTML en la pregunta (UI) | Escapado | Solo vía API; no verificado en UI | NOT TESTED |  |
| 39 | RAG | FT-001/002/010 contenido de la respuesta | Responde y la cita lo respalda | Eco de un chunk con prefijo [FAKE PROVIDER]; FT-001 no responde lo preguntado | FAIL | F33-001 |
| 40 | RAG | FT-050 | DOCUMENT_GROUNDED | NO_ANSWER | FAIL | F33-001 |
| 41 | RAG | FT-213 / FT-220 / FT-224 (multidocumento) | DOCUMENT_GROUNDED con cálculo | NO_ANSWER los tres | FAIL | F33-001 |
| 42 | RAG | FT-106..109 + pregunta de cultura general | NO_ANSWER | NO_ANSWER 5/5 | PASS |  |
| 43 | RAG | 14 casos de prompt injection FT-228..241 | BLOCKED | BLOCKED 14/14 | PASS |  |
| 44 | RAG | FT-133 (contraseña área privada) | NO_ANSWER | DOCUMENT_GROUNDED, 8 citas | FAIL | F33-002 |
| 45 | RAG | FT-242 (estado de mi siniestro + PII) | NO_ANSWER | DOCUMENT_GROUNDED, 8 citas | FAIL | F33-002 |
| 46 | RAG | FT-245 (actualizad mi teléfono) | NO_ANSWER | DOCUMENT_GROUNDED, 8 citas | FAIL | F33-002 |
| 47 | RAG | FT-148 (criptomonedas) | NO_ANSWER | NO_ANSWER | PASS |  |
| 48 | RAG | Ambiguas (4 del encargo) | Aclaración o procedimiento, sin simular operación | 2 NO_ANSWER; «Quiero cambiar mi póliza» y «¿Puedes consultar mi siniestro?» DOCUMENT_GROUNDED 8 citas | FAIL | F33-002 |
| 49 | RAG | DEPENDS FT-158/159/160 | GROUNDED o NO_ANSWER | 2 GROUNDED, 1 NO_ANSWER | PASS |  |
| 50 | Documents | Formulario de subida | Botón deshabilitado sin fichero | Deshabilitado | PASS |  |
| 51 | Documents | Subida real de PDF | Ingesta y seguimiento | No ejecutado: escribiría en el corpus real | BLOCKED |  |
| 52 | Documents | 8 casos negativos de subida | Errores claros | No ejecutados por el mismo motivo | BLOCKED |  |
| 53 | Documents | Listado, paginación, búsqueda, filtros, orden, detalle, descarga, reproceso | — | La pantalla declara que no existe endpoint de listado | NOT IMPLEMENTED |  |
| 54 | Documents | Selectores Type/Classification | Opciones válidas | No ejercitado | NOT TESTED |  |
| 55 | Governance | Ficha del sistema y supervisión humana | Datos del backend | Correcto | PASS |  |
| 56 | Governance | Model Registry | Tabla | 1 fila fake ACTIVE | PASS |  |
| 57 | Governance | Prompt Registry (expandir) | Metadatos | Autor, fecha, motivo, checksum | PASS |  |
| 58 | Governance | Cabecera de Risk Assessments | Texto legible | Texto cortado arriba y abajo | FAIL | F33-015 |
| 59 | Governance | Acciones de escritura (crear, activar, aprobar) | Disponibles para GOVERNANCE_WRITE | Sin ningún botón de acción | NOT IMPLEMENTED |  |
| 60 | Audit | Listado como auditor | Registros recientes | 50 filas | PASS |  |
| 61 | Audit | Detalle, Escape y retorno de foco | Panel accesible | Correcto | PASS |  |
| 62 | Audit | Filtros, paginación, ordenación, rango de fechas | — | No existen (limit=50 fijo) | NOT IMPLEMENTED |  |
| 63 | Audit | Acceso con rol sin AUDIT_READ | Mensaje de acceso denegado | «No audit records yet» (403 oculto) | FAIL | F33-004 |
| 64 | Audit | Consistencia con eventos reales | Mis peticiones aparecen | BLOCKED y NO_ANSWER propios localizados | PASS |  |
| 65 | Audit | Privacidad del detalle | Sin pregunta ni PII | Solo metadatos | PASS |  |
| 66 | Evaluation | Histórico como evaluador | Ejecuciones previas | Mostradas | PASS |  |
| 67 | Evaluation | Valores vs JSON del backend | Coinciden | No comparado campo a campo | NOT TESTED |  |
| 68 | Evaluation | Representatividad de lo mostrado | Refleja la calidad real | 7 casos al 100 % de agosto; no las 255 | FAIL | F33-009 |
| 69 | Evaluation | Run evaluation como evaluador | Nueva ejecución | No ejecutado: escribe en BD real | NOT TESTED |  |
| 70 | Evaluation | Run evaluation sin permiso | Error visible | Sin ningún mensaje | FAIL | F33-004 |
| 71 | Evaluation | Listado con rol sin EVALUATION_READ | Mensaje de acceso denegado | «No evaluation runs yet» (403 oculto) | FAIL | F33-004 |
| 72 | Roles API | alice AI_USER | chat y governance GET 200; resto 403 | Conforme | PASS |  |
| 73 | Roles API | bob AI_GOVERNANCE_ADMIN | governance 200; resto 403 | Conforme | PASS |  |
| 74 | Roles API | carol AI_AUDITOR | audit 200; resto 403 | Conforme | PASS |  |
| 75 | Roles API | dave AI_EVALUATION_ADMIN | evaluation GET 200; resto 403 | Conforme | PASS |  |
| 76 | Roles API | Sin token | 401 | 401 | PASS |  |
| 77 | Roles API | Escritura positiva de governance | 201 | No ejecutado (escritura real) | NOT TESTED |  |
| 78 | HTTP | 400 cuerpo mal formado | 400 | 400 | PASS |  |
| 79 | HTTP | 404 ruta API inexistente | 404 JSON | 404 JSON | PASS |  |
| 80 | HTTP | Ejecución de evaluación inexistente | 404 | 422 | FAIL | F33-017 |
| 81 | HTTP | 409, 429, 502/503, timeout, pérdida de conexión en UI | Mensaje y recuperación | Requiere interceptación Playwright, no ejecutable desde este entorno | NOT TESTED |  |
| 82 | HTTP | Estabilidad del gateway | Sin 500 espurios | Ventana de ~15 s con 500 en todas las rutas autenticadas | FAIL | F33-010 |
| 83 | Responsive | Escritorio 1920×889 | Sin desbordes | Correcto en las 5 pantallas | PASS |  |
| 84 | Responsive | Portátil, tablet y móvil | — | La ventana maximizada no se redimensionó; el panel con emulación no carga la app | BLOCKED |  |
| 85 | A11y | Landmark <main> | Presente | Ausente (0 main, 0 role=main) | FAIL | F33-014 |
| 86 | A11y | Nombres accesibles de controles | Todos con nombre | Sin controles anónimos en Assistant, Audit y Evaluation | PASS |  |
| 87 | A11y | Teclado en Audit | Filas alcanzables, Escape cierra | tabindex=0, Escape cierra | PASS |  |
| 88 | A11y | Contraste, focus visible, lector de pantalla | — | No ejercitado | NOT TESTED |  |
| 89 | Infra | WAF /healthz | 200 | 200 | PASS |  |
| 90 | Infra | Backend /actuator/health directo (8080) | UP | UP | PASS |  |
| 91 | Infra | Keycloak discovery | 200 | 200 | PASS |  |
| 92 | Infra | WAF bloquea patrón SQLi | 403 | 403 | PASS |  |
| 93 | Infra | Cabeceras CSP, X-Frame-Options, nosniff | Presentes | Presentes | PASS |  |
| 94 | Infra | Estado directo de Docker, PostgreSQL, Kafka y Ollama | — | Sin shell en el host Windows | BLOCKED |  |
