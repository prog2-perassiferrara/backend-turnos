package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.ports.in.RecoverReservationProcessesUseCase;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Pone al día los pendientes sin cambios recientes, por ejemplo después de un reinicio o de perder un
 * evento. Solo consulta a cátedra: nunca repite un POST. Si cátedra no responde, se reintenta en la
 * próxima vuelta sin cerrar el proceso.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecoverReservationProcessesUseCaseImpl implements RecoverReservationProcessesUseCase {
    /** Supera lo que puede tardar un inicio normal, para no intervenir mientras está en curso. */
    private static final Duration QUIET_TIME = Duration.ofSeconds(30);
    private final ReservationProcessRepository repository;
    private final CentralAppointmentGateway central;
    private final Clock clock;

    @Override
    public void recoverPending() {
        for (var process : repository.findStale(clock.instant().minus(QUIET_TIME))) {
            try {
                recover(process);
            } catch (ReservationGatewayException | ReservationConflictException failure) {
                log.warn("Process {} not recovered yet: {}", process.id(), failure.getMessage());
            }
        }
    }

    private void recover(ReservationProcess process) {
        var now = clock.instant();
        if (process.hold() == null) {
            // Se guardó la intención pero no los IDs del hold: no hay con qué consultarlo.
            repository.update(process.id(),
                    current -> current.fail(ReservationFailure.HOLD_CREATION_UNCERTAIN, now));
            return;
        }
        var evidence = central.find(process);
        repository.update(process.id(), current ->
                evidence.map(value -> current.reconcile(value, now)).orElse(current).expireIfOverdue(now));
    }
}
