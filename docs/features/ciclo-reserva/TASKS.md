# TASKS: Ciclo del proceso de reserva

**Referencias:** [SPEC](SPEC.md), [PLAN](PLAN.md).
**Estado:** Completada y verificada localmente, 2026-12-01. CI y Sonar remotos pendientes de publicación.

## Chequeo previo

Seis RF cubiertos por seis CA, con validación en el PLAN y tareas asociadas. Dependencias sin ciclos, sin alcance adicional ni decisiones bloqueantes.

## Tareas

- [x] **T-01 · Dominio, puertos y persistencia**
  - **Objetivo:** transiciones inmutables y escrituras cortas que detectan conflictos.
  - **Alcance:** `ReservationProcess`, puertos, adaptadores JPA y V13.
  - **Dependencias:** ninguna.
  - **Referencias:** RF-01, RF-04; CA-01, CA-04.
  - **Validación:** `ReservationProcessTests` y `ReservationMigrationTests`.
- [x] **T-02 · Inicio, teléfono, cancelación y recuperación**
  - **Objetivo:** un recorrido por operación, sin repetir POST inciertos.
  - **Alcance:** casos de uso.
  - **Dependencias:** T-01.
  - **Referencias:** RF-01 a RF-06; CA-01 a CA-06.
  - **Validación:** `StartReservationTests` y `ReservationUseCaseTests`.
- [x] **T-03 · Kafka, REST y configuración**
  - **Objetivo:** clasificar respuestas y confirmar offsets después de guardar.
  - **Alcance:** clientes, parser, listener, publicador, tareas periódicas y variables.
  - **Dependencias:** T-02.
  - **Referencias:** RF-02 a RF-04; CA-02 a CA-04.
  - **Validación:** `ReservationGatewayTests` y `ReservationActionParserTests`.
- [x] **T-04 · Pruebas de integración y regresión**
  - **Objetivo:** acreditar los criterios con infraestructura real descartable.
  - **Alcance:** MySQL y Kafka, dos usuarios, duplicados, caídas, vencimiento y atomicidad.
  - **Dependencias:** T-03.
  - **Referencias:** CA-01 a CA-06.
  - **Validación:** `ReservationIntegrationTests` y `./mvnw -o clean verify`.
- [x] **T-05 · Ensayo completo y cierre**
  - **Objetivo:** comprobar el recorrido con cátedra y Android.
  - **Alcance:** ensayo real y documentación.
  - **Dependencias:** T-04.
  - **Referencias:** CA-01 a CA-06.
  - **Validación:** recorrido manual registrado en el cierre.

## Cierre

| CA | Estado | Evidencia |
| --- | --- | --- |
| CA-01 | Verificado | `simultaneousStartsOfOneUserCreateOnlyOneHold`, `repeatingTheStartReturnsTheSameProcessWithoutAnotherPost` y ensayo real. |
| CA-02 | Verificado con cátedra ficticia | `aLostHoldResponseLetsTheUserTryAgainWhenTheSlotIsFree` y `aLostConfirmationResponseIsResolvedByThePhoneRequest`. |
| CA-03 | Verificado con cátedra ficticia | `thePhoneAndTheProcessAreSavedTogetherOrNotAtAll` y `aRejectedPhoneCanBeCorrectedWithAnotherSubmission`. El envío, también en el ensayo real. |
| CA-04 | Verificado con cátedra ficticia | `theEventAndTheProcessAreSavedTogetherOrNotAtAll`, `duplicatedEventsAreAppliedOnlyOnce` y `anEventThatCannotBeSavedIsDeliveredAgain`. |
| CA-05 | Verificado | `theOwnerCancelsAConfirmedReservation`, `anotherUserCannotSeeOrChangeTheProcess` y ensayo real. |
| CA-06 | Verificado | `recoveryRestoresAConfirmationWhoseEventWasLost`, `anOverdueProcessExpiresWithoutCompletingTheInformation` y ensayo real. |

**Datos existentes:** `ReservationMigrationTests` verifica V12 a V13.

**Ensayo real, 2026-12-01:** con cátedra y Android en emulador se verificó inicio, repetición con el mismo UUID, pedido de teléfono, confirmación, cancelación repetida y liberación del horario. Un hold sin teléfono quedó `EXPIRED` 11 s después del plazo. Turnos se interrumpió después del inicio y después de guardar el teléfono: en ambos casos retomó y la reserva se confirmó. Con Catálogo detenido, iniciar responde 503 y las reservas propias 200. V13 se aplicó sobre la base existente. No se provocaron un rechazo de teléfono ni una confirmación perdida contra cátedra.

**Regresión:** `./mvnw -o clean verify`, 497 pruebas, cero fallos y omitidas, 2026-12-01. Las dos pruebas de atomicidad se agregaron después y están incluidas en la corrida de 459 pruebas de [acceso-tecnico](../acceso-tecnico/TASKS.md).

**Desviaciones del PLAN:** el problema de inicio ya no incluye el campo opcional `recheckAt`. `cancellation` y `warningCode` siguen en la respuesta con valor null. La cancelación responde 200 y no 202. Los códigos `MESSAGING_NOT_READY`, `CANCELLATION_NOT_FOUND` y `CANCELLATION_OWNER_MISMATCH` dejan de emitirse.
