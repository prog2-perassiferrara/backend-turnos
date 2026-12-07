package com.prog2.appointment.reservation.infrastructure.messaging;

import com.prog2.appointment.reservation.domain.ports.in.ReceiveReservationActionUseCase;
import com.prog2.appointment.reservation.infrastructure.messaging.dto.ReservationActionEvent;
import com.prog2.appointment.reservation.infrastructure.messaging.mapper.ReservationActionMapper;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Escucha los pedidos de teléfono y los resultados de cátedra. El offset se confirma después de que el
 * caso de uso guardó el cambio. Un mensaje que no cumple el contrato se descarta: repetirlo no lo arregla.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationActionsListener {
    public static final String ID = "reservation-actions";
    private final JsonMapper json;
    private final ReservationActionMapper mapper;
    private final ReceiveReservationActionUseCase receive;

    @KafkaListener(id = ID, idIsGroup = false, topics = "${RESERVATION_KAFKA_ACTIONS_TOPIC}")
    public void onMessage(ConsumerRecord<String, String> message) {
        read(message.value()).flatMap(event -> mapper.toDomain(message.key(), event))
                .ifPresentOrElse(receive::receive,
                        () -> log.warn("Invalid reservation event discarded, offset {}", message.offset()));
    }

    private Optional<ReservationActionEvent> read(String payload) {
        try {
            return Optional.ofNullable(json.readValue(payload, ReservationActionEvent.class));
        } catch (RuntimeException _) {
            return Optional.empty();
        }
    }
}
