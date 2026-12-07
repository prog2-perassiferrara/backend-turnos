package com.prog2.appointment.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.prog2.appointment.integration.TestIntegrationSupport;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.ports.in.RecoverReservationProcessesUseCase;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Recorridos completos por HTTP con MySQL y Kafka reales descartables. Catálogo y cátedra son ficticios. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ReservationIntegrationTests.FixedClock.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(60)
class ReservationIntegrationTests {
    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.8").withPassword("fictional-database");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka-native:3.8.0");

    static final ReservationTestSupport PROVIDERS = new ReservationTestSupport();
    static final String PASSWORD = "fictional-reservation-password";

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(ReservationProcessTests.NOW, TestIntegrationSupport.ZONE);
        }
    }

    private final int port;
    private final JsonMapper json;
    private final JdbcTemplate jdbc;
    private final ReservationProcessRepository repository;
    private final RecoverReservationProcessesUseCase recovery;
    private final HttpClient http = HttpClient.newHttpClient();
    private String token;

    ReservationIntegrationTests(@LocalServerPort int port, JsonMapper json, JdbcTemplate jdbc,
            ReservationProcessRepository repository, RecoverReservationProcessesUseCase recovery) {
        this.port = port;
        this.json = json;
        this.jdbc = jdbc;
        this.repository = repository;
        this.recovery = recovery;
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) throws Exception {
        try (var admin = Admin.create(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()))) {
            admin.createTopics(List.of(new NewTopic(ReservationTestSupport.TOPIC, 1, (short) 1),
                    new NewTopic(ReservationTestSupport.PHONE_TOPIC, 1, (short) 1))).all().get(15, TimeUnit.SECONDS);
        }
        PROVIDERS.settings().forEach((key, value) -> registry.add(key, () -> value));
        registry.add("KAFKA_BOOTSTRAP_SERVERS", KAFKA::getBootstrapServers);
        registry.add("KAFKA_CONSUMER_GROUP", () -> ReservationTestSupport.CONSUMER);
        registry.add("RESERVATION_KAFKA_ACTIONS_TOPIC", () -> ReservationTestSupport.TOPIC);
        registry.add("RESERVATION_KAFKA_PHONE_TOPIC", () -> ReservationTestSupport.PHONE_TOPIC);
        registry.add("RESERVATION_OUTBOX_INTERVAL", () -> "100ms");
        registry.add("RESERVATION_RECOVERY_INTERVAL", () -> "500ms");
        registry.add("DB_HOST", MYSQL::getHost);
        registry.add("DB_PORT", MYSQL::getFirstMappedPort);
        registry.add("DB_NAME", MYSQL::getDatabaseName);
        registry.add("DB_USER", MYSQL::getUsername);
        registry.add("DB_PASSWORD", MYSQL::getPassword);
    }

    @BeforeEach
    void prepare() throws Exception {
        PROVIDERS.reset();
        token = account();
    }

    @AfterAll
    static void close() {
        PROVIDERS.close();
    }

    private String account() throws Exception {
        var login = "user_" + UUID.randomUUID().toString().substring(0, 12);
        assertThat(send("POST", "/api/register", Map.of("login", login, "password", PASSWORD, "firstName", "Paciente",
                "lastName", "Ficticio", "email", login + "@example.test"), null).statusCode()).isEqualTo(201);
        var login200 = send("POST", "/api/authenticate", Map.of("username", login, "password", PASSWORD), null);
        return body(login200).path("id_token").asString();
    }

    private HttpResponse<String> send(String method, String path, Object body, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(30)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode body(HttpResponse<String> response) {
        return json.readTree(response.body());
    }

    private HttpResponse<String> start(UUID id, String time) throws Exception {
        return send("POST", "/api/reservation-processes",
                Map.of("requestId", id, "professionalId", 15, "date", "2026-11-02", "startTime", time), token);
    }

    private HttpResponse<String> phone(UUID process, UUID request, String number) throws Exception {
        return send("POST", "/api/reservation-processes/" + process + "/phone",
                Map.of("requestId", request, "phoneNumber", number), token);
    }

    private HttpResponse<String> cancel(UUID process, String bearer) throws Exception {
        return send("POST", "/api/reservation-processes/" + process + "/cancel", null, bearer);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send("GET", path, null, token);
    }

    private void phase(UUID id, ReservationPhase expected) {
        await().atMost(Duration.ofSeconds(20)).untilAsserted(
                () -> assertThat(repository.find(id).orElseThrow().phase()).isEqualTo(expected));
    }

    private void staysWaitingForRequest(UUID id, Duration time) {
        await().during(time).atMost(time.plusSeconds(3)).untilAsserted(() -> assertThat(
                repository.find(id).orElseThrow().phase()).isEqualTo(ReservationPhase.WAITING_FOR_REQUEST));
    }

    private ReservationTestSupport.Hold hold() {
        return PROVIDERS.last.get();
    }

    /** Publica un evento de cátedra con todos los campos que usa cada tipo. */
    private String publish(String type, String eventId, String requestEventId) {
        var event = (tools.jackson.databind.node.ObjectNode) json.readTree(
                ReservationTestSupport.event(hold(), type, eventId));
        event.put("requestEventId", requestEventId).put("reservationId", 8251).put("professionalId", 15)
                .put("date", "2026-11-02").put("startTime", hold().time())
                .put("status", type.equals("AppointmentCancelled") ? "CANCELLED" : "CONFIRMED");
        try (var producer = new KafkaProducer<>(Map.of("bootstrap.servers", KAFKA.getBootstrapServers()),
                new StringSerializer(), new StringSerializer())) {
            producer.send(new ProducerRecord<>(
                    ReservationTestSupport.TOPIC, hold().process(), json.writeValueAsString(event)));
        }
        return eventId;
    }

    /** Inicia una reserva y espera el pedido de teléfono. */
    private UUID waitingForPhone() throws Exception {
        var id = UUID.randomUUID();
        assertThat(start(id, "09:00").statusCode()).isEqualTo(202);
        publish("AdditionalInformationRequested", "request-" + id, null);
        phase(id, ReservationPhase.WAITING_FOR_PHONE);
        return id;
    }

    private UUID confirmed() throws Exception {
        var id = waitingForPhone();
        assertThat(phone(id, UUID.randomUUID(), "1234567").statusCode()).isEqualTo(202);
        phase(id, ReservationPhase.WAITING_FOR_RESULT);
        publish("AppointmentConfirmed", "confirmed-" + id, "request-" + id);
        phase(id, ReservationPhase.CONFIRMED);
        return id;
    }

    private List<JsonNode> publishedPhones() {
        try (var consumer = new KafkaConsumer<>(Map.<String, Object>of(
                "bootstrap.servers", KAFKA.getBootstrapServers()), new StringDeserializer(), new StringDeserializer())) {
            var partition = new TopicPartition(ReservationTestSupport.PHONE_TOPIC, 0);
            consumer.assign(List.of(partition));
            consumer.seekToBeginning(List.of(partition));
            var messages = new java.util.ArrayList<JsonNode>();
            while (consumer.position(partition) < consumer.endOffsets(List.of(partition)).get(partition)) {
                consumer.poll(Duration.ofSeconds(1)).forEach(message -> {
                    assertThat(json.readTree(message.value()).path("reservationProcessId").asString())
                            .isEqualTo(message.key());
                    messages.add(json.readTree(message.value()));
                });
            }
            return messages;
        }
    }

    private List<JsonNode> phonesOf(String centralProcess) {
        return publishedPhones().stream()
                .filter(message -> message.path("reservationProcessId").asString().equals(centralProcess)).toList();
    }

    private int count(String sql, Object... arguments) {
        return jdbc.queryForObject(sql, Integer.class, arguments);
    }

    /** Simula que el proceso quedó quieto y que su plazo ya pasó. */
    private void makeOverdue(UUID id) {
        jdbc.update("UPDATE reservation_process SET updated_at = updated_at - INTERVAL 1 HOUR,"
                + " expires_at = expires_at - INTERVAL 1 HOUR WHERE id = ?", id.toString());
    }

    @Test
    void completesAReservationThroughRestAndKafka() throws Exception {
        var id = waitingForPhone();
        assertThat(body(get("/api/reservation-processes/" + id)).path("canSubmitPhone").asBoolean()).isTrue();
        var request = UUID.randomUUID();
        assertThat(phone(id, request, "+54 261 555-1234").statusCode()).isEqualTo(202);
        assertThat(phone(id, request, "+542615551234").statusCode()).isEqualTo(200);
        phase(id, ReservationPhase.WAITING_FOR_RESULT);
        var message = phonesOf(hold().process()).getFirst();
        assertThat(message.path("eventId").asString()).isEqualTo(request.toString());
        assertThat(message.path("eventType").asString()).isEqualTo("AdditionalInformationSubmitted");
        assertThat(message.path("groupId").asString()).isEqualTo(ReservationTestSupport.GROUP);
        assertThat(message.path("holdId").asString()).isEqualTo(hold().id());
        assertThat(message.path("requestEventId").asString()).isEqualTo("request-" + id);
        assertThat(message.path("information").path("phoneNumber").asString()).isEqualTo("+542615551234");
        assertThat(message.path("schemaVersion").asInt()).isEqualTo(1);
        publish("AppointmentConfirmed", "confirmed-" + id, "request-" + id);
        phase(id, ReservationPhase.CONFIRMED);
        assertThat(phonesOf(hold().process())).hasSize(1);
        var own = body(get("/api/reservations"));
        assertThat(own.path("pending").isNull()).isTrue();
        assertThat(own.path("history").path("content").get(0).path("professionalFirstName").asString())
                .isEqualTo("Ana");
    }

    @Test
    void theHttpContractKeepsItsFieldsAndHidesCentralIdentifiers() throws Exception {
        var response = start(UUID.randomUUID(), "09:00");
        assertThat(response.headers().firstValue("Cache-Control").orElseThrow()).contains("no-store");
        assertThat(body(response).propertyNames()).containsExactlyInAnyOrder("processId", "professionalId", "date",
                "startTime", "state", "expiresAt", "reasonCode", "phoneRequestId", "requiredField", "canSubmitPhone",
                "warningCode", "professionalFirstName", "professionalLastName", "cancellation");
        assertThat(response.body()).doesNotContain(hold().id(), hold().process(), PROVIDERS.token);
    }

    @Test
    void repeatingTheStartReturnsTheSameProcessWithoutAnotherPost() throws Exception {
        var id = UUID.randomUUID();
        assertThat(start(id, "09:00").statusCode()).isEqualTo(202);
        assertThat(start(id, "09:00:00").statusCode()).isEqualTo(200);
        assertThat(start(id, "09:30").statusCode()).isEqualTo(409);
        var other = start(UUID.randomUUID(), "09:30");
        assertThat(other.statusCode()).isEqualTo(409);
        assertThat(body(other).path("code").asString()).isEqualTo("ACTIVE_RESERVATION_PROCESS");
        assertThat(body(other).path("processId").asString()).isEqualTo(id.toString());
        assertThat(PROVIDERS.creates).hasValue(1);
        assertThat(PROVIDERS.confirmations).hasValue(1);
    }

    @Test
    void simultaneousStartsOfOneUserCreateOnlyOneHold() throws Exception {
        var first = CompletableFuture.supplyAsync(() -> startStatus(UUID.randomUUID(), "09:00"));
        var second = CompletableFuture.supplyAsync(() -> startStatus(UUID.randomUUID(), "09:30"));
        assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(202, 409);
        assertThat(PROVIDERS.creates).hasValue(1);
    }

    private int startStatus(UUID id, String time) {
        try {
            return start(id, time).statusCode();
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void theDatabaseAllowsOnePendingProcessPerUser() throws Exception {
        var id = UUID.randomUUID();
        start(id, "09:00");
        var saved = repository.find(id).orElseThrow();
        var another = saved.toBuilder().id(UUID.randomUUID()).hold(null).phase(ReservationPhase.HOLD_PENDING).build();
        assertThatThrownBy(() -> repository.create(saved)).isInstanceOf(ReservationConflictException.class);
        assertThatThrownBy(() -> repository.create(another)).isInstanceOf(ReservationConflictException.class);
        repository.update(id, process -> process.toBuilder()
                .phase(ReservationPhase.FAILED).closedAt(ReservationProcessTests.NOW).build());
        repository.create(another);
        assertThat(repository.findPending(saved.patient().ownerId()).map(ReservationProcess::id))
                .contains(another.id());
    }

    @Test
    void aConcurrentWriteIsDetectedByTheVersion() throws Exception {
        var id = UUID.randomUUID();
        start(id, "09:00");
        assertThatThrownBy(() -> repository.update(id, process -> {
            CompletableFuture.runAsync(() -> repository.update(id,
                    current -> current.toBuilder().phase(ReservationPhase.WAITING_FOR_PHONE).build())).join();
            return process.toBuilder().phase(ReservationPhase.FAILED).build();
        })).isInstanceOf(ReservationConflictException.class);
        assertThat(repository.find(id).orElseThrow().phase()).isEqualTo(ReservationPhase.WAITING_FOR_PHONE);
    }

    @Test
    void invalidOrAnonymousRequestsAreRejectedBeforeCallingCentral() throws Exception {
        assertThat(send("POST", "/api/reservation-processes", Map.of(), token).statusCode()).isEqualTo(400);
        assertThat(send("POST", "/api/reservation-processes", Map.of(), null).statusCode()).isEqualTo(401);
        assertThat(get("/api/reservation-processes/not-a-uuid").statusCode()).isEqualTo(400);
        var past = send("POST", "/api/reservation-processes", Map.of("requestId", UUID.randomUUID(),
                "professionalId", 15, "date", "2026-11-01", "startTime", "09:00"), token);
        assertThat(body(past).path("code").asString()).isEqualTo("INVALID_RESERVATION_SELECTION");
        assertThat(PROVIDERS.creates).hasValue(0);
    }

    @Test
    void aLostHoldResponseLetsTheUserTryAgainWhenTheSlotIsFree() throws Exception {
        PROVIDERS.dropCreation.set(true);
        var id = UUID.randomUUID();
        var response = start(id, "09:00");
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(body(response).path("code").asString()).isEqualTo("HOLD_CREATION_UNCERTAIN");
        assertThat(repository.find(id).orElseThrow().phase()).isEqualTo(ReservationPhase.FAILED);
        assertThat(PROVIDERS.creates).hasValue(1);
        PROVIDERS.dropCreation.set(false);
        // El hold perdido sigue ocupando la hora: no se pide otro hasta que cátedra lo libere.
        assertThat(start(UUID.randomUUID(), "09:00").statusCode()).isEqualTo(409);
        assertThat(PROVIDERS.creates).hasValue(1);
        PROVIDERS.releaseHolds();
        assertThat(start(UUID.randomUUID(), "09:00").statusCode()).isEqualTo(202);
    }

    @Test
    void aLostConfirmationResponseIsResolvedByThePhoneRequest() throws Exception {
        PROVIDERS.confirmationStatus.set(503);
        var id = UUID.randomUUID();
        assertThat(start(id, "09:00").statusCode()).isEqualTo(503);
        assertThat(repository.find(id).orElseThrow().phase()).isEqualTo(ReservationPhase.HELD);
        publish("AdditionalInformationRequested", "request-" + id, null);
        phase(id, ReservationPhase.WAITING_FOR_PHONE);
        assertThat(PROVIDERS.confirmations).hasValue(1);
    }

    @Test
    void aPhoneRequestThatArrivesBeforeTheRestResponseIsKept() throws Exception {
        var id = UUID.randomUUID();
        PROVIDERS.beforeConfirm.set(_ -> {
            publish("AdditionalInformationRequested", "request-" + id, null);
            phase(id, ReservationPhase.WAITING_FOR_PHONE);
        });
        assertThat(body(start(id, "09:00")).path("state").asString()).isEqualTo("WAITING_FOR_PHONE");
    }

    @Test
    void aRejectedPhoneCanBeCorrectedWithAnotherSubmission() throws Exception {
        var id = waitingForPhone();
        phone(id, UUID.randomUUID(), "1234567");
        phase(id, ReservationPhase.WAITING_FOR_RESULT);
        assertThat(body(phone(id, UUID.randomUUID(), "7654321")).path("code").asString())
                .isEqualTo("PHONE_SUBMISSION_ACTIVE");
        publish("AdditionalInformationRejected", "rejected-" + id, "request-" + id);
        phase(id, ReservationPhase.WAITING_FOR_PHONE);
        var correction = UUID.randomUUID();
        assertThat(phone(id, correction, "7654321").statusCode()).isEqualTo(202);
        phase(id, ReservationPhase.WAITING_FOR_RESULT);
        assertThat(phonesOf(hold().process())).extracting(value -> value.path("eventId").asString())
                .hasSize(2).last().isEqualTo(correction.toString());
        assertThat(body(get("/api/reservation-processes/" + id)).path("phoneRequestId").asString())
                .isEqualTo(correction.toString());
    }

    @Test
    void duplicatedEventsAreAppliedOnlyOnce() throws Exception {
        var id = waitingForPhone();
        var eventId = publish("AdditionalInformationRejected", "rejected-" + id, "request-" + id);
        await().until(() -> count("SELECT COUNT(*) FROM reservation_processed_event WHERE event_id=?", eventId) == 1);
        phone(id, UUID.randomUUID(), "1234567");
        phase(id, ReservationPhase.WAITING_FOR_RESULT);
        publish("AdditionalInformationRejected", eventId, "request-" + id);
        publish("AppointmentConfirmed", "confirmed-" + id, "request-" + id);
        phase(id, ReservationPhase.CONFIRMED);
        assertThat(count("SELECT COUNT(*) FROM reservation_processed_event WHERE event_id=?", eventId)).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"AppointmentProcessExpired,EXPIRED", "AppointmentProcessInvalid,FAILED"})
    void aFailedResultClosesTheProcessAndReleasesTheUser(String type, ReservationPhase expected) throws Exception {
        var id = waitingForPhone();
        publish(type, type + id, "request-" + id);
        phase(id, expected);
        publish("AppointmentConfirmed", "late-" + id, "request-" + id);
        await().until(() -> count("SELECT COUNT(*) FROM reservation_processed_event WHERE event_id=?", "late-" + id) == 1);
        assertThat(repository.find(id).orElseThrow().phase()).isEqualTo(expected);
        assertThat(start(UUID.randomUUID(), "10:00").statusCode()).isEqualTo(202);
    }

    @Test
    void anEventThatCannotBeSavedIsDeliveredAgain() throws Exception {
        var id = UUID.randomUUID();
        start(id, "09:00");
        jdbc.execute("RENAME TABLE reservation_processed_event TO unavailable_event");
        try {
            publish("AdditionalInformationRequested", "request-" + id, null);
            staysWaitingForRequest(id, Duration.ofSeconds(5));
        } finally {
            jdbc.execute("RENAME TABLE unavailable_event TO reservation_processed_event");
        }
        phase(id, ReservationPhase.WAITING_FOR_PHONE);
    }

    @Test
    void theEventAndTheProcessAreSavedTogetherOrNotAtAll() throws Exception {
        var id = UUID.randomUUID();
        start(id, "09:00");
        // El proceso se puede actualizar, pero el eventId no se puede registrar.
        jdbc.execute("ALTER TABLE reservation_processed_event ADD CONSTRAINT rejected_event CHECK (event_id <> 'request-"
                + id + "')");
        try {
            publish("AdditionalInformationRequested", "request-" + id, null);
            staysWaitingForRequest(id, Duration.ofSeconds(2));
        } finally {
            jdbc.execute("ALTER TABLE reservation_processed_event DROP CHECK rejected_event");
        }
        phase(id, ReservationPhase.WAITING_FOR_PHONE);
    }

    @Test
    void thePhoneAndTheProcessAreSavedTogetherOrNotAtAll() throws Exception {
        var id = waitingForPhone();
        var request = UUID.randomUUID();
        // El teléfono se puede guardar, pero el proceso no puede avanzar.
        jdbc.execute("ALTER TABLE reservation_process ADD CONSTRAINT rejected_phase CHECK (id <> '" + id
                + "' OR phase <> 'PHONE_QUEUED')");
        try {
            assertThat(phone(id, request, "1234567").statusCode()).isEqualTo(503);
            assertThat(count("SELECT COUNT(*) FROM reservation_phone_submission WHERE process_id=?", id.toString()))
                    .isZero();
        } finally {
            jdbc.execute("ALTER TABLE reservation_process DROP CHECK rejected_phase");
        }
        assertThat(phone(id, request, "1234567").statusCode()).isEqualTo(202);
    }

    @Test
    void theOwnerCancelsAConfirmedReservation() throws Exception {
        var id = confirmed();
        assertThat(cancel(id, account()).statusCode()).isEqualTo(404);
        assertThat(PROVIDERS.cancellations).hasValue(0);
        assertThat(body(cancel(id, token)).path("state").asString()).isEqualTo("CANCELLED");
        assertThat(cancel(id, token).statusCode()).isEqualTo(200);
        assertThat(PROVIDERS.cancellations).hasValue(1);
    }

    @Test
    void anUncertainCancellationIsCompletedByTheEvent() throws Exception {
        var id = confirmed();
        PROVIDERS.cancellationOverride.set(exchange -> TestIntegrationSupport.respond(exchange, 503, "{}"));
        var response = cancel(id, token);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(body(response).path("code").asString()).isEqualTo("CANCELLATION_UNCERTAIN");
        assertThat(repository.find(id).orElseThrow().phase()).isEqualTo(ReservationPhase.CONFIRMED);
        publish("AppointmentCancelled", "cancelled-" + id, "request-" + id);
        phase(id, ReservationPhase.CANCELLED);
    }

    @Test
    void aPendingReservationCannotBeCancelled() throws Exception {
        assertThat(body(cancel(waitingForPhone(), token)).path("code").asString())
                .isEqualTo("CANCELLATION_NOT_ALLOWED");
    }

    @Test
    void anotherUserCannotSeeOrChangeTheProcess() throws Exception {
        var id = waitingForPhone();
        token = account();
        assertThat(get("/api/reservation-processes/" + id).statusCode()).isEqualTo(404);
        assertThat(phone(id, UUID.randomUUID(), "1234567").statusCode()).isEqualTo(404);
        var foreign = start(id, "09:00");
        assertThat(foreign.statusCode()).isEqualTo(409);
        assertThat(body(foreign).has("processId")).isFalse();
        var own = body(get("/api/reservations?ownerId=1"));
        assertThat(own.path("pending").isNull()).isTrue();
        assertThat(own.path("history").path("totalElements").asInt()).isZero();
    }

    @Test
    void anOverdueProcessExpiresWithoutCompletingTheInformation() throws Exception {
        var id = waitingForPhone();
        makeOverdue(id);
        recovery.recoverPending();
        phase(id, ReservationPhase.EXPIRED);
    }

    @Test
    void recoveryRestoresAConfirmationWhoseEventWasLost() throws Exception {
        var id = waitingForPhone();
        phone(id, UUID.randomUUID(), "1234567");
        phase(id, ReservationPhase.WAITING_FOR_RESULT);
        var row = Map.of("reservationId", 8251, "reservationProcessId", hold().process(), "externalPatientId",
                hold().patient(), "professionalId", 15, "appointmentDate", "2026-11-02", "startTime", "09:00:00",
                "status", "CONFIRMED");
        PROVIDERS.appointmentsOverride.set(exchange ->
                TestIntegrationSupport.respond(exchange, 200, json.writeValueAsString(List.of(row))));
        makeOverdue(id);
        recovery.recoverPending();
        phase(id, ReservationPhase.CONFIRMED);
        assertThat(PROVIDERS.confirmations).hasValue(1);
    }

    @Test
    void recoveryClosesAnIntentionThatNeverGotItsHold() throws Exception {
        var id = UUID.randomUUID();
        start(id, "09:00");
        jdbc.update("UPDATE reservation_process SET phase='HOLD_PENDING', hold_id=NULL, central_process_id=NULL,"
                + " expires_at=NULL, updated_at=updated_at - INTERVAL 1 HOUR WHERE id=?", id.toString());
        recovery.recoverPending();
        phase(id, ReservationPhase.FAILED);
        assertThat(repository.find(id).orElseThrow().reasonCode())
                .isEqualTo(ReservationFailure.HOLD_CREATION_UNCERTAIN.name());
        assertThat(PROVIDERS.creates).hasValue(1);
    }

    @Test
    void theHistoryIsPagedAndKeepsThePendingSeparate() throws Exception {
        for (var time : List.of("09:00", "09:30", "10:00")) {
            var id = UUID.randomUUID();
            start(id, time);
            repository.update(id, process -> process.fail(ReservationFailure.HOLD_EXPIRED, ReservationProcessTests.NOW)
                    .toBuilder().phase(ReservationPhase.EXPIRED).closedAt(ReservationProcessTests.NOW).build());
        }
        var pending = UUID.randomUUID();
        start(pending, "10:30");
        var page = body(get("/api/reservations?page=1&size=2"));
        assertThat(page.path("pending").path("processId").asString()).isEqualTo(pending.toString());
        assertThat(page.path("history").path("content").size()).isEqualTo(1);
        assertThat(page.path("history").path("content").get(0).path("startTime").asString()).isEqualTo("09:00:00");
        assertThat(page.path("history").path("totalElements").asInt()).isEqualTo(3);
        assertThat(page.path("history").path("totalPages").asInt()).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=x", "page=2147483647&size=100"})
    void invalidPagesAreRejected(String query) throws Exception {
        assertThat(body(get("/api/reservations?" + query)).path("code").asString())
                .isEqualTo("INVALID_RESERVATION_PAGE");
    }

    @Test
    void aDatabaseFailureIsInformedAsUnavailable() throws Exception {
        jdbc.execute("RENAME TABLE reservation_process TO unavailable_process");
        try {
            var response = get("/api/reservations");
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(body(response).path("code").asString()).isEqualTo("STORAGE_UNAVAILABLE");
        } finally {
            jdbc.execute("RENAME TABLE unavailable_process TO reservation_process");
        }
    }
}
