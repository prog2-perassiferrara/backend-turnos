package com.prog2.appointment.reservation.infrastructure.messaging.dto;


import java.time.Instant;
import java.util.Map;

/** Contrato v1 explícito; se serializa como texto JSON, sin cabeceras Java. */
public record PhoneSubmissionEvent(
        String eventId,
        String eventType,
        String groupId,
        String reservationProcessId,
        String holdId,
        String requestEventId,
        Map<String, String> information,
        Instant occurredAt,
        int schemaVersion) {

    @Override
    public String toString() {
        return "PhoneSubmissionEvent[eventId=" + eventId + "]";
    }
}
