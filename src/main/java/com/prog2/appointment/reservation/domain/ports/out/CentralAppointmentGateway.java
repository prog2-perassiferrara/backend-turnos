package com.prog2.appointment.reservation.domain.ports.out;

import com.prog2.appointment.reservation.domain.model.CentralAppointment;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import java.util.Optional;

/** Consulta y cancelación de reservas en cátedra. */
public interface CentralAppointmentGateway {
    /** @return reserva central de este proceso, o vacío si cátedra no tiene una */
    Optional<CentralAppointment> find(ReservationProcess process);

    /** Cancela la reserva. Repetirla es seguro: cátedra responde lo mismo si ya estaba cancelada. */
    void cancel(ReservationProcess process);
}
