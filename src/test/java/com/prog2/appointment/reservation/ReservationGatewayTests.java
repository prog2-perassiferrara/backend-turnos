package com.prog2.appointment.reservation;

import static com.prog2.appointment.reservation.ReservationProcessTests.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.integration.TestIntegrationSupport;
import com.prog2.appointment.integration.domain.model.IntegrationConfiguration;
import com.prog2.appointment.integration.domain.model.TechnicalAccess;
import com.prog2.appointment.integration.domain.model.TechnicalToken;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.HoldDetails;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientAppointmentHoldAdapter;
import com.prog2.appointment.reservation.infrastructure.client.adapter.WebClientCentralAppointmentAdapter;
import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Clientes REST contra un servidor ficticio: contrato, rechazos e incertidumbre, siempre con un solo intento. */
@Timeout(15)
class ReservationGatewayTests {
    private final ReservationTestSupport providers = new ReservationTestSupport(() -> "fictional:9092");
    private final TechnicalAccessUseCase access = mock();
    private WebClientAppointmentHoldAdapter holds;
    private WebClientCentralAppointmentAdapter central;

    @BeforeEach
    void setup() {
        when(access.getAccess()).thenReturn(new TechnicalAccess(new TechnicalToken(providers.token, null),
                new IntegrationConfiguration(ReservationTestSupport.GROUP, "fictional:9092", "consumer",
                        "actions", "phone")));
        var timeout = Duration.ofMillis(500);
        var client = HttpTransport.client(URI.create(providers.settings().get("CATEDRA_BASE_URL")), timeout);
        holds = new WebClientAppointmentHoldAdapter(client, access, timeout);
        central = new WebClientCentralAppointmentAdapter(client, access, timeout);
    }

    @AfterEach
    void close() {
        providers.close();
    }

    private static void fails(ReservationFailure expected, boolean definitive, Executable call) {
        var failure = assertThrows(ReservationGatewayException.class, call);
        assertThat(failure.failure()).isEqualTo(expected);
        assertThat(failure.definitive()).isEqualTo(definitive);
        assertThat(failure.getCause()).isNull();
    }

    private void createReplies(int status, String body) {
        providers.createOverride.set(exchange -> TestIntegrationSupport.respond(exchange, status, body));
    }

    @Test
    void createsAndConfirmsWithTheSameStablePatient() {
        var process = creating();
        var hold = holds.create(process);
        holds.confirm(process.acceptHold(hold));
        assertThat(providers.creates).hasValue(1);
        assertThat(providers.confirmations).hasValue(1);
        assertThat(providers.submittedPatient).hasValue("user-42");
        assertThat(providers.submittedFirstName).hasValue("Paciente");
    }

    @ParameterizedTest
    @CsvSource({
        "400,INVALID_SLOT,INVALID_RESERVATION_SELECTION,true",
        "404,PROFESSIONAL_NOT_FOUND,INVALID_RESERVATION_SELECTION,true",
        "409,SLOT_ALREADY_HELD,SLOT_NOT_AVAILABLE,true",
        "403,STUDENT_INTEGRATION_NOT_FOUND,TECHNICAL_INTEGRATION_UNAVAILABLE,true",
        "500,SLOT_ALREADY_HELD,HOLD_CREATION_UNCERTAIN,false",
        "503,,HOLD_CREATION_UNCERTAIN,false"
    })
    void classifiesTheHoldRejections(int status, String code, ReservationFailure expected, boolean definitive) {
        createReplies(status, code == null ? "not-json" : "{\"code\":\"" + code + "\"}");
        fails(expected, definitive, () -> holds.create(creating()));
        assertThat(providers.creates).hasValue(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"status\":\"HELD\"}", "not-json", ""})
    void anUnreadableHoldResponseIsUncertain(String body) {
        createReplies(201, body);
        fails(ReservationFailure.HOLD_CREATION_UNCERTAIN, false, () -> holds.create(creating()));
    }

