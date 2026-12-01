# PLAN: Obtener y renovar el acceso técnico

**SPEC de referencia:** [SPEC.md](SPEC.md)
**Versión de la spec revisada:** 2026-12-01.
**Estado:** Aprobado

## Contexto técnico verificado

| Componente existente | Ruta bajo `com.prog2.appointment` | Responsabilidad y uso previsto |
| --- | --- | --- |
| `TechnicalAccessUseCase` | `integration/domain/ports/in` | Puerto que usan disponibilidad y reservas. Se reduce a obtener y rechazar. |
| `CatalogTechnicalTokenGateway` | `integration/domain/ports/out` | Obtención desde Catálogo. Se conserva. |
| `CentralIntegrationGateway` y su adaptador | `integration` | Consulta de configuración a cátedra. Se retira. |
| `ServiceTokenIssuer` | `infrastructure/security/jwt` | Firma del JWT de servicio. Se conserva. |
| `HttpTransport` | `infrastructure/client` | Cliente HTTP compartido. Se conserva. |

**Convenciones y patrón de referencia:** arquitectura hexagonal por slices. Dominio sin framework, casos de uso que dependen de puertos, adaptadores en infraestructura y dependencias por constructor. `TechnicalAccessUseCase` es un puerto de entrada y `WebClientCatalogTechnicalTokenAdapter` un adaptador de salida.

## Solución propuesta

```mermaid
sequenceDiagram
    participant O as Adaptador de disponibilidad o reservas
    participant U as TechnicalAccessUseCaseImpl
    participant G as CatalogTechnicalTokenGateway
    participant C as Catálogo
    participant X as Cátedra
    O->>U: getToken()
    alt sin JWT vigente
        U->>G: fetchToken()
        G->>C: GET /api/internal/catedra/token (JWT de servicio)
        C-->>G: JWT técnico
        G-->>U: TechnicalToken
    end
    U-->>O: JWT técnico
    O->>X: operación REST
    X-->>O: 401
    O->>U: reject(JWT usado)
```

El caso de uso guarda el JWT en un campo y sus dos métodos son `synchronized`. El JWT es de la instancia y se puede volver a pedir, por lo que no se persiste. La readquisición ocurre en el mismo pedido que la necesita: no hay tarea en segundo plano, estados intermedios ni fallos permanentes.

Catálogo comprueba grupo y aprovisionamiento antes de entregar el JWT, y Turnos recibe brokers, grupo y topics por entorno. Repetir esa consulta no agrega garantías.

## Módulos y componentes afectados

Un único módulo Maven. La tabla de módulos no aplica.

| Componente o ruta | Acción | Cambio y responsabilidad | Requisito relacionado |
| --- | --- | --- | --- |
| `integration/application/usecases/TechnicalAccessUseCaseImpl` | Modificar | Obtener, conservar y descartar el JWT. | RF-01 a RF-04 |
| `integration/domain/exception/TechnicalAccessUnavailableException` | Crear | Un solo error para toda falta de acceso. | RF-04, RF-05 |
| `integration/infrastructure/client/adapter/WebClientCatalogTechnicalTokenAdapter` | Modificar | Pedir el JWT y leer su vencimiento. | RF-01, RF-04, RF-05 |
| `integration/infrastructure/startup/TechnicalAccessInitializer` | Crear | Pedirlo al arrancar, sin impedir el inicio si falla. | RF-04 |
| `infrastructure/client/HttpTransport` | Modificar | Aceptar solo respuestas 2xx. | RF-04 |
| `infrastructure/config/AppointmentConfiguration` | Crear | Reloj, propiedades y un `WebClient` por servicio remoto. | RF-01 |
| Adaptadores HTTP de `availability` y `reservation` | Modificar | Usar el nuevo puerto y descartar el JWT ante un 401. | RF-03 |
| `CentralIntegrationGateway`, `IntegrationConfiguration`, `TechnicalAccess` y configuraciones de beans por slice | Retirar | Sin uso en el nuevo recorrido. | RF-01 |

## Datos y contratos

