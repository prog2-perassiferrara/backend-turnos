-- Las columnas se conservan: solo dejan de ser obligatorias las que ya no se escriben.
ALTER TABLE reservation_process MODIFY write_id VARCHAR(36) NULL;
ALTER TABLE reservation_phone_submission MODIFY group_id VARCHAR(255) NULL;

-- Un hold sin resultado conocido se resuelve por Kafka, por consulta REST o al vencer.
UPDATE reservation_process SET phase = 'HELD'
WHERE phase IN ('CONFIRMATION_PENDING', 'RECONCILIATION_REQUIRED');
