# TASKS: Obtener y renovar el acceso técnico

**Referencias:** [SPEC](SPEC.md), [PLAN](PLAN.md).
**Estado:** Completada y verificada localmente, 2026-12-01. CI y Sonar remotos pendientes de publicación.

## Chequeo previo

Cinco RF cubiertos por cinco CA, con validación en el PLAN y tareas asociadas. Dependencias sin ciclos, sin alcance adicional ni decisiones bloqueantes.

## Tareas

- [x] **T-01 · Caso de uso y obtención desde Catálogo**
  - **Objetivo:** obtener, conservar y descartar el JWT con un único recorrido.
  - **Alcance:** puertos, caso de uso, excepción, adaptador HTTP e inicio.
  - **Dependencias:** ninguna.
  - **Referencias:** RF-01 a RF-05; CA-01 a CA-05.
  - **Validación:** `TechnicalAccessTests` con Catálogo ficticio y reloj controlado.
- [x] **T-02 · Consumidores de disponibilidad y reservas**
  - **Objetivo:** usar el nuevo puerto y descartar el JWT rechazado sin repetir la operación.
  - **Alcance:** adaptadores de ocupaciones, holds y reservas centrales.
  - **Dependencias:** T-01.
  - **Referencias:** RF-02, RF-03; CA-02, CA-03.
  - **Validación:** `AvailabilityClientTests` y `ReservationGatewayTests`.
- [x] **T-03 · Componentes y configuración HTTP**
  - **Objetivo:** dejar `@Bean` solo para lo que no se puede anotar y un único límite HTTP.
  - **Alcance:** `AppointmentConfiguration`, seguridad, `application.yaml`, `compose.yaml` y `.env.example`.
  - **Dependencias:** T-01, T-02.
  - **Referencias:** RF-01, RF-04; CA-01, CA-04.
  - **Validación:** arranque del contexto y pruebas de configuración.
- [x] **T-04 · Regresión, ensayo y cierre**
  - **Objetivo:** acreditar los criterios y mantener la documentación coherente.
  - **Alcance:** suite completa, ensayo con Catálogo y cátedra, README, ARQUITECTURA y CONTRATOS.
  - **Dependencias:** T-03.
  - **Referencias:** CA-01 a CA-05.
  - **Validación:** `./mvnw -o clean verify` y recorrido real.

## Cierre

| CA | Estado | Evidencia |
| --- | --- | --- |
| CA-01 | Verificado | `simultaneousRequestsShareOneQuery` y `asksCatalogOnceWithAServiceJwtAndKeepsTheToken`. |
| CA-02 | Verificado | `keepsWorkingWhileCatalogIsUnavailable` y ensayo real. |
| CA-03 | Verificado | `anExpiredTokenIsReplaced`, `onlyTheRejectedTokenIsDiscarded` y `a401DiscardsOnlyTheTokenThatFailed`. |
| CA-04 | Verificado | `aFailureDoesNotRequireARestart`, `anUnreadableResponseIsRejected` y ensayo real. |
| CA-05 | Verificado | Comprobación de mensajes en `TechnicalAccessTests`. |

**Ensayo real, 2026-12-01:** con Catálogo y cátedra se completó y canceló una reserva. La cancelación se hizo con Catálogo detenido, usando el JWT en memoria. Turnos reiniciado sin Catálogo respondió 200 en el historial propio y 503 en disponibilidad, y se recuperó al volver Catálogo, sin reiniciar. No se provocó un 401 de cátedra.

**Regresión:** `./mvnw -o clean verify`, 459 pruebas, cero fallos, errores y omitidas, 2026-12-01.

**Desviaciones del PLAN:** durante la verificación se agregaron pruebas de atomicidad en `ReservationIntegrationTests`, que pertenecen a [ciclo-reserva](../ciclo-reserva/TASKS.md).
