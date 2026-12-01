package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.ports.in.CancelReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Cancela primero en cátedra y después localmente. Si se pierde la respuesta, el usuario puede repetirla
 * sin riesgo. También puede llegar antes el evento AppointmentCancelled.
 */
@Component
@RequiredArgsConstructor
public class CancelReservationUseCaseImpl implements CancelReservationUseCase {
    private final ReservationProcessRepository repository;
    private final CentralAppointmentGateway central;
    private final Clock clock;

    @Override
    public ReservationProcess cancel(long ownerId, UUID processId) {
        var process = repository.find(processId).filter(value -> value.belongsTo(ownerId))
                .orElseThrow(() -> new ReservationOperationException(
                        ReservationFailure.RESERVATION_PROCESS_NOT_FOUND, null));
        if (process.phase() == ReservationPhase.CANCELLED) return process;
        if (process.phase() != ReservationPhase.CONFIRMED) {
            throw new ReservationOperationException(ReservationFailure.CANCELLATION_NOT_ALLOWED, processId);
        }
        central.cancel(process);
        try {
            return repository.update(processId, current -> current.cancel(clock.instant()));
        } catch (ReservationConflictException conflict) {
            return repository.find(processId).orElseThrow(() -> conflict);
        }
    }
}
