package com.prog2.appointment.reservation.infrastructure.messaging;

import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.support.Acknowledgment;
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
    private final String actions;

    @KafkaListener(id = ID, idIsGroup = false, topics = "${RESERVATION_KAFKA_ACTIONS_TOPIC}")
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
        var container = registry.getListenerContainer(ID);
        var partitions = container == null ? null : container.getAssignedPartitions();
        if (container == null || !container.isRunning() || partitions == null
                || partitions.stream().noneMatch(partition -> partition.topic().equals(actions))) throw unavailable();
    }

    public record PhoneDestination(String bootstrap, String topic, String groupId) {}

    private static ReservationGatewayException unavailable() {
        return new ReservationGatewayException(ReservationFailure.MESSAGING_NOT_READY, false, false);
    }
}
