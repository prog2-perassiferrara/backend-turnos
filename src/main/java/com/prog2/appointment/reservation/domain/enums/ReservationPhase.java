package com.prog2.appointment.reservation.domain.enums;

/** Fase guardada del proceso. Los nombres forman parte del contrato con Android. */
public enum ReservationPhase {
    /** Intención guardada, todavía sin hold. */
    HOLD_PENDING,
    /** Hora bloqueada en cátedra, confirmación inicial sin respuesta conocida. */
    HELD,
    /** Cátedra aceptó la confirmación inicial y falta su pedido de teléfono. */
    WAITING_FOR_REQUEST,
    WAITING_FOR_PHONE,
    /** Teléfono guardado, pendiente de publicar. */
    PHONE_QUEUED,
    /** Teléfono publicado, falta el resultado. */
    WAITING_FOR_RESULT,
    FAILED,
    EXPIRED,
    CONFIRMED,
    CANCELLED;

    /** @return si el proceso terminó y ya no ocupa el lugar del pendiente del usuario */
    public boolean isFinal() {
        return this == FAILED || this == EXPIRED || this == CONFIRMED || this == CANCELLED;
    }
}
