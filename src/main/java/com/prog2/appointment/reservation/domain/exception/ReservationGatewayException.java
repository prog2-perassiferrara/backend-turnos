package com.prog2.appointment.reservation.domain.exception;

import com.prog2.appointment.reservation.domain.enums.ReservationFailure;

/** Fallo de una dependencia externa, sin conservar su respuesta. */
public final class ReservationGatewayException extends RuntimeException {
    private final ReservationFailure failure;
    private final boolean definitive;

    /**
     * @param failure motivo seguro para informar
     * @param definitive si la dependencia rechazó la operación. En otro caso no se sabe si la realizó
     */
    public ReservationGatewayException(ReservationFailure failure, boolean definitive) {
        super("Reservation dependency failed: " + failure);
        this.failure = failure;
        this.definitive = definitive;
    }

    public ReservationFailure failure() {
        return failure;
    }

    public boolean definitive() {
        return definitive;
    }
}
