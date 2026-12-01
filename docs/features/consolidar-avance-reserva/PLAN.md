# PLAN · Avance persistido de reservas

- **RF-01 y RF-02.** Las decisiones siguen en el dominio. El store aplica la transición a la entidad y cierra el envío activo cuando corresponde. Los adaptadores conservan sus límites de transacción y las llamadas REST o Kafka se realizan fuera de la escritura local.
- **RF-03.** El mismo caso de uso acepta la solicitud del propietario y retoma su intención desde el recuperador. Se mantiene el permiso persistido previo al envío y el control frente a escrituras concurrentes.
- Verificar el inicio, el replay, el envío de teléfono, los eventos tardíos, cancelaciones y la recuperación con la suite existente.
- **RF-04.** El adaptador JPA ejecuta cada operación dentro de un método compartido con `@Transactional` y traduce los fallos incluso si llegan al confirmar. Comparte el transporte HTTP e inicia el consumidor Kafka con configuración explícita. Validar commits ambiguos, reentregas, JWT técnico y contratos HTTP con las pruebas existentes.