    @Test
    void aTimeoutDoesNotProveThatTheHoldFailed() {
        providers.createOverride.set(_ -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        fails(ReservationFailure.HOLD_CREATION_UNCERTAIN, false, () -> holds.create(creating()));
        assertThat(providers.creates).hasValue(1);
    }

    @Test
    void confirmationFailuresDistinguishRejectionFromUncertainty() {
        var process = creating();
        var held = process.acceptHold(holds.create(process));
        providers.confirmationStatus.set(404);
        fails(ReservationFailure.CONFIRMATION_REJECTED, true, () -> holds.confirm(held));
        providers.confirmationStatus.set(503);
        fails(ReservationFailure.CONFIRMATION_UNCERTAIN, false, () -> holds.confirm(held));
    }

    @Test
    void aConfirmationOfAnotherProcessIsUncertain() {
        var process = creating();
        var hold = holds.create(process);
        var other = process.acceptHold(new HoldDetails(hold.holdId(), "other", hold.expiresAt()));
        fails(ReservationFailure.CONFIRMATION_UNCERTAIN, false, () -> holds.confirm(other));
    }

    @Test
    void a401DiscardsOnlyTheTokenThatFailed() {
        createReplies(401, "{}");
        fails(ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE, true, () -> holds.create(creating()));
        verify(access).rejectAccess(providers.token);
    }

    @Test
    void withoutTechnicalAccessNothingIsSent() {
        doThrow(new IllegalStateException()).when(access).getAccess();
        fails(ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE, false, () -> holds.create(creating()));
        assertThat(providers.creates).hasValue(0);
    }

    private static String row(String process) {
        return """
            {"reservationId":8251,"reservationProcessId":"%s","externalPatientId":"user-42","professionalId":15,
             "appointmentDate":"2026-11-02","startTime":"09:00:00","status":"CONFIRMED","patientPhone":"ignored"}
            """.formatted(process);
    }

    private void listReplies(int status, String body) {
        providers.appointmentsOverride.set(exchange -> TestIntegrationSupport.respond(exchange, status, body));
    }

    @Test
    void findsTheReservationOfTheProcessAmongThoseOfThePatient() {
        listReplies(200, "[" + row("other") + "," + row(HOLD.centralProcessId()) + "]");
        assertThat(central.find(held()).orElseThrow().state()).isEqualTo(CentralAppointmentState.CONFIRMED);
        assertThat(providers.appointmentFilters.get()).containsEntry("externalPatientId", "user-42")
                .doesNotContainKeys("from", "to");
        listReplies(200, "[" + row("other") + "]");
        assertThat(central.find(held())).isEmpty();
    }

    @Test
    void anUnreadOrInvalidListIsNeverTreatedAsAbsence() {
        var fullPage = "[" + String.join(",", Collections.nCopies(100, row("other"))) + "]";
        for (var body : new String[] {fullPage, "not-json", "[{\"reservationProcessId\":\"process-fictional\"}]"}) {
            listReplies(200, body);
            fails(ReservationFailure.APPOINTMENT_STATUS_UNAVAILABLE, false, () -> central.find(held()));
        }
        listReplies(500, "{}");
        fails(ReservationFailure.APPOINTMENT_STATUS_UNAVAILABLE, false, () -> central.find(held()));
    }

    @Test
    void cancelsTheCentralProcess() {
        central.cancel(confirmed());
        assertThat(providers.cancellationPath)
                .hasValue("/api/appointments/" + HOLD.centralProcessId() + "/cancel");
    }

    @ParameterizedTest
    @CsvSource({
        "409,{},CANCELLATION_REJECTED,true",
        "404,{},CANCELLATION_REJECTED,true",
        "503,{},CANCELLATION_UNCERTAIN,false",
        "200,{},CANCELLATION_UNCERTAIN,false",
        "200,not-json,CANCELLATION_UNCERTAIN,false"
    })
    void classifiesTheCancellationFailures(int status, String body, ReservationFailure expected, boolean definitive) {
        providers.cancellationOverride.set(exchange -> TestIntegrationSupport.respond(exchange, status, body));
        fails(expected, definitive, () -> central.cancel(confirmed()));
        assertThat(providers.cancellations).hasValue(1);
    }
}
