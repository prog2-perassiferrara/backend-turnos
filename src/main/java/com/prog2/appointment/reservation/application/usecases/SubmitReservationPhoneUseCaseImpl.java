package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationStatus;
import com.prog2.appointment.reservation.domain.model.SubmitPhoneRequest;
import com.prog2.appointment.reservation.domain.ports.in.SubmitReservationPhoneUseCase;
import com.prog2.appointment.reservation.domain.ports.out.PhoneSubmissionOutbox;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guarda el teléfono y el avance del proceso en la misma transacción. No usa Kafka: aunque el broker esté
 * caído, el teléfono queda guardado y se publica después.
 */
@Component
@RequiredArgsConstructor
public class SubmitReservationPhoneUseCaseImpl implements SubmitReservationPhoneUseCase {
    private final ReservationProcessRepository repository;
    private final PhoneSubmissionOutbox outbox;
    private final Clock clock;

    @Override
    @Transactional
    public Result submit(long ownerId, UUID processId, SubmitPhoneRequest request) {
        var process = repository.find(processId).filter(value -> value.belongsTo(ownerId))
                .orElseThrow(() -> new ReservationOperationException(
                        ReservationFailure.RESERVATION_PROCESS_NOT_FOUND, null));
        var phone = normalize(request.phoneNumber(), processId);
        var now = clock.instant();
        var previous = outbox.find(request.requestId());
        if (previous.isPresent()) {
            if (!previous.get().matches(processId, phone)) {
                throw new ReservationOperationException(ReservationFailure.REQUEST_ID_CONFLICT, processId);
            }
            return new Result(ReservationStatus.of(process, previous.get(), now), true);
        }
        requireSubmittable(process, now);
        var submission = PhoneSubmission.create(request.requestId(), process, phone, now);
        outbox.add(submission);
        var queued = repository.update(processId, ReservationProcess::queuePhone);
        return new Result(ReservationStatus.of(queued, submission, now), false);
    }

    private static String normalize(String value, UUID processId) {
        try {
            return PhoneSubmission.normalize(value);
        } catch (IllegalArgumentException _) {
            throw new ReservationOperationException(ReservationFailure.INVALID_PHONE_NUMBER, processId);
        }
    }

    private static void requireSubmittable(ReservationProcess process, Instant now) {
        if (process.canSubmitPhone(now)) return;
        var failure = switch (process.phase()) {
            case PHONE_QUEUED, WAITING_FOR_RESULT -> ReservationFailure.PHONE_SUBMISSION_ACTIVE;
            case WAITING_FOR_PHONE -> ReservationFailure.PHONE_WINDOW_CLOSED;
            default -> ReservationFailure.PHONE_NOT_REQUESTED;
        };
        throw new ReservationOperationException(failure, process.id());
    }
}
