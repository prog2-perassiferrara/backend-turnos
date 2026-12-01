package com.prog2.appointment.reservation.domain.exception;

/** Otra escritura ganó: ya existe un proceso equivalente o la fila cambió mientras se modificaba. */
public final class ReservationConflictException extends RuntimeException {
    public ReservationConflictException() {
        super("Reservation was modified concurrently");
    }
}
