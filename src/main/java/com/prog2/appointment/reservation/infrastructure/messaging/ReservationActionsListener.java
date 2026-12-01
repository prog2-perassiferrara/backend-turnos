package com.prog2.appointment.reservation.infrastructure.messaging;

import com.prog2.appointment.reservation.domain.ports.in.ReceiveReservationActionUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Escucha los pedidos de teléfono y los resultados de cátedra. El offset se confirma después de que el
 * caso de uso guardó el cambio. Un mensaje que no cumple el contrato se descarta: repetirlo no lo arregla.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationActionsListener {
    public static final String ID = "reservation-actions";
    private final ReservationActionParser parser;
    private final ReceiveReservationActionUseCase receive;

    @KafkaListener(id = ID, idIsGroup = false, topics = "${RESERVATION_KAFKA_ACTIONS_TOPIC}")
    public void onMessage(ConsumerRecord<String, String> message) {
        parser.parse(message.key(), message.value()).ifPresentOrElse(receive::receive,
                () -> log.warn("Invalid reservation event discarded, offset {}", message.offset()));
    }
}
