package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.ports.in.PublishPendingPhonesUseCase;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.domain.ports.out.PhoneSubmissionOutbox;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Publica los teléfonos del outbox. Si falla, la próxima vuelta usa el mismo eventId hasta que venza el
 * plazo. Si Turnos cae después del ACK, se publica otra vez y cátedra ignora el duplicado.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PublishPendingPhonesUseCaseImpl implements PublishPendingPhonesUseCase {
    private final PhoneSubmissionOutbox outbox;
    private final ReservationProcessRepository repository;
    private final PhonePublicationGateway publisher;
    private final Clock clock;

    @Override
    public void publishPending() {
        outbox.findUnpublished(clock.instant()).forEach(this::publish);
    }

    private void publish(PhoneSubmission submission) {
        try {
            publisher.publish(submission);
            outbox.markPublished(submission.id(), clock.instant());
            repository.update(submission.processId(), ReservationProcess::phonePublished);
        } catch (ReservationGatewayException | ReservationConflictException _) {
            log.warn("Phone {} publication incomplete, it will be reviewed", submission.id());
        }
    }
}
