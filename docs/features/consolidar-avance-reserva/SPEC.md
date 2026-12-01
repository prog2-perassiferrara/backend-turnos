# SPEC · Avance persistido de reservas

El alcance incluye inicio de reserva, envío de teléfono, procesamiento de eventos y cancelación.

- **RF-01 / CA-01.** Conservar UUID, propiedad, registro previo al hold, exclusión y recuperación de resultados inciertos.
- **RF-02 / CA-02.** El teléfono sigue en outbox. Las escrituras del proceso, el cierre de envíos y la deduplicación conservan sus transacciones.
- **RF-03 / CA-03.** Solicitar y recuperar cancelaciones usa la misma operación de cancelación. Se conservan los contratos de usuario, los límites de reenvío y la evidencia central previa.
- **RF-04 / CA-04.** Simplificar persistencia e integración de reservas conservando el commit previo a los efectos externos, la traducción de errores y la recuperación después de interrupciones.