- **Modelos y contratos de entrada y salida:** `getToken()` devuelve el JWT y `reject(token)` lo descarta. El contrato HTTP con Catálogo no cambia.
- **Identificadores, relaciones y restricciones:** el descarte compara el JWT recibido con el vigente.
- **Origen de los datos consultados y transformaciones:** `GET /api/internal/catedra/token`. Del JWT se lee `exp`, sin verificar la firma.
- **Persistencia, consultas y actualizaciones:** solo memoria.
- **Convivencia entre datos locales y remotos:** si Catálogo renueva su sesión, Turnos conserva su JWT hasta que venza o cátedra lo rechace.
- **Compatibilidad y migraciones de datos existentes:** no aplica, sin cambios en la base.

## Estado, operaciones y errores

- **Estado del servicio y de las operaciones:** con o sin JWT. El health no depende de tenerlo.
- **Conservación y restauración del estado:** tras un reinicio se vuelve a pedir.
- **Ejecución, concurrencia y cancelación de operaciones:** la obtención es exclusiva. Los demás pedidos esperan como máximo el límite HTTP de cada intento.
- **Errores, reintentos y prevención de duplicados:** un intento por pedido, sin reintento interno. Un 401 no repite la operación, porque podría tener efectos.
- **Observabilidad y diagnósticos seguros:** códigos estables sin causa encadenada, ya que esta podría contener el cuerpo con el JWT.

## Dependencias y configuración

- Sin dependencias nuevas.
- `HTTP_TIMEOUT` (`5s`) reemplaza a `TECHNICAL_INTEGRATION_HTTP_TIMEOUT`, `AVAILABILITY_HTTP_TIMEOUT` y `RESERVATION_HTTP_TIMEOUT`. El total por pedido sigue en 10 s.
- La espera del ACK de Kafka, antes `RESERVATION_PHONE_PUBLISH_TIMEOUT`, queda fija en 5 s.
- Las clases propias usan `@Component`. `@Bean` queda para objetos de librerías, propiedades, OpenAPI y la validación temprana de la base.
- El `Clock` lleva la zona de atención, de modo que los casos de uso no dependen de clases de configuración.

## Estrategia de validación

| Criterio | Método y test | Entorno y datos necesarios | Evidencia prevista |
| --- | --- | --- | --- |
| CA-01 | `TechnicalAccessTests` | Obtención lenta simulada y Catálogo ficticio que valida el JWT de servicio. | Cantidad de consultas. |
| CA-02 | `TechnicalAccessTests` | Catálogo ficticio que pasa a responder 503. | JWT conservado. |
| CA-03 | `TechnicalAccessTests`, `ReservationGatewayTests`, `AvailabilityClientTests` | Reloj controlado y cátedra ficticia con 401. | Renovación y descarte selectivo. |
| CA-04 | `TechnicalAccessTests` | Estados y cuerpos inválidos. | Error y recuperación. |
| CA-05 | `TechnicalAccessTests`, `TechnicalAccessPropertiesTests` | Fallos anteriores. | Mensajes sin secretos. |

**Comprobaciones de regresión:** disponibilidad, reservas, usuarios, seguridad y OpenAPI.

**Comandos verificados para compilar y ejecutar tests:** `./mvnw -o clean verify`.

**Pruebas operativas del backend:** Compose de ambos backends contra cátedra: reserva completa, cancelación con Catálogo detenido y reinicio de Turnos sin Catálogo.

**Limitaciones del entorno:** no se puede provocar a voluntad un 401 de cátedra.

## Orden de implementación

1. Dominio, caso de uso y adaptador, con sus pruebas.
2. Consumidores de disponibilidad y reservas.
3. Componentes y configuración HTTP.
4. Suite completa, ensayo real y documentación.

## Riesgos y decisiones pendientes

- **Riesgos y medidas acordadas:** con Catálogo colgado, los pedidos sin JWT esperan en fila. Cada espera está acotada y las operaciones locales no pasan por ahí. Si cátedra rechaza el JWT y Catálogo sigue entregando el mismo, Turnos responde indisponibilidad hasta que Catálogo lo renueve: queda como limitación.
- **Decisiones pendientes:** ninguna.
