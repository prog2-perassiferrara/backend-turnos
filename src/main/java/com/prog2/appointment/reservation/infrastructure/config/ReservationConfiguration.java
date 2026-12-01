package com.prog2.appointment.reservation.infrastructure.config;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.reservation.domain.ports.in.RecoverReservationProcessesUseCase;
import com.prog2.appointment.reservation.application.usecases.RecoverReservationProcessesUseCaseImpl;
import com.prog2.appointment.reservation.domain.model.ReservationRecoveryPolicy;

import java.time.Clock;
import com.prog2.appointment.reservation.application.service.ReservationExecutionGuard;
import com.prog2.appointment.reservation.domain.ports.in.CancelReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.ReservationCancellationGateway;
import com.prog2.appointment.reservation.application.usecases.CancelReservationUseCaseImpl;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientReservationCancellationAdapter;
import org.springframework.scheduling.annotation.EnableScheduling;
import com.prog2.appointment.reservation.application.usecases.SubmitReservationPhoneUseCaseImpl;
import com.prog2.appointment.reservation.application.usecases.PublishPendingPhonesUseCaseImpl;
import com.prog2.appointment.reservation.domain.ports.in.SubmitReservationPhoneUseCase;
import com.prog2.appointment.reservation.domain.ports.in.PublishPendingPhonesUseCase;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.infrastructure.messaging.KafkaPhoneSubmissionAdapter;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientCentralAppointmentAdapter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.ProducerListener;
import java.util.Map;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.reactive.function.client.WebClient;
import com.prog2.appointment.infrastructure.config.AvailabilityProperties;
import com.prog2.appointment.infrastructure.config.ReservationProperties;
import com.prog2.appointment.availability.domain.ports.in.GetAppointmentOccupanciesUseCase;
import com.prog2.appointment.infrastructure.config.TechnicalAccessProperties;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import com.prog2.appointment.reservation.application.usecases.StartReservationUseCaseImpl;
import com.prog2.appointment.reservation.domain.ports.in.ReceiveReservationActionUseCase;
import com.prog2.appointment.reservation.domain.ports.in.StartReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationPatientGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientAppointmentHoldAdapter;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationActionParser;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationKafkaChannel;
import tools.jackson.databind.json.JsonMapper;

