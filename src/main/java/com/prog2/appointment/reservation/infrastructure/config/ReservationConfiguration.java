package com.prog2.appointment.reservation.infrastructure.config;

import com.prog2.appointment.reservation.infrastructure.messaging.ReservationActionsListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;

/** Comportamiento de Kafka para reservas: fallos al recibir y privacidad al publicar. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ReservationConfiguration {
    /**
     * Si no se puede guardar un evento, se reintenta tres veces y después se detiene el listener sin
     * confirmar el offset. La tarea de recuperación lo inicia otra vez y Kafka repite la entrega.
     */
    @Bean
    DefaultErrorHandler reservationKafkaErrorHandler(KafkaListenerEndpointRegistry listeners) {
        var handler = new DefaultErrorHandler((_, _) ->
                listeners.getListenerContainer(ReservationActionsListener.ID).stop(() -> {}),
                new FixedBackOff(1000, 3));
        handler.setAckAfterHandle(false);
        handler.setCommitRecovered(false);
        return handler;
    }

    /** El listener por defecto escribe el teléfono en el log cuando falla una publicación. */
    @Bean
    ProducerListener<Object, Object> phoneProducerListener() {
        return new ProducerListener<>() {};
    }
}
