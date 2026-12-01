package com.prog2.appointment.reservation.domain.model;

import java.util.List;

/** Lectura local del pendiente y una página del historial, que no lo incluye. */
public record OwnReservationPage(
        ReservationProcess pending, List<ReservationProcess> history, long totalElements) {
    public OwnReservationPage {
        history = List.copyOf(history);
    }
}