/**
 * Configura recursos y políticas del slice; los componentes simples se descubren por Spring.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class ReservationConfiguration {
    @Bean
    CancelReservationUseCase cancelReservationUseCase(
            ReservationProcessRepository repository, CentralAppointmentGateway central,
            ReservationCancellationGateway cancellation, Clock clock, ReservationProperties properties,
            ReservationExecutionGuard guard) {
        return new CancelReservationUseCaseImpl(repository, central, cancellation, clock,
                properties.httpTimeout(), properties.retryDelay(), guard);
    }

    @Bean
    ReservationCancellationGateway reservationCancellationGateway(TechnicalAccessProperties access,
            TechnicalAccessUseCase session, ReservationProperties properties) {
        return new WebClientReservationCancellationAdapter(centralClient(access, properties),
                session, properties.httpTimeout());
    }

    @Bean
    ReservationProperties reservationProperties(Environment environment) {
        return ReservationProperties.from(environment);
    }

    @Bean
    AppointmentHoldGateway appointmentHoldGateway(
            TechnicalAccessProperties access,
            TechnicalAccessUseCase session,
            ReservationProperties properties, GetAppointmentOccupanciesUseCase occupancies) {
        return new WebClientAppointmentHoldAdapter(centralClient(access, properties),
                session, properties.httpTimeout(), occupancies);
    }

    @Bean
    ReservationActionParser reservationActionParser(
            JsonMapper json, TechnicalAccessProperties properties) {
        return new ReservationActionParser(json, properties.expectedGroup());
    }

    @Bean
    ReservationKafkaChannel.PhoneDestination phoneDestination(TechnicalAccessProperties access,
            @Value("${spring.kafka.bootstrap-servers}") String servers,
            @Value("${RESERVATION_KAFKA_PHONE_TOPIC}") String phones) {
        return new ReservationKafkaChannel.PhoneDestination(servers, phones, access.expectedGroup());
    }

    @Bean
    ReservationKafkaChannel reservationKafkaChannel(
            KafkaListenerEndpointRegistry registry, ReceiveReservationActionUseCase receive,
            ReservationActionParser parser,
            @Value("${RESERVATION_KAFKA_ACTIONS_TOPIC}") String actions) {
        return new ReservationKafkaChannel(registry, receive, parser, actions);
    }

    @Bean
    DefaultErrorHandler reservationKafkaErrorHandler(KafkaListenerEndpointRegistry registry, ReservationProperties properties) {
        var handler = new DefaultErrorHandler(
                (message, failure) -> registry.getListenerContainer(ReservationKafkaChannel.ID).stop(() -> {}),
                new FixedBackOff(properties.retryDelay().toMillis(), properties.attempts() - 1L));
        handler.setAckAfterHandle(false);
        handler.setCommitRecovered(false);
        return handler;
    }

    @Bean
    RecoverReservationProcessesUseCase recoverReservationProcessesUseCase(
            ReservationProcessRepository repository, CentralAppointmentGateway central,
            StartReservationUseCase start, ReservationExecutionGuard guard,
            CancelReservationUseCase cancellations, Clock clock,
            ReservationProperties properties) {
        return new RecoverReservationProcessesUseCaseImpl(repository, central, start, guard, cancellations, clock,
                new ReservationRecoveryPolicy(properties.retryDelay(),
                        properties.preparationCooldown(), properties.resultVerificationDelay()));
    }

    @Bean
    StartReservationUseCase startReservationUseCase(
            ReservationPatientGateway patients,
            ReservableSlotGateway slots,
            AppointmentHoldGateway holds,
            ReservationProcessRepository repository,
            ReservationKafkaChannel messaging,
            ReservationExecutionGuard guard,
            Clock clock,
            AvailabilityProperties properties) {
        return new StartReservationUseCaseImpl(
                patients,
                slots,
                holds,
                repository,
                messaging,
                guard,
                clock.withZone(properties.timeZone()));
    }

    @Bean
    SubmitReservationPhoneUseCase submitReservationPhoneUseCase(
            ReservationProcessRepository repository,
            TechnicalAccessProperties properties,
            Clock clock) {
        return new SubmitReservationPhoneUseCaseImpl(repository, properties.expectedGroup(), clock);
    }

    @Bean
    KafkaPhoneSubmissionAdapter phonePublicationGateway(
            KafkaTemplate<Object, Object> template, ReservationKafkaChannel.PhoneDestination phones,
            JsonMapper json, Clock clock, ReservationProperties properties) {
        return new KafkaPhoneSubmissionAdapter(template, phones, json, clock, properties.phonePublishTimeout());
    }

    @Bean
    DefaultKafkaProducerFactoryCustomizer reservationProducerTimeouts(ReservationProperties properties) {
        long timeout = properties.phonePublishTimeout().toMillis();
        return factory -> {
            factory.updateConfigs(Map.of("max.block.ms", Math.max(1, timeout / 2),
                    "request.timeout.ms", Math.toIntExact(timeout), "delivery.timeout.ms", Math.toIntExact(timeout)));
            factory.setPhysicalCloseTimeout(0);
        };
    }

    /** El listener por defecto puede exponer la clave y el teléfono en logs de errores. */
    @Bean
    ProducerListener<Object, Object> phoneProducerListener() {
        return new ProducerListener<>() {};
    }

    @Bean
    PublishPendingPhonesUseCase publishPendingPhonesUseCase(
            ReservationProcessRepository repository,
            PhonePublicationGateway gateway,
            Clock clock,
            ReservationProperties properties) {
        return new PublishPendingPhonesUseCaseImpl(
                repository,
                gateway,
                clock,
                properties.attempts(),
                properties.retryDelay(),
                properties.preparationCooldown());
    }

    @Bean
    CentralAppointmentGateway centralAppointmentGateway(
            TechnicalAccessProperties properties,
            TechnicalAccessUseCase access,
            ReservationProperties reservations) {
        return new WebClientCentralAppointmentAdapter(centralClient(properties, reservations),
                access, reservations.httpTimeout());
    }

    /** Mismo transporte sin reintentos ni redirecciones; cada adaptador conserva su cliente. */
    private static WebClient centralClient(TechnicalAccessProperties access, ReservationProperties properties) {
        var timeout = properties.httpTimeout();
        return HttpTransport.client(access.centralBaseUrl(), timeout);
    }
}
