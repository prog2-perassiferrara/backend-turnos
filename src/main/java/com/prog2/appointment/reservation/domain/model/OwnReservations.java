package com.prog2.appointment.reservation.domain.model;

import java.util.List;

/** Pendiente del usuario e historial paginado. */
public record OwnReservations(
        ReservationStatus pending, List<ReservationStatus> history, long totalElements, int page, int size) {
    public OwnReservations {
        history = List.copyOf(history);
    }
}
