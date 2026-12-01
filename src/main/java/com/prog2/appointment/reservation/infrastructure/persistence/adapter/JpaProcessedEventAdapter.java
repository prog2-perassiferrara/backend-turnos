package com.prog2.appointment.reservation.infrastructure.persistence.adapter;

import com.prog2.appointment.reservation.domain.ports.out.ProcessedEventRepository;
import com.prog2.appointment.reservation.infrastructure.persistence.repository.JpaProcessedReservationEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Registra los eventId. Participa en la transacción del caso de uso que aplica el evento. */
@Component
@RequiredArgsConstructor
public class JpaProcessedEventAdapter implements ProcessedEventRepository {
    private final JpaProcessedReservationEventRepository events;

    @Override
    public boolean exists(String eventId) {
        return events.existsById(eventId);
    }

    @Override
    @Transactional
    public void add(String eventId) {
        events.markProcessed(eventId);
    }
}
