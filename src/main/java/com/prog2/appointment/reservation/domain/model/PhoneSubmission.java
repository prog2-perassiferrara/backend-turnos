package com.prog2.appointment.reservation.domain.model;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Teléfono guardado para publicar. El id es el eventId que recibe cátedra y no cambia al reintentar,
 * de modo que una publicación repetida se reconoce como duplicada.
 */
public record PhoneSubmission(
        UUID id,
        UUID processId,
        String centralProcessId,
        String holdId,
        String requestEventId,
        String phoneNumber,
        Instant occurredAt,
        Instant expiresAt) {
    private static final Pattern PHONE = Pattern.compile("\\+?\\d{7,15}");

    public static PhoneSubmission create(
            UUID id, ReservationProcess process, String normalizedPhone, Instant now) {
        var hold = process.hold();
        return new PhoneSubmission(id, process.id(), hold.centralProcessId(), hold.holdId(),
                process.requestEventId(), normalizedPhone, now, hold.expiresAt());
    }

    /**
     * @return teléfono sin los separadores que admite cátedra
     * @throws IllegalArgumentException si no cumple el formato del contrato
     */
    public static String normalize(String value) {
        String normalized = value == null ? "" : value.replaceAll("[ \\-().]", "");
        if (!PHONE.matcher(normalized).matches()) throw new IllegalArgumentException("Invalid phone number");
        return normalized;
    }

    /** @return si el pedido repite este mismo envío */
    public boolean matches(UUID process, String normalizedPhone) {
        return processId.equals(process) && phoneNumber.equals(normalizedPhone);
    }

    @Override
    public String toString() {
        return "PhoneSubmission[id=" + id + "]";
    }
}
