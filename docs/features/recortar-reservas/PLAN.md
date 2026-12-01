# PLAN · Recorte del proceso de reserva

- **RF-01, RF-02.** Cada escritura es una transacción corta en el adaptador JPA. Las llamadas HTTP quedan afuera. La columna única `active_owner_id` garantiza un pendiente por usuario y `@Version` detecta escrituras simultáneas. Si Kafka avanzó primero, se devuelve lo guardado.
- **RF-03.** Outbox en `reservation_phone_submission`. `SubmitReservationPhoneUseCaseImpl` guarda proceso y respuesta con `@Transactional`. Una tarea publica lo que no tiene `published_at`. El límite de intentos es `expiresAt`.
- **RF-04.** `ReceiveReservationActionUseCaseImpl` registra el `eventId` y aplica el cambio en una transacción. El offset se confirma después. Ante fallos repetidos el listener se detiene sin confirmar y la tarea de recuperación lo vuelve a iniciar.
- **RF-05.** El POST de cancelación es idempotente en cátedra (anexo §12), por lo que no se persiste una intención aparte.
- **RF-06.** Revisar pendientes sin cambios por 30 s y dar un minuto de margen después de `expiresAt` para resultados en camino.
- **Datos.** V13 no borra columnas. Traduce las fases retiradas a `HELD` y vuelve opcionales dos columnas que ya no se escriben.
- **Alternativa descartada.** Bloqueo pesimista de la fila: evita conflictos, pero suma otro mecanismo al `@Version` existente.
- **Validación.** Reglas del proceso y casos de uso con pruebas unitarias. SQL, HTTP y Kafka reales descartables para inicio, replay, aislamiento, duplicados, rechazo y corrección, vencimiento, cancelación y migración.
