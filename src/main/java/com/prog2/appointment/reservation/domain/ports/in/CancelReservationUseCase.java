package com.prog2.appointment.reservation.domain.ports.in;

import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import java.util.UUID;

/** CU-08. Cancela una reserva propia confirmada. */
public interface CancelReservationUseCase {
    ReservationProcess cancel(long ownerId, UUID processId);
}
