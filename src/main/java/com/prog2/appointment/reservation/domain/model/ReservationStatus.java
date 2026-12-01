package com.prog2.appointment.reservation.domain.model;

import java.time.Instant;
import java.util.UUID;

/** Vista propia de un proceso, sin teléfono ni identificadores de cátedra. */
public record ReservationStatus(ReservationProcess process, UUID phoneRequestId, boolean canSubmitPhone) {
    /** @param phone último teléfono enviado, o null */
    public static ReservationStatus of(ReservationProcess process, PhoneSubmission phone, Instant now) {
        return new ReservationStatus(process, phone == null ? null : phone.id(), process.canSubmitPhone(now));
    }
}
