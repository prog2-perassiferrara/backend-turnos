package com.prog2.appointment.reservation.application.usecases;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import com.prog2.appointment.reservation.application.service.ReservationExecutionGuard;
import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.exception.ReservationStorageException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.domain.model.StartReservationRequest;
import com.prog2.appointment.reservation.domain.ports.in.StartReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationMessagingReadiness;
import com.prog2.appointment.reservation.domain.ports.out.ReservationPatientGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;

/**
 * Una intención durable por acción; las repeticiones nunca ejecutan los POST de una ejecución
 * anterior.
 */
@RequiredArgsConstructor
public final class StartReservationUseCaseImpl implements StartReservationUseCase {
    private final ReservationPatientGateway patients;
    private final ReservableSlotGateway slots;
    private final AppointmentHoldGateway holds;
    private final ReservationProcessRepository repository;
    private final ReservationMessagingReadiness messaging;
    private final ReservationExecutionGuard guard;
    private final Clock clock;

    @Override
    public StartResult start(long ownerId, StartReservationRequest request) {
        if (ownerId <= 0 || request == null) {
            throw error(ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
        messaging.requestPreparation();
        var existing = repository.find(request.requestId());
        if (existing.isPresent()) {
            return replay(existing.get(), ownerId, request);
        }
        repository
                .findPending(ownerId)
                .ifPresent(
                        value -> {
                            throw error(ReservationFailure.ACTIVE_RESERVATION_PROCESS, value);
                        });
        validTime(request.selection());
        var patient = patients.get(ownerId);
        if (patient.ownerId() != ownerId) {
            throw error(ReservationFailure.PROFILE_NOT_RESERVABLE, null);
        }

        var professionalName = slots.verify(request.selection());

        messaging.requireReady();

        var begin = repository.begin(ReservationProcess.begin(request, patient, professionalName));
        var process = begin.process();

        if (!begin.created()) {
            if (!process.id().equals(request.requestId())) {
                throw error(ReservationFailure.ACTIVE_RESERVATION_PROCESS, process);
            }
            return replay(process, ownerId, request);
        }
        return new StartResult(guarded(process.id(), this::startKnownIntent), false);
    }

    @Override
    public ReservationProcess resumeKnownHold(UUID processId) {
        return guarded(processId, process -> confirmHold(process, true));
    }

    private ReservationProcess current(UUID id) {
        return repository.find(id).orElseThrow(ReservationStorageException::new);
    }

    private ReservationProcess guarded(UUID id, UnaryOperator<ReservationProcess> operation) {
        var acquired = guard.tryAcquire(id);
        if (acquired.isEmpty()) return current(id);
        try (var _ = acquired.orElseThrow()) {
            return operation.apply(current(id));
        }
    }

    private StartResult replay(
            ReservationProcess process, long ownerId, StartReservationRequest request) {
        if (!process.matches(ownerId, request)) {
            throw error(ReservationFailure.REQUEST_ID_CONFLICT, null);
        }
        return new StartResult(process, true);
    }

    private ReservationProcess startKnownIntent(ReservationProcess process) {
        if (process.phase() != ReservationPhase.HOLD_PENDING) return process;
        try {
            return confirmHold(createHold(process), false);
        } catch (ReservationGatewayException failure) {
            return recordFailure(process, failure);
        } catch (ReservationStorageException _) {
            throw error(ReservationFailure.STORAGE_UNAVAILABLE, process);
        }
    }

    private ReservationProcess confirmHold(ReservationProcess process, boolean recovering) {
        if (process.phase() != ReservationPhase.HELD) return process;
        var id = process.id();
        var now = clock.instant();
        if (!now.isBefore(process.hold().expiresAt())) {
            return repository.update(id, value -> value.expireUnconfirmedHold(now));
        }
        if (recovering) messaging.requireReady();
        try {
            var claim = repository.beginInitialConfirmation(id, clock.instant());
            if (claim.isEmpty()) return current(id);
            var claimed = claim.orElseThrow();
            var beforeTransport = clock.instant();
            if (!beforeTransport.isBefore(claimed.hold().expiresAt())) {
                return repository.update(id, value -> value.expireUnsentConfirmation(claimed, beforeTransport));
            }
            var accepted = holds.confirm(claimed);
            return repository.update(id, value -> value.acceptInitialConfirmation(accepted));
        } catch (ReservationGatewayException failure) {
            return recordFailure(process, failure);
        } catch (ReservationStorageException _) {
            throw error(ReservationFailure.STORAGE_UNAVAILABLE, process);
        }
    }

    private ReservationProcess recordFailure(ReservationProcess process, ReservationGatewayException failure) {
        var current = repository.update(process.id(), value -> value.recordFailure(failure, clock.instant()));
        return switch (current.phase()) {
            case WAITING_FOR_PHONE, WAITING_FOR_REQUEST, CONFIRMED, CANCELLED -> current;
            default -> throw error(failure.failure(), current);
        };
    }

    private ReservationProcess createHold(ReservationProcess process) {
        try {
            return sendHold(process);
        } catch (ReservationGatewayException failure) {
            if (!uncertain(failure)) throw failure;
        }
        requireFreeAfterUncertainty(process);
        if (!isFuture(process.selection())) {
            throw abandon(process, ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
        try {
            slots.verify(process.selection());
            messaging.requireReady();
            return sendHold(process);
        } catch (ReservationGatewayException failure) {
            if (uncertain(failure)) requireFreeAfterUncertainty(process);
            throw abandon(process, failure.failure(), null);
        }
    }

    private ReservationProcess sendHold(ReservationProcess process) {
        if (!isFuture(process.selection())) {
            throw new ReservationGatewayException(ReservationFailure.INVALID_RESERVATION_SELECTION, false, true);
        }
        var hold = holds.create(process);
        return repository.update(process.id(), value -> value.acceptHold(hold));
    }

    private static boolean uncertain(ReservationGatewayException failure) {
        return failure.attempted() && !failure.definitive();
    }

    private void requireFreeAfterUncertainty(ReservationProcess process) {
        try {
            holds.findOccupancy(process.selection()).ifPresent(occupied -> {
                // Una ocupación observada no acredita que el hold sea nuestro.
                throw abandon(process, ReservationFailure.SLOT_NOT_AVAILABLE, occupied.expiresAt());
            });
        } catch (ReservationGatewayException failure) {
            throw abandon(process, failure.failure(), null);
        }
    }

    private ReservationOperationException abandon(
            ReservationProcess process, ReservationFailure failure, Instant recheckAt) {
        var closed =
                repository.update(
                        process.id(),
                        value ->
                                value.abandonHoldAttempt(
                                        ReservationFailure.HOLD_CREATION_UNCERTAIN.name(),
                                        clock.instant()));
        return new ReservationOperationException(failure, closed.id(), recheckAt);
    }

    private void validTime(ReservationSelection selection) {
        if (!isFuture(selection)) {
            throw error(ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
    }

    private boolean isFuture(ReservationSelection selection) {
        var now = clock.instant().atZone(clock.getZone()).toLocalDateTime();
        return selection.date().atTime(selection.startTime()).isAfter(now);
    }

    private static ReservationOperationException error(
            ReservationFailure failure, ReservationProcess process) {
        return new ReservationOperationException(failure, process == null ? null : process.id());
    }
}
