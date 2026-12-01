# SPEC · Recorte del proceso de reserva

**Estado:** Aprobada

Reducir mecanismos superpuestos de concurrencia, reintento y recuperación en `reservation`, sin cambiar rutas, cuerpos ni campos HTTP.

- **RF-01 / CA-01. Inicio.** Se guarda la intención antes del hold. El mismo UUID y selección devuelve lo guardado sin otro POST. Hay un solo proceso pendiente por usuario.
- **RF-02 / CA-02. Resultado incierto.** Si se pierde la respuesta del hold, el intento se cierra y el usuario vuelve a consultar disponibilidad. Si se pierde la de la confirmación, queda en `HELD` y lo resuelven Kafka o REST. Ninguno de los dos POST se repite.
- **RF-03 / CA-03. Teléfono.** La respuesta y el avance del proceso se guardan juntos. Se publica con el mismo `eventId` hasta recibir el ACK o vencer el plazo. Un rechazo permite otra respuesta.
- **RF-04 / CA-04. Eventos.** Evento y cambio se confirman juntos, los repetidos no tienen efecto y un evento tardío no reabre un cierre.
- **RF-05 / CA-05. Cancelación.** Solo del dueño y sobre una reserva confirmada. Repetirla es seguro porque cátedra responde el mismo resultado.
- **RF-06 / CA-06. Recuperación.** Una revisión periódica consulta cátedra por los pendientes sin avance. Vencido el plazo sin otro resultado, el proceso queda `EXPIRED`. Si cátedra no responde, no se cierra.

**Fuera de alcance:** disponibilidad, usuarios, seguridad, acceso técnico, Catálogo y Android.
