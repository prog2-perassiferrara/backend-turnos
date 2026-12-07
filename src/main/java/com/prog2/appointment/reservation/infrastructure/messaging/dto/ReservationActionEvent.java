package com.prog2.appointment.reservation.infrastructure.messaging.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.time.LocalDate;

/** Evento v1 del tópico de acciones de cátedra; los campos que no se usan se ignoran. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReservationActionEvent(
        String eventId,
        String eventType,
        Integer schemaVersion,
        String reservationProcessId,
        String holdId,
        String groupId,
        String requiredField,
        Instant expiresAt,
        Instant occurredAt,
        String requestEventId,
        Long reservationId,
        Long professionalId,
        LocalDate date,
        String startTime,
        String status,
        String reason) {}
