package com.prog2.appointment.reservation.domain.ports.in;

import com.prog2.appointment.reservation.domain.model.ReservationAction;

/** CU-05. Aplica un evento de cátedra. Si retorna, el cambio quedó guardado. */
public interface ReceiveReservationActionUseCase {
    void receive(ReservationAction action);
}
