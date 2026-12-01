package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.application.service.ReservationExecutionGuard;
import com.prog2.appointment.reservation.domain.exception.ReservationCancellationException;
import com.prog2.appointment.reservation.domain.enums.CancellationState;
import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.exception.ReservationStorageException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationStatus;
import com.prog2.appointment.reservation.domain.ports.in.CancelReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationCancellationGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

/** Solicita y retoma la cancelación a partir de la misma intención persistida. */
public final class CancelReservationUseCaseImpl implements CancelReservationUseCase {
    private static final int MAX_ATTEMPTS = 3;
    private static final System.Logger LOG = System.getLogger(CancelReservationUseCaseImpl.class.getName());
    private final ReservationProcessRepository repository;
    private final CentralAppointmentGateway central;
    private final ReservationCancellationGateway cancellation;
    private final Clock clock;
    private final Duration retry;
    private final Duration budget;
    private final ReservationExecutionGuard guard;

    public CancelReservationUseCaseImpl(ReservationProcessRepository repository,
            CentralAppointmentGateway central, ReservationCancellationGateway cancellation,
            Clock clock, Duration httpTimeout, Duration retry, ReservationExecutionGuard guard) {
        this.repository = repository;
        this.central = central;
        this.cancellation = cancellation;
        this.clock = clock;
        this.retry = retry;
        this.guard = guard;
        // Tres pares GET/POST, cada llamada limitada a 2 * httpTimeout; no es un contador de ciclos.
        this.budget = httpTimeout.multipliedBy(12).plus(retry);
    }

    @Override
    public ReservationStatus cancel(long ownerId, UUID processId) {
        try {
            repository.requestCancellation(ownerId, processId, clock.instant());
            return recover(processId);
        } catch (ReservationCancellationException failure) {
            throw new ReservationOperationException(failure.failure(), null);
        }
    }

    @Override
    public ReservationStatus recover(UUID processId) {
        var acquired = guard.tryAcquire(processId);
        if (acquired.isEmpty()) return view(processId, null);
        try (var _ = acquired.orElseThrow()) {
            var claim = repository.beginCancellationAttempt(processId, clock.instant(), budget);
            return view(processId, claim.isEmpty() ? null : execute(claim.orElseThrow()));
        }
    }

    private String execute(ReservationProcess claimed) {
        boolean posted = false;
        String warning = null;
        var id = claimed.id();
        try {
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                var current = find(id);
                if (!sameAttempt(current, claimed)) return null;
                var evidence = central.find(current).filter(value -> value.belongsTo(current));
                if (evidence.isEmpty()) {
                    warning = ReservationFailure.APPOINTMENT_STATUS_UNAVAILABLE.name();
                    return warning;
                }
                if (evidence.get().state() != CentralAppointmentState.CONFIRMED
                        || current.phase() != ReservationPhase.CONFIRMED) {
                    repository.reconcile(id, evidence.get(), clock.instant());
                    warning = null;
                    return null;
                }
                // El recuperador puede verificar un intento detenido. Solo su dueño puede reabrirlo.
                if (current.cancellation() == CancellationState.RETRY_REQUIRED) return current.reasonCode();
                var latest = find(id);
                if (!sameAttempt(latest, claimed) || latest.phase() != ReservationPhase.CONFIRMED) return null;

                LOG.log(System.Logger.Level.INFO, "Cancellation POST: process={0}, attempt={1}/{2}",
                        id, attempt, MAX_ATTEMPTS);
                posted = true;
                warning = ReservationFailure.CANCELLATION_UNCERTAIN.name();
                try {
                    var result = repository.confirmCancellation(id, cancellation.cancel(latest), clock.instant());
                    warning = result.phase() == ReservationPhase.CANCELLED
                            ? null : ReservationFailure.CORRELATION_MISMATCH.name();
                    return warning;
                } catch (ReservationGatewayException failure) {
                    warning = failure.failure().name();
                    if (failure.definitive()) return warning;
                }
            }
            return warning;
        } catch (ReservationGatewayException unavailable) {
            warning = unavailable.failure().name();
            return warning;
        } finally {
            var now = clock.instant();
            repository.finishCancellationAttempt(id, claimed.writeId(), posted, warning, now, now.plus(retry));
            if (warning != null) LOG.log(System.Logger.Level.WARNING,
                    "Cancellation pending: process={0}, code={1}", id, warning);
        }
    }

    private static boolean sameAttempt(ReservationProcess current, ReservationProcess claimed) {
        return current.cancellation() != null && current.writeId().equals(claimed.writeId());
    }

    private ReservationProcess find(UUID id) {
        return repository.find(id).orElseThrow(ReservationStorageException::new);
    }

    private ReservationStatus view(UUID id, String warning) {
        var process = find(id);
        var phone = repository.latestPhone(id).orElse(null);
        var local = ReservationStatus.local(process, phone, clock.instant());
        return new ReservationStatus(process, local.phoneRequestId(), local.canSubmitPhone(), warning);
    }
}
