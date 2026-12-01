package com.prog2.appointment.reservation.domain.ports.out;

import com.prog2.appointment.reservation.domain.model.HoldDetails;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;

/** Bloqueo temporal de una hora en cátedra. Cada llamada hace un solo intento. */
public interface AppointmentHoldGateway {
    /** @return identificadores y vencimiento asignados por cátedra */
    HoldDetails create(ReservationProcess process);

    /** Confirma inicialmente el hold. Después cátedra pide el teléfono por Kafka. */
    void confirm(ReservationProcess process);
}
