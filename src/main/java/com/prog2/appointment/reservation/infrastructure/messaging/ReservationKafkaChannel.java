package com.prog2.appointment.reservation.infrastructure.messaging;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.Admin;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.support.Acknowledgment;
import com.prog2.appointment.infrastructure.config.ReservationProperties;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.ports.in.ReceiveReservationActionUseCase;
import com.prog2.appointment.reservation.domain.ports.out.ReservationMessagingReadiness;

/** Recibe las acciones asignadas y verifica disponibilidad antes de admitir una reserva. */
@RequiredArgsConstructor
public final class ReservationKafkaChannel implements ReservationMessagingReadiness {
    public static final String ID = "reservation-actions";
    private static final System.Logger LOG = System.getLogger(ReservationKafkaChannel.class.getName());
    private final KafkaListenerEndpointRegistry registry;
    private final ReceiveReservationActionUseCase receive;
    private final ReservationActionParser parser;
    private final ReservationProperties properties;
    private final PhoneDestination phoneDestination;
    private final String actions;

    @KafkaListener(id = ID, idIsGroup = false, topics = "${RESERVATION_KAFKA_ACTIONS_TOPIC}", autoStartup = "false")
    public void onMessage(org.apache.kafka.clients.consumer.ConsumerRecord<String, String> message, Acknowledgment ack) {
        var action = parser.parse(message.key(), message.value());
        if (action.isPresent()) receive.receive(action.get());
        else LOG.log(System.Logger.Level.WARNING, "Invalid reservation action ignored");
        ack.acknowledge();
    }

    @Override
    public synchronized void requestPreparation() {
        var container = registry.getListenerContainer(ID);
        if (container != null && !container.isRunning()) container.start();
    }

    @Override
    public void requireReady() {
        requestPreparation();
        var container = registry.getListenerContainer(ID);
        var partitions = container == null ? null : container.getAssignedPartitions();
        if (container == null || !container.isRunning() || partitions == null
                || partitions.stream().noneMatch(partition -> partition.topic().equals(actions))) throw unavailable();
        try {
            verifyMetadata(phoneDestination.bootstrap(), List.of(actions, phoneDestination.topic()), properties.metadataTimeout());
        } catch (RuntimeException _) {
            throw unavailable();
        }
    }

    static void verifyMetadata(String servers, List<String> topics, Duration timeout) {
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
                    admin.describeTopics(topics)
                            .allTopicNames()
                            .get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            for (String assigned : topics) {
                if (description.get(assigned).partitions().isEmpty()) {
                    throw unavailable();
                }
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (java.util.concurrent.ExecutionException
                | java.util.concurrent.TimeoutException _) {
            throw unavailable();
        } finally {
            admin.close(Duration.ZERO);
        }
    }

    public record PhoneDestination(String bootstrap, String topic, String groupId) {}

    private static ReservationGatewayException unavailable() {
        return new ReservationGatewayException(ReservationFailure.MESSAGING_NOT_READY, false, false);
    }
}
