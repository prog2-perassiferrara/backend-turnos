package com.prog2.appointment.reservation.infrastructure.client.mapper;

import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.model.CentralAppointment;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.infrastructure.client.dto.CentralAppointmentResponse;
import org.springframework.stereotype.Component;

/** Traduce una reserva del listado de cátedra al dominio. */
@Component
public class CentralAppointmentMapper {
    public CentralAppointment toDomain(CentralAppointmentResponse row) {
        return new CentralAppointment(row.reservationProcessId(), row.externalPatientId(),
                new ReservationSelection(row.professionalId(), row.appointmentDate(), row.startTime()),
                row.reservationId(), CentralAppointmentState.valueOf(row.status()));
    }
}
