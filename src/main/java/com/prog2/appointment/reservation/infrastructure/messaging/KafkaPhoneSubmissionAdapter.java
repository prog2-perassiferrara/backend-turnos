package com.prog2.appointment.reservation.infrastructure.messaging;

import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.infrastructure.messaging.dto.PhoneSubmissionEvent;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Publica el teléfono con el proceso central como message key y espera el ACK del broker. */
@RequiredArgsConstructor
public class KafkaPhoneSubmissionAdapter implements PhonePublicationGateway {
    private final KafkaTemplate<Object, Object> template;
    private final JsonMapper json;
    private final String topic;
    private final String groupId;
    private final Duration timeout;

    @Override
    public void publish(PhoneSubmission phone) {
        try {
            var event = json.writeValueAsString(PhoneSubmissionEvent.from(phone, groupId));
            template.send(topic, phone.centralProcessId(), event).get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw unpublished();
        } catch (ExecutionException | TimeoutException | RuntimeException _) {
            throw unpublished();
        }
    }

    private static ReservationGatewayException unpublished() {
        return new ReservationGatewayException(ReservationFailure.PHONE_PUBLICATION_UNCERTAIN, false);
    }
}
