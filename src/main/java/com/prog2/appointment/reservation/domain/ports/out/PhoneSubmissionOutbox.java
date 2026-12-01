package com.prog2.appointment.reservation.domain.ports.out;

import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Teléfonos guardados para publicar en Kafka (patrón outbox). */
public interface PhoneSubmissionOutbox {
    Optional<PhoneSubmission> find(UUID id);

    Optional<PhoneSubmission> findLatest(UUID processId);

    /** Guarda el envío y cierra el anterior del mismo proceso, si hubo un rechazo. */
    void add(PhoneSubmission submission);

    /** @return envíos sin publicar y todavía dentro del plazo */
    List<PhoneSubmission> findUnpublished(Instant now);

    void markPublished(UUID id, Instant now);
}
