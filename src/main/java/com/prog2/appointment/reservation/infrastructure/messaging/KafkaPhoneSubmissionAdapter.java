package com.prog2.appointment.reservation.infrastructure.messaging;

import lombok.RequiredArgsConstructor;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.infrastructure.messaging.dto.PhoneSubmissionEvent;

import org.springframework.kafka.core.KafkaTemplate;

import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Productor reutilizable con espera acotada; su ACK acredita recepción, nunca confirmación. */
@RequiredArgsConstructor
public final class KafkaPhoneSubmissionAdapter implements PhonePublicationGateway {
    private final KafkaTemplate<Object, Object> template;
    private final ReservationKafkaChannel.PhoneDestination destination;
    private final JsonMapper json;
    private final Clock clock;
    private final Duration timeout;
    @Override
    public void publish(PhoneSubmission phone) {
        if (phone.closedAt() != null || !clock.instant().isBefore(phone.expiresAt()))
            throw unavailable();
        try {
            if (!destination.groupId().equals(phone.event().groupId())) throw unavailable();
            verifyMetadata(destination.bootstrap(), destination.topic(),
                    Duration.ofMillis(Math.max(1, timeout.toMillis() / 2)));
            String payload = json.writeValueAsString(PhoneSubmissionEvent.from(phone));
            if (!clock.instant().isBefore(phone.expiresAt())) throw unavailable();
            template.send(destination.topic(), phone.event().centralProcessId(), payload)
                    .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException | TimeoutException | RuntimeException _) {
            throw unavailable();
        }
    }

    private static ReservationGatewayException unavailable() {
        return new ReservationGatewayException(
                ReservationFailure.PHONE_PUBLICATION_UNCERTAIN, true, false);
    }

    private static void verifyMetadata(String servers, String topic, Duration timeout)
            throws InterruptedException, ExecutionException, TimeoutException {
        var settings =
                Map.<String, Object>of(
                        "bootstrap.servers",
                        servers,
                        "default.api.timeout.ms",
                        Math.toIntExact(timeout.toMillis()),
                        "request.timeout.ms",
                        Math.toIntExact(timeout.toMillis()),
                        "retries",
                        0);
        var admin = Admin.create(settings);
        try {
            var description =
                    admin.describeTopics(List.of(topic))
                            .allTopicNames()
                            .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (description.get(topic).partitions().isEmpty()) {
                throw new IllegalStateException("Phone topic has no partitions");
            }
        } finally {
            admin.close(Duration.ZERO);
        }
    }

}
