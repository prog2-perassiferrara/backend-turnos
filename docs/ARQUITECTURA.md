# Arquitectura y modelo vigentes

Turnos administra usuarios, disponibilidad y procesos de reserva propios. Catálogo
es dueño de la única copia local vigente de profesionales y agendas. Cátedra es
la autoridad de holds y reservas centrales. No se comparten tablas ni credenciales
de bases entre servicios. Android se representa como consumidor externo; este
repositorio no lo despliega y no forma parte de la entrega intermedia de backends.

## Contexto y límites de datos

```mermaid
flowchart LR
    A[Cliente Android] -->|JWT de usuario| T[Backend Turnos]
    A -->|JWT de usuario| C[Backend Catálogo]
    T -->|SQL exclusivo| DT[(MySQL Turnos)]
    C -->|SQL exclusivo| DC[(MySQL Catálogo)]
    T -->|JWT de servicio: acceso técnico y agenda vigente| C
    C -->|Login técnico, integración y snapshot REST| R[REST cátedra]
    C -->|Metadata e incrementos| RD[(Redis cátedra)]
    K[Kafka cátedra] -->|CatalogUpdated| C
    T -->|Ocupaciones, holds, confirmación, consulta y cancelación| R
    K -->|Solicitud y resultados de reserva| T
    T -->|AdditionalInformationSubmitted| K
```

Docker Compose despliega Turnos y su MySQL. La red externa `prog2-services` une
los backends; cada base queda en su red privada y volumen propio. Cátedra no se
despliega localmente. La sincronización completa/incremental pertenece a Catálogo:
snapshot REST, incrementos por Redis y notificaciones Kafka. Turnos consume su
lectura protegida vigente, sin otra réplica ni acceso a Redis.

## Puertos y adaptadores

```mermaid
flowchart TD
    IN[Controller REST o listener Kafka] --> UC[application: UseCaseImpl]
    UC --> PORT[domain: puerto de salida]
    AD[infrastructure: adapter] -. implementa .-> PORT
    AD --> EXT[JPA / HTTP / Kafka]
    UC --> MODEL[domain: modelos y transiciones]
```

| Paquete bajo `com.prog2.appointment` | Responsabilidad |
| --- | --- |
| `user` | Registro, contraseña, emisión de JWT y perfil mínimo para reservas. |
| `integration` | Adquisición inicial y readquisición bajo demanda del acceso técnico mediante Catálogo y cátedra. |
| `availability` | Combinar agenda vigente con ocupaciones centrales y reloj de atención. |
| `reservation` | Inicio, teléfono, lectura propia, cancelación y recuperación. |
| `infrastructure/config` y `infrastructure/security` raíz | Configuración compartida, claves, filtros y credencial de servicio. |

Dominio no depende de Spring, JPA, HTTP ni Kafka. Aplicación coordina por puertos;
los adaptadores componen las lecturas públicas entre slices. DTO REST, Entity JPA
y dominio están separados por mappers. `@Component` e inyección por constructor
resuelven colaboradores triviales. `@Configuration` conserva clientes, relojes y
objetos que necesitan parámetros. Las escrituras usan `@Transactional` y las llamadas
HTTP o Kafka ocurren fuera de la transacción.

## Modelo de datos de Turnos

```mermaid
erDiagram
    app_user ||--|{ user_identifier : identifica
    app_user ||--|{ user_authority : autoriza
    app_user ||--o{ reservation_process : posee
    reservation_process ||--o{ reservation_phone_submission : responde
    app_user {
        bigint id PK
        varchar login UK
        varchar email UK
        varchar password_hash
        boolean activated
    }
    user_identifier {
        varchar identifier_value PK
        bigint user_id FK
    }
    user_authority {
        bigint user_id PK, FK
        varchar authority PK
    }
    reservation_process {
        varchar id PK
        bigint owner_id FK
        bigint professional_id
        varchar phase
        varchar hold_id UK
        varchar central_process_id UK
        timestamp expires_at
        varchar request_event_id
        bigint reservation_id
        bigint version
        timestamp closed_at
        bigint active_owner_id UK
    }
    reservation_phone_submission {
        varchar id PK
        varchar process_id FK
        varchar phone_number
        varchar request_event_id
        timestamp occurred_at
        timestamp expires_at
        timestamp published_at
        timestamp closed_at
    }
    reservation_processed_event {
        varchar event_id PK
    }
```

El diagrama resume claves y progreso, no todas las columnas. `reservation_process`
conserva selección, nombres del paciente e históricos opcionales del profesional.
Su `professional_id` es una referencia externa, sin FK a Catálogo. El paciente
central se deriva como `user-<ownerId>`. `active_owner_id`, generado a partir de
`closed_at`, impone un único proceso pendiente por usuario. Otra restricción generada
permite solo un envío telefónico activo por proceso. `reservation_processed_event`
contiene únicamente `event_id`, sin payload ni FK a un proceso.

Flyway es el único autor del esquema; Hibernate valida. Se conservan V2 a V13:
usuarios, procesos, outbox, nombres históricos, cancelación y recuperación, seguidos
de las simplificaciones. V1 es una sonda **solo de tests**, no una migración productiva.
V11 conserva todos los IDs históricos antes de retirar el inbox anterior. No editar
migraciones aplicadas. V13 no borra columnas: las que dejaron de usarse quedan opcionales.

## Flujo y fases

