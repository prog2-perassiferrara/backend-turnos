package com.prog2.appointment.reservation.domain.ports.out;

import com.prog2.appointment.reservation.domain.model.PhoneSubmission;

/** Publicación del teléfono en Kafka. */
public interface PhonePublicationGateway {
    /** Retorna cuando el broker recibió el mensaje. La confirmación de la reserva llega después. */
    void publish(PhoneSubmission submission);
}
