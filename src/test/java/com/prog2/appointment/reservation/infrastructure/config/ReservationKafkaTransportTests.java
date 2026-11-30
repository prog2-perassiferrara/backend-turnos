package com.prog2.appointment.reservation.infrastructure.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.prog2.appointment.infrastructure.config.ReservationProperties;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.ports.in.ReceiveReservationActionUseCase;
import com.prog2.appointment.reservation.infrastructure.messaging.KafkaPhoneSubmissionAdapter;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationActionParser;
import com.prog2.appointment.reservation.infrastructure.messaging.ReservationKafkaChannel;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.ProducerListener;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import tools.jackson.databind.json.JsonMapper;

@SpringJUnitConfig(ReservationKafkaTransportTests.Config.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@EmbeddedKafka(topics = {ReservationKafkaTransportTests.ACTIONS, ReservationKafkaTransportTests.PHONES}, partitions = 1,
        bootstrapServersProperty = "test.reservation.kafka.bootstrap-servers")
@TestPropertySource(properties = {
        "spring.kafka.bootstrap-servers=${test.reservation.kafka.bootstrap-servers}",
        "spring.kafka.consumer.group-id=reservations-test-group",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "spring.kafka.consumer.enable-auto-commit=false",
        "spring.kafka.listener.ack-mode=manual_immediate",
        "spring.kafka.producer.acks=all",
        "spring.kafka.producer.retries=0",
        "spring.kafka.producer.properties.enable.idempotence=false",
        "spring.kafka.producer.properties.linger.ms=0",
        "spring.kafka.producer.key-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "spring.kafka.producer.value-serializer=org.apache.kafka.common.serialization.StringSerializer",
        "RESERVATION_KAFKA_ACTIONS_TOPIC=reservation-actions-test"
})
class ReservationKafkaTransportTests {
    static final String ACTIONS = "reservation-actions-test";
    static final String PHONES = "reservation-phones-test";
    private static final String CONSUMER_GROUP = "reservations-test-group";
    private static final String INTEGRATION_GROUP = "reservations-test";
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private final KafkaListenerEndpointRegistry registry;
    private final ReservationKafkaChannel channel;
    private final KafkaPhoneSubmissionAdapter publisher;
    private final KafkaTemplate<Object, Object> template;
    private final ReceiveReservationActionUseCase receive;
    private final String servers;

    ReservationKafkaTransportTests(KafkaListenerEndpointRegistry registry, ReservationKafkaChannel channel,
            KafkaPhoneSubmissionAdapter publisher, KafkaTemplate<Object, Object> template,
            ReceiveReservationActionUseCase receive, @Value("${spring.kafka.bootstrap-servers}") String servers) {
        this.registry = registry;
        this.channel = channel;
        this.publisher = publisher;
        this.template = template;
        this.receive = receive;
        this.servers = servers;
    }

    @Test
    void startsOnDemandAndCommitsReceivedAction() throws Exception {
        var container = registry.getListenerContainer(ReservationKafkaChannel.ID);
        assertNotNull(container);
        assertFalse(container.isRunning());
        channel.requestPreparation();

        var partition = new TopicPartition(ACTIONS, 0);
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            var assigned = container.getAssignedPartitions();
            if (assigned != null && assigned.contains(partition)) break;
            Thread.sleep(50);
        }
        channel.requireReady();

        var configuration = Map.<String, Object>of("bootstrap.servers", servers);
        var occurredAt = Clock.systemUTC().instant();
        try (var producer = new KafkaProducer<>(configuration, new StringSerializer(), new StringSerializer());
                var admin = Admin.create(configuration)) {
            producer.send(new ProducerRecord<>(ACTIONS, "proc-1", """
                    {"eventType":"AdditionalInformationRequested","schemaVersion":1,"eventId":"evt-1",
                     "reservationProcessId":"proc-1","holdId":"hold-1","groupId":"reservations-test",
                     "requiredField":"PHONE_NUMBER","expiresAt":"%s","occurredAt":"%s"}
                    """.formatted(occurredAt.plusSeconds(60), occurredAt))).get(10, TimeUnit.SECONDS);
            boolean acknowledged = false;
            deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!acknowledged && System.nanoTime() < deadline) {
                var offsets = admin.listConsumerGroupOffsets(CONSUMER_GROUP).partitionsToOffsetAndMetadata()
                        .get(5, TimeUnit.SECONDS);
                acknowledged = offsets.containsKey(partition) && offsets.get(partition).offset() == 1;
                if (!acknowledged) Thread.sleep(50);
            }
            assertTrue(acknowledged, "El consumidor debe confirmar la acción recibida");
            verify(receive).receive(any());
        }
    }

    @Test
    void publishesWithProcessKeyWithoutCreatingMissingTopic() throws Exception {
        var now = Clock.systemUTC().instant();
        var phone = new PhoneSubmission(UUID.randomUUID(), UUID.randomUUID(),
                new PhoneSubmission.Event(INTEGRATION_GROUP, "proc-1", "hold-1", "request-1", "1234567", now),
                now.plusSeconds(60), null, null, 0, now, null);
        publisher.publish(phone);

        var configuration = Map.<String, Object>of("bootstrap.servers", servers);
        try (var consumer = new KafkaConsumer<>(configuration, new StringDeserializer(), new StringDeserializer());
                var admin = Admin.create(configuration)) {
            var partition = new TopicPartition(PHONES, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            var records = consumer.poll(TIMEOUT);
            assertFalse(records.isEmpty());
            var record = records.iterator().next();
            assertEquals("proc-1", record.key());
            assertEquals(phone.id().toString(), JsonMapper.builder().build().readTree(record.value())
                    .get("eventId").asText());

            var missingDestination = new ReservationKafkaChannel.PhoneDestination(
                    servers, "reservation-unassigned-test", INTEGRATION_GROUP);
            var missing = new KafkaPhoneSubmissionAdapter(template, missingDestination,
                    JsonMapper.builder().build(), Clock.systemUTC(), TIMEOUT);
            assertThrows(ReservationGatewayException.class, () -> missing.publish(phone));
            assertFalse(admin.listTopics().names().get(5, TimeUnit.SECONDS)
                    .contains(missingDestination.topic()));
        }
    }

    @Configuration
    @ImportAutoConfiguration(KafkaAutoConfiguration.class)
    static class Config {
        @Bean
        DefaultKafkaProducerFactoryCustomizer timeouts(ReservationProperties properties) {
            return new ReservationConfiguration().reservationProducerTimeouts(properties);
        }

        @Bean
        ProducerListener<Object, Object> safeLogging() {
            return new ReservationConfiguration().phoneProducerListener();
        }

        @Bean
        ReservationProperties reservationProperties() {
            return new ReservationProperties(TIMEOUT, TIMEOUT, 3, TIMEOUT, TIMEOUT, TIMEOUT, TIMEOUT);
        }

        @Bean
        ReceiveReservationActionUseCase receive() {
            return mock(ReceiveReservationActionUseCase.class);
        }

        @Bean
        ReservationKafkaChannel.PhoneDestination phoneDestination(
                @Value("${spring.kafka.bootstrap-servers}") String servers) {
            return new ReservationKafkaChannel.PhoneDestination(servers, PHONES, INTEGRATION_GROUP);
        }

        @Bean
        KafkaPhoneSubmissionAdapter publisher(KafkaTemplate<Object, Object> template,
                ReservationKafkaChannel.PhoneDestination destination, ReservationProperties properties) {
            return new ReservationConfiguration().phonePublicationGateway(template, destination,
                    JsonMapper.builder().build(), Clock.systemUTC(), properties);
        }

        @Bean
        ReservationKafkaChannel listener(KafkaListenerEndpointRegistry registry,
                ReceiveReservationActionUseCase receive, ReservationKafkaChannel.PhoneDestination destination,
                ReservationProperties properties) {
            return new ReservationKafkaChannel(registry, receive,
                    new ReservationActionParser(JsonMapper.builder().build(), INTEGRATION_GROUP), properties,
                    destination, ACTIONS);
        }
    }
}
