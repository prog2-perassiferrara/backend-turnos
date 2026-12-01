package com.prog2.appointment.reservation.application.exception;

import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import java.util.UUID;

/** Rechazo de una operación propia. El proceso se informa solo después de comprobar su dueño. */
public final class ReservationOperationException extends RuntimeException {
    private final ReservationFailure failure;
    private final UUID processId;

    public ReservationOperationException(ReservationFailure failure, UUID processId) {
        super("Reservation operation failed: " + failure);
        this.failure = failure;
        this.processId = processId;
    }

    public ReservationFailure failure() {
        return failure;
    }

    public UUID processId() {
        return processId;
    }
}
