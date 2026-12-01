# TASKS · Recorte del proceso de reserva

Chequeo previo: cada RF tiene CA y validación en el PLAN, sin decisiones bloqueantes.

- [x] T1. Dominio, puertos y persistencia (CA-01, CA-04).
- [x] T2. Inicio, teléfono, cancelación y recuperación (CA-01 a CA-06).
- [x] T3. Kafka, REST y configuración (CA-02, CA-03, CA-04).
- [x] T4. Pruebas y suite completa (CA-01 a CA-06).
- [x] T5. Ensayo completo contra cátedra y con Android.

## Cierre

| CA | Estado | Evidencia |
| --- | --- | --- |
| CA-01 a CA-06 | Verificado con MySQL y Kafka reales descartables y cátedra ficticia | `ReservationIntegrationTests`, `ReservationProcessTests`, `StartReservationTests`, `ReservationUseCaseTests`, `ReservationGatewayTests` |
| Datos existentes | Verificado | `ReservationMigrationTests`, V12 a V13 |

**Ensayo real, 2026-12-01:** con cátedra y Android en emulador se verificó inicio, repetición con el mismo UUID, pedido de teléfono, confirmación, cancelación repetida y liberación del horario. Un hold sin teléfono quedó `EXPIRED` 11 s después del plazo. Turnos se interrumpió después del inicio y después de guardar el teléfono: en ambos casos retomó y la reserva se confirmó. Con Catálogo detenido, iniciar responde 503 y las reservas propias 200. V13 se aplicó sobre la base existente. No se provocaron un rechazo de teléfono ni una confirmación perdida contra cátedra.

**Regresión:** `./mvnw -o clean verify`, 497 pruebas, cero fallos y cero omitidas, 2026-12-01. CI y Sonar remotos pendientes de publicar.

**Desviaciones:** el problema de inicio ya no incluye el campo opcional `recheckAt`. `cancellation` y `warningCode` siguen en la respuesta con valor null. La cancelación responde 200 y no 202. Los códigos `OCCUPANCIES_UNAVAILABLE` (en inicio), `MESSAGING_NOT_READY`, `CANCELLATION_NOT_FOUND` y `CANCELLATION_OWNER_MISMATCH` dejan de emitirse.
