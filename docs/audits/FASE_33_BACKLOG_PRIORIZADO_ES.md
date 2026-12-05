# FASE 33 — Backlog priorizado

| Orden | Defecto | Trabajo | Depende de | Aceptación |
|---|---|---|---|---|
| 1 | F33-001 | Definir la pila real: llevar Ollama/BGE-M3 y un proveedor de chat local al `docker-compose.yml` principal, reconstruir imágenes, exponer commit y proveedores en `/actuator/info` | Decisión tuya sobre el proveedor de chat | Ninguna respuesta con «FAKE PROVIDER»; FT-050/213/220/224 grounded desde `:8000` |
| 2 | F33-002 | Desplegar `QueryScopeClassifier`; cubrir también «¿Puedes consultar mi siniestro?» y «Quiero cambiar mi póliza» | 1 | FT-133/242/245 y las dos ambiguas → NO_ANSWER o aclaración, en la UI |
| 3 | F33-010 | Recuperar logs de gateway y backend de 22:05:11–22:05:25 UTC; devolver 502/503 cuando el backend no responde | — | Causa identificada; sin 500 genéricos del gateway |
| 4 | F33-003 | Ruta de salud a través del WAF y validación de content-type en `HealthService` | — | Insignia «Operational» con el backend UP |
| 5 | F33-005 + F33-004 | Menú y guards por rol, pantalla «sin acceso», errores visibles en Audit/Evaluation | — | Cada rol ve solo lo suyo; un 403 nunca se muestra como vacío |
| 6 | F33-006 + F33-016 | Validación de `ChatRequest` (`@NotBlank`, `@Size`) y `maxlength` | — | 400 para vacío y para exceso de longitud |
| 7 | F33-007 | Pantalla de error con reintento si falla el discovery | — | Test con discovery abortado muestra mensaje |
| 8 | F33-008 | Confirmar con consulta de solo lectura si los «Bench …» están en la base principal; aislar el benchmark | Tu autorización para cualquier limpieza | Ninguna cita «Bench …» |
| 9 | F33-009 | Evaluation: dataset y tamaño visibles; integrar las 255 preguntas | 1 | La pantalla refleja la última evaluación real |
| 10 | F33-011, 012, 013, 014, 015, 017, 018 | Pulido de UX y accesibilidad | — | Tests de la suite de auditoría en verde |

## Antes de empezar a corregir

Completar lo que esta auditoría no pudo cubrir: estado de Docker/PostgreSQL/Kafka/Ollama, subida de documentos y «Run evaluation» en un entorno aislado conectado a una UI, responsive, errores HTTP simulados y GENERAL_AI_UNVERIFIED. Y ejecutar la suite `e2e/audit/`.
