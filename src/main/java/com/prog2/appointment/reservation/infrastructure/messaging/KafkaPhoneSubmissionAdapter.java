package com.prog2.appointment.reservation.infrastructure.messaging;

import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.infrastructure.messaging.mapper.PhoneSubmissionEventMapper;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import com.prog2.appointment.infrastructure.config.TechnicalAccessProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Publica el teléfono con el proceso central como message key y espera el ACK del broker. */
@Component
public class KafkaPhoneSubmissionAdapter implements PhonePublicationGateway {
    private static final Duration ACK_TIMEOUT = Duration.ofSeconds(5);
    private final KafkaTemplate<Object, Object> template;
    private final JsonMapper json;
    private final PhoneSubmissionEventMapper mapper;
    private final String groupId;
    private final String topic;

    public KafkaPhoneSubmissionAdapter(KafkaTemplate<Object, Object> template, JsonMapper json, PhoneSubmissionEventMapper mapper,
            TechnicalAccessProperties properties, @Value("${RESERVATION_KAFKA_PHONE_TOPIC}") String topic) {
        this.template = template;
        this.json = json;
        this.mapper = mapper;
        this.groupId = properties.expectedGroup();
        this.topic = topic;
    }

    @Override
    public void publish(PhoneSubmission phone) {
        try {
            var event = json.writeValueAsString(mapper.toEvent(phone, groupId));
            template.send(topic, phone.centralProcessId(), event).get(ACK_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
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
