package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.model.ReservationStatus;
import com.prog2.appointment.reservation.domain.ports.in.GetReservationProcessUseCase;
import com.prog2.appointment.reservation.domain.ports.out.PhoneSubmissionOutbox;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Consulta un proceso propio en la base local. Uno ajeno se informa igual que uno inexistente. */
@Component
@RequiredArgsConstructor
public class GetReservationProcessUseCaseImpl implements GetReservationProcessUseCase {
    private final ReservationProcessRepository repository;
    private final PhoneSubmissionOutbox outbox;
    private final Clock clock;

    @Override
    public ReservationStatus get(long ownerId, UUID processId) {
        var process = repository.find(processId).filter(value -> value.belongsTo(ownerId))
                .orElseThrow(() -> new ReservationOperationException(
                        ReservationFailure.RESERVATION_PROCESS_NOT_FOUND, null));
        return ReservationStatus.of(process, outbox.findLatest(processId).orElse(null), clock.instant());
    }
}
