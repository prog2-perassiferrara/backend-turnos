package com.prog2.appointment.reservation.domain.ports.out;

/** Eventos de Kafka ya aplicados. Permite reconocer una entrega repetida. */
public interface ProcessedEventRepository {
    boolean exists(String eventId);

    void add(String eventId);
}
