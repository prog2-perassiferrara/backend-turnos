# PLAN: Ciclo del proceso de reserva

**SPEC de referencia:** [SPEC.md](SPEC.md)
**Versión de la spec revisada:** 2026-12-01.
**Estado:** Aprobado

## Contexto técnico verificado

| Componente existente | Ruta bajo `com.prog2.appointment.reservation` | Responsabilidad y uso previsto |
| --- | --- | --- |
| `ReservationProcess` | `domain/model` | Estado y transiciones. Se conserva y se simplifica. |
| Puertos de entrada | `domain/ports/in` | Inicio, teléfono, consulta, cancelación, eventos y recuperación. |
| Persistencia JPA | `infrastructure/persistence` | Tabla de procesos, outbox de teléfonos y eventos procesados. |
| Clientes REST | `infrastructure/client` | Holds, confirmación, consulta y cancelación en cátedra. |
| Listener y publicador Kafka | `infrastructure/messaging` | Eventos de cátedra y envío de teléfonos. |

**Convenciones y patrón de referencia:** arquitectura hexagonal por slices, con dominio sin framework y dependencias por constructor. Patrones usados: Repository para la persistencia, Adapter para REST y Kafka, Builder para las copias inmutables del proceso y Outbox para publicar teléfonos.

## Solución propuesta

```mermaid
stateDiagram-v2
    [*] --> HOLD_PENDING
    HOLD_PENDING --> HELD: hold creado
    HOLD_PENDING --> FAILED: rechazo o respuesta perdida
    HELD --> WAITING_FOR_REQUEST: confirmación aceptada
    HELD --> FAILED: confirmación rechazada
    HELD --> WAITING_FOR_PHONE: pedido de teléfono
    WAITING_FOR_REQUEST --> WAITING_FOR_PHONE: pedido de teléfono
    WAITING_FOR_PHONE --> PHONE_QUEUED: teléfono guardado
    PHONE_QUEUED --> WAITING_FOR_RESULT: ACK de Kafka
    WAITING_FOR_RESULT --> WAITING_FOR_PHONE: teléfono rechazado
    WAITING_FOR_RESULT --> CONFIRMED: resultado
    CONFIRMED --> CANCELLED: cancelación
```

El diagrama muestra el recorrido principal. Desde cualquier fase con hold y sin cierre también se puede pasar a `EXPIRED`, `FAILED`, `CONFIRMED` o `CANCELLED` si lo informa cátedra, y a `EXPIRED` al vencer el plazo.

Cada escritura es una transacción corta y ninguna queda abierta durante una llamada HTTP. La columna única `active_owner_id` garantiza un pendiente por usuario y `@Version` detecta escrituras simultáneas. Si Kafka avanzó primero, se devuelve lo guardado.

Se descartó el bloqueo pesimista de la fila: evita conflictos, pero suma otro mecanismo al `@Version` existente.

## Módulos y componentes afectados

Un único módulo Maven. La tabla de módulos no aplica.

| Componente o ruta | Acción | Cambio y responsabilidad | Requisito relacionado |
| --- | --- | --- | --- |
| `domain/model/ReservationProcess` | Modificar | Transiciones, correlación de eventos y vencimiento. | RF-01 a RF-06 |
| `application/usecases/StartReservationUseCaseImpl` | Modificar | Intención, hold y confirmación sin repetir POST. | RF-01, RF-02 |
| `application/usecases/SubmitReservationPhoneUseCaseImpl` | Modificar | Teléfono y proceso en una transacción. | RF-03 |
| `application/usecases/PublishPendingPhonesUseCaseImpl` | Modificar | Publicar lo que no tiene ACK. | RF-03 |
| `application/usecases/ReceiveReservationActionUseCaseImpl` | Modificar | `eventId` y efecto en una transacción. | RF-04 |
| `application/usecases/CancelReservationUseCaseImpl` | Modificar | Cancelar en cátedra y después localmente. | RF-05 |
| `application/usecases/RecoverReservationProcessesUseCaseImpl` | Modificar | Revisar pendientes quietos, solo con consultas. | RF-06 |
| `infrastructure/persistence` | Modificar | Escrituras con `@Transactional` y `@Version`. | RF-01, RF-03, RF-04 |
| `V13__simplify_reservation_recovery.sql` | Crear | Adaptar datos existentes. | RF-02 |
| Permisos de escritura, ciclos e intentos persistidos | Retirar | Reemplazados por lo anterior. | RF-01 a RF-06 |

