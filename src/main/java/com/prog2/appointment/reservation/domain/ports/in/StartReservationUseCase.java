package com.prog2.appointment.reservation.domain.ports.in;

import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.StartReservationRequest;

/** CU-04. Inicia una reserva. */
public interface StartReservationUseCase {
    /** @return proceso creado, o el ya guardado si se repite el mismo pedido */
    StartResult start(long ownerId, StartReservationRequest request);

    /** @param replayed si el pedido ya existía y no se hizo ninguna llamada a cátedra */
    record StartResult(ReservationProcess process, boolean replayed) {}
}
