package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.domain.model.ReservationAction;
import com.prog2.appointment.reservation.domain.ports.in.ReceiveReservationActionUseCase;
import com.prog2.appointment.reservation.domain.ports.out.ProcessedEventRepository;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guarda el eventId y el cambio del proceso en la misma transacción: quedan los dos o ninguno. Si Kafka
 * entrega el evento otra vez, se reconoce por su eventId y no se repite.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReceiveReservationActionUseCaseImpl implements ReceiveReservationActionUseCase {
    private final ReservationProcessRepository repository;
    private final ProcessedEventRepository events;
    private final Clock clock;

    @Override
    @Transactional
    public void receive(ReservationAction action) {
        var eventId = action.correlation().eventId();
        if (events.exists(eventId)) return;
        repository.findByCentralProcessId(action.correlation().centralProcessId()).ifPresentOrElse(
                process -> repository.update(process.id(), current -> current.apply(action, clock.instant())),
                () -> log.warn("Event {} belongs to an unknown process and was ignored", eventId));
        events.add(eventId);
    }
}
