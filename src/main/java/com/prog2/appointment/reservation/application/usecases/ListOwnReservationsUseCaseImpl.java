package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.model.OwnReservations;
import com.prog2.appointment.reservation.domain.model.ReservationStatus;
import com.prog2.appointment.reservation.domain.ports.in.ListOwnReservationsUseCase;
import com.prog2.appointment.reservation.domain.ports.out.PhoneSubmissionOutbox;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Lista el pendiente y el historial del usuario desde la base local. */
@Component
@RequiredArgsConstructor
public class ListOwnReservationsUseCaseImpl implements ListOwnReservationsUseCase {
    private final ReservationProcessRepository repository;
    private final PhoneSubmissionOutbox outbox;
    private final Clock clock;

    @Override
    public OwnReservations list(long ownerId, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new ReservationOperationException(ReservationFailure.INVALID_RESERVATION_PAGE, null);
        }
        var now = clock.instant();
        var own = repository.findOwn(ownerId, page, size);
        var pending = own.pending() == null ? null : ReservationStatus.of(
                own.pending(), outbox.findLatest(own.pending().id()).orElse(null), now);
        var history = own.history().stream().map(value -> ReservationStatus.of(value, null, now)).toList();
        return new OwnReservations(pending, history, own.totalElements(), page, size);
    }
}