## Datos y contratos

- **Modelos y contratos de entrada y salida:** sin cambios de rutas ni de nombres de campos.
- **Identificadores, relaciones y restricciones:** UUID propio como clave, `active_owner_id` único mientras está pendiente y `event_id` como clave de eventos procesados.
- **Origen de los datos consultados y transformaciones:** la disponibilidad se consulta por el puerto público de `availability` y el paciente por el de `user`.
- **Persistencia, consultas y actualizaciones:** `reservation_process`, `reservation_phone_submission` como outbox y `reservation_processed_event`.
- **Convivencia entre datos locales y remotos:** cátedra decide el resultado. El estado local converge por Kafka o por `GET /api/appointments`.
- **Compatibilidad y migraciones de datos existentes:** V13 no borra columnas. Vuelve opcionales dos que ya no se escriben y traduce las fases retiradas a `HELD`.

## Estado, operaciones y errores

- **Estado del servicio y de las operaciones:** las fases del diagrama, con `EXPIRED`, `FAILED`, `CONFIRMED` y `CANCELLED` como finales.
- **Conservación y restauración del estado:** cada paso se guarda antes de seguir. Tras un reinicio continúan el outbox, el listener y la recuperación.
- **Ejecución, concurrencia y cancelación de operaciones:** la recuperación toma hasta 50 pendientes sin cambios durante 30 s, para no intervenir en un inicio en curso.
- **Errores, reintentos y prevención de duplicados:** el límite de la publicación es `expiresAt`. Ante un evento que no se puede guardar, el listener reintenta tres veces y se detiene sin confirmar el offset; la tarea de recuperación lo inicia otra vez. Cancelar es idempotente en cátedra (anexo, sección 12), por lo que no se persiste una intención aparte.
- **Observabilidad y diagnósticos seguros:** logs con identificadores propios, sin teléfono, paciente ni JWT.

## Dependencias y configuración

- Sin dependencias nuevas.
- `RESERVATION_OUTBOX_INTERVAL` (`5s`) y `RESERVATION_RECOVERY_INTERVAL` (`30s`).
- Se retiran las variables de intentos, ciclos y pausas de los mecanismos anteriores.

## Estrategia de validación

| Criterio | Método y test | Entorno y datos necesarios | Evidencia prevista |
| --- | --- | --- | --- |
| CA-01 | `StartReservationTests`, `ReservationIntegrationTests` | MySQL descartable e inicios simultáneos. | Un proceso y un hold. |
| CA-02 | `StartReservationTests`, `ReservationGatewayTests`, `ReservationIntegrationTests` | Cátedra ficticia con respuestas cortadas. | Fase final y cantidad de POST. |
| CA-03 | `ReservationUseCaseTests`, `ReservationIntegrationTests` | MySQL y Kafka descartables. | Filas guardadas y mensajes publicados. |
| CA-04 | `ReservationProcessTests`, `ReservationActionParserTests`, `ReservationIntegrationTests` | Eventos repetidos, tardíos y no guardables. | Estado y eventos registrados. |
| CA-05 | `ReservationUseCaseTests`, `ReservationIntegrationTests` | Dos usuarios. | Códigos y estado. |
| CA-06 | `ReservationProcessTests`, `ReservationUseCaseTests`, `ReservationIntegrationTests` | Reloj controlado y cátedra ficticia. | Fase resultante. |

**Comprobaciones de regresión:** migración V12 a V13, contrato HTTP, disponibilidad, usuarios y seguridad.

**Comandos verificados para compilar y ejecutar tests:** `./mvnw -o clean verify`.

**Pruebas operativas del backend:** recorrido real con cátedra, Catálogo y Android, con interrupciones del servicio.

**Limitaciones del entorno:** no se puede provocar a voluntad un rechazo de teléfono ni una confirmación perdida en cátedra.

## Orden de implementación

1. Dominio, puertos y persistencia.
2. Inicio, teléfono, cancelación y recuperación.
3. Kafka, REST y configuración.
4. Pruebas, ensayo real y documentación.

## Riesgos y decisiones pendientes

- **Riesgos y medidas acordadas:** un hold sin IDs conocidos queda ocupado en cátedra hasta vencer; el usuario lo ve como horario ocupado. Un `HELD` sin confirmar ocupa el pendiente del usuario hasta vencer. Volver al código anterior con la base migrada requiere restaurar un respaldo, porque `write_id` puede quedar nulo.
- **Decisiones pendientes:** ninguna.
