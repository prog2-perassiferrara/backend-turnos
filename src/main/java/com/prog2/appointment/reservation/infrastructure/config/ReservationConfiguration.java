package com.prog2.appointment.reservation.infrastructure.config;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.infrastructure.config.AvailabilityProperties;
import com.prog2.appointment.infrastructure.config.TechnicalAccessProperties;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import com.prog2.appointment.reservation.application.usecases.StartReservationUseCaseImpl;
import com.prog2.appointment.reservation.domain.ports.in.StartReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationPatientGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientAppointmentHoldAdapter;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientCentralAppointmentAdapter;
import com.prog2.appointment.reservation.infrastructure.messaging.KafkaPhoneSubmissionAdapter;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationActionParser;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationActionsListener;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.json.JsonMapper;

/** Arma los objetos del slice que necesitan parámetros. El resto los descubre Spring con @Component. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ReservationConfiguration {
    @Bean
    StartReservationUseCase startReservationUseCase(ReservationPatientGateway patients,
            ReservableSlotGateway slots, AppointmentHoldGateway holds, ReservationProcessRepository repository,
            Clock clock, AvailabilityProperties availability) {
        return new StartReservationUseCaseImpl(
                patients, slots, holds, repository, clock.withZone(availability.timeZone()));
    }

    @Bean
    WebClient reservationCentralClient(TechnicalAccessProperties properties,
            @Value("${app.reservation.http-timeout}") Duration timeout) {
        return HttpTransport.client(properties.centralBaseUrl(), timeout);
    }

    @Bean
    AppointmentHoldGateway appointmentHoldGateway(WebClient reservationCentralClient,
            TechnicalAccessUseCase access, @Value("${app.reservation.http-timeout}") Duration timeout) {
        return new WebClientAppointmentHoldAdapter(reservationCentralClient, access, timeout);
    }

    @Bean
    CentralAppointmentGateway centralAppointmentGateway(WebClient reservationCentralClient,
            TechnicalAccessUseCase access, @Value("${app.reservation.http-timeout}") Duration timeout) {
        return new WebClientCentralAppointmentAdapter(reservationCentralClient, access, timeout);
    }

    @Bean
    PhonePublicationGateway phonePublicationGateway(KafkaTemplate<Object, Object> template, JsonMapper json,
            TechnicalAccessProperties properties, @Value("${RESERVATION_KAFKA_PHONE_TOPIC}") String topic,
            @Value("${app.reservation.phone-publish-timeout}") Duration timeout) {
        return new KafkaPhoneSubmissionAdapter(template, json, topic, properties.expectedGroup(), timeout);
    }

    @Bean
    ReservationActionParser reservationActionParser(JsonMapper json, TechnicalAccessProperties properties) {
        return new ReservationActionParser(json, properties.expectedGroup());
    }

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