```mermaid
stateDiagram-v2
    [*] --> HOLD_PENDING: guardar intención
    HOLD_PENDING --> HELD: hold creado
    HOLD_PENDING --> FAILED: rechazo o respuesta perdida
    HELD --> WAITING_FOR_REQUEST: confirmación aceptada
    HELD --> WAITING_FOR_PHONE: Kafka llegó antes que REST
    WAITING_FOR_REQUEST --> WAITING_FOR_PHONE: AdditionalInformationRequested
    WAITING_FOR_PHONE --> PHONE_QUEUED: teléfono guardado
    PHONE_QUEUED --> WAITING_FOR_RESULT: ACK de Kafka
    WAITING_FOR_RESULT --> WAITING_FOR_PHONE: AdditionalInformationRejected
    WAITING_FOR_RESULT --> CONFIRMED: AppointmentConfirmed
    WAITING_FOR_RESULT --> EXPIRED: AppointmentProcessExpired
    WAITING_FOR_RESULT --> FAILED: AppointmentProcessInvalid
    CONFIRMED --> CANCELLED: cancelación
```

El diagrama muestra el recorrido principal. Un resultado o un vencimiento puede llegar
en cualquier fase pendiente con hold. Un estado final no se reabre. Solo una reserva
`CONFIRMED` puede pasar a `CANCELLED`.

## Atomicidad, concurrencia e idempotencia

- **Un pendiente por usuario.** Lo garantiza el índice único de `active_owner_id`. El
  `requestId` es la clave primaria: repetir el pedido devuelve lo guardado sin otro POST.
- **Escrituras simultáneas.** Cada cambio lee la fila, aplica la transición y la guarda en
  una transacción corta. `@Version` rechaza la escritura si otra modificó la fila. Durante
  el inicio se devuelve el estado que guardó el evento de Kafka, que es más nuevo.
- **Eventos repetidos.** El `eventId` y el cambio se guardan juntos. El offset se confirma
  después. Si Turnos cae antes de confirmarlo, Kafka entrega otra vez y el `eventId` evita
  repetir el efecto. Un evento de un proceso desconocido se registra y se ignora.
- **Evento que no se pudo guardar.** Se reintenta tres veces y después se detiene el listener
  sin confirmar el offset. La tarea de recuperación lo inicia otra vez.
- **Teléfono (outbox).** La respuesta y el paso a `PHONE_QUEUED` se guardan juntos. Una tarea
  publica lo que no tiene `published_at`. El `requestId` del envío es el `eventId`, por lo que
  publicarlo dos veces no tiene efecto en cátedra. El límite de los intentos es `expiresAt`.

## Recuperación, cancelación y límites operativos

| Situación | Resultado |
| --- | --- |
| Se pierde la respuesta del hold | `FAILED`. No hay IDs para consultarlo. El usuario vuelve a ver la disponibilidad, que muestra la hora ocupada hasta que cátedra la libere. |
| Se pierde la respuesta de la confirmación | Sigue en `HELD`. Lo resuelven el pedido de teléfono o la consulta REST. |
| Turnos cae antes de guardar los IDs del hold | La recuperación cierra la intención a los 30 s. |
| Turnos cae después de guardar el hold | La recuperación consulta cátedra. Si no hubo confirmación, vence. |
| Se pierde un evento de resultado | La recuperación consulta `GET /api/appointments`. |
| Pasa `expiresAt` sin resultado | Un minuto después, si cátedra responde y no informa un cierre, queda `EXPIRED`. |
| Cátedra no responde | El proceso no cambia y se revisa en la próxima vuelta. |
| Se pierde la respuesta de la cancelación | Sigue `CONFIRMED`. Puede repetirse, o llegar `AppointmentCancelled`. |

La recuperación revisa hasta 50 pendientes sin cambios durante 30 s. Solo consulta: nunca
repite un POST. La consulta filtra por paciente, sin fechas, y recorre hasta cinco páginas
de 100. Si quedan páginas sin leer, no se afirma que la reserva no exista.

La cancelación comprueba dueño y estado, la realiza en cátedra y después la guarda. No se
conserva una intención aparte porque cancelar una reserva ya cancelada devuelve el mismo
resultado (anexo §12). Un `HELD` sin confirmar ocupa el pendiente del usuario hasta vencer.

Registro/login y GET/List propios funcionan sin proveedores remotos, con MySQL y
configuración local válidos. Nuevas reservas exigen Catálogo vigente. Kafka puede estar
caído al iniciar: el pedido de teléfono queda en el topic hasta que Turnos lo lea.
Un acceso técnico ya adquirido puede usarse durante una caída de Catálogo.
Health `UP` indica salud técnica. La adquisición inicial obtiene el JWT desde Catálogo
y valida la configuración de cátedra, con hasta tres intentos ante fallos recuperables.
Cada GET conserva sus límites de conexión, lectura y duración total (5 s, 5 s y 10 s por defecto).

Spring Boot toma brokers, grupo y topics asignados del entorno. Turnos activa el
`@KafkaListener` al arrancar y lo reinicia desde la tarea de recuperación si se detuvo. `KafkaTemplate` publica los teléfonos del outbox.

Si falta acceso por un fallo transitorio, vencimiento o 401 central, `getAccess` puede
disparar un único intento en segundo plano, con al menos 5 s entre ciclos. El solicitante recibe
indisponibilidad mientras se adquiere el acceso, sin repetir su operación. Un 401 central
invalida solo el JWT usado y se descarta ese mismo token si Catálogo vuelve a ofrecerlo.
Los fallos permanentes de identidad, permisos o configuración detienen los intentos hasta
reiniciar Turnos. Catálogo conserva su propia política de adquisición.

Los [contratos](CONTRATOS.md) detallan credenciales y mensajes. Las pruebas con
proveedores ficticios verifican comportamiento controlado; no sustituyen un ensayo
real REST + Kafka contra cátedra ni acreditan por sí solas su disponibilidad.
