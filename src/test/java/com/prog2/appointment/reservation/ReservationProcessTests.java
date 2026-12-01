package com.prog2.appointment.reservation;

import static com.prog2.appointment.reservation.domain.enums.ReservationPhase.*;
import static org.assertj.core.api.Assertions.assertThat;

import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.enums.ReservationActionType;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.model.CentralAppointment;
import com.prog2.appointment.reservation.domain.model.HoldDetails;
import com.prog2.appointment.reservation.domain.model.ReservationAction;
import com.prog2.appointment.reservation.domain.model.ReservationPatient;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.domain.model.StartReservationRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** Transiciones del proceso, sin base ni transporte. */
class ReservationProcessTests {
    static final Instant NOW = Instant.parse("2026-11-02T11:00:00Z");
    static final HoldDetails HOLD =
            new HoldDetails("hold-fictional", "process-fictional", NOW.plusSeconds(300));
    static final ReservationSelection SLOT =
            new ReservationSelection(15, LocalDate.of(2026, 11, 2), LocalTime.of(9, 0));

    static ReservationProcess creating() {
        return ReservationProcess.begin(new StartReservationRequest(UUID.randomUUID(), SLOT),
                new ReservationPatient(42, "Paciente", "Ficticio"), null);
    }

    static ReservationProcess held() {
        return creating().acceptHold(HOLD);
    }

    static ReservationProcess waitingForPhone() {
        return held().acceptConfirmation().apply(action(ReservationActionType.PHONE_REQUESTED), NOW);
    }

    static ReservationProcess confirmed() {
        return waitingForPhone().queuePhone().apply(action(ReservationActionType.CONFIRMED), NOW);
    }

    static ReservationAction action(ReservationActionType type) {
        boolean result = type == ReservationActionType.CONFIRMED || type == ReservationActionType.CANCELLED;
        var eventId = type == ReservationActionType.PHONE_REQUESTED ? "request-1" : "event-" + type;
        return new ReservationAction(type, new ReservationAction.Correlation(
                eventId, HOLD.centralProcessId(), HOLD.holdId(), "request-1"),
                HOLD.expiresAt(), result ? 8251L : null, result ? SLOT : null);
    }

    static CentralAppointment evidence(ReservationProcess process, CentralAppointmentState state) {
        return new CentralAppointment(HOLD.centralProcessId(), process.patient().externalPatientId(),
                process.selection(), 8251, state);
    }

    @Test
    void theNormalPathEndsConfirmed() {
        var process = creating();
        assertThat(process.phase()).isEqualTo(HOLD_PENDING);
        process = process.acceptHold(HOLD);
        assertThat(process.phase()).isEqualTo(HELD);
        process = process.acceptConfirmation();
        assertThat(process.phase()).isEqualTo(WAITING_FOR_REQUEST);
        process = process.apply(action(ReservationActionType.PHONE_REQUESTED), NOW);
        assertThat(process.canSubmitPhone(NOW)).isTrue();
        assertThat(process.requestEventId()).isEqualTo("request-1");
        process = process.queuePhone().phonePublished();
        assertThat(process.phase()).isEqualTo(WAITING_FOR_RESULT);
        process = process.apply(action(ReservationActionType.CONFIRMED), NOW);
        assertThat(process.phase()).isEqualTo(CONFIRMED);
        assertThat(process.reservationId()).isEqualTo(8251);
        assertThat(process.closedAt()).isEqualTo(NOW);
        assertThat(process.toString()).doesNotContain("Paciente");
    }

    @Test
    void theSameRequestOfTheSameUserMatches() {
        var process = creating();
        var same = new StartReservationRequest(process.id(),
                new ReservationSelection(15, SLOT.date(), LocalTime.parse("09:00:00")));
        assertThat(process.matches(42, same)).isTrue();
        assertThat(process.matches(43, same)).isFalse();
        assertThat(process.matches(42, new StartReservationRequest(process.id(),
                new ReservationSelection(15, SLOT.date(), LocalTime.of(9, 30))))).isFalse();
    }

    @Test
    void aPhoneRequestThatArrivesBeforeTheRestResponseIsKept() {
        var process = held().apply(action(ReservationActionType.PHONE_REQUESTED), NOW);
        assertThat(process.phase()).isEqualTo(WAITING_FOR_PHONE);
        assertThat(process.acceptConfirmation()).isSameAs(process);
    }

    @ParameterizedTest
    @CsvSource({"SLOT_NOT_AVAILABLE,FAILED", "HOLD_CREATION_UNCERTAIN,FAILED", "HOLD_EXPIRED,EXPIRED"})
    void aFailureClosesAProcessThatHasNotAskedForThePhone(ReservationFailure failure, ReservationPhase phase) {
        assertThat(creating().fail(failure, NOW).phase()).isEqualTo(phase);
        assertThat(held().fail(failure, NOW).phase()).isEqualTo(phase);
        assertThat(waitingForPhone().fail(failure, NOW).phase()).isEqualTo(WAITING_FOR_PHONE);
    }

    @Test
    void aRejectedPhoneCanBeCorrectedUntilTheHoldExpires() {
        var rejected = waitingForPhone().queuePhone().phonePublished()
                .apply(action(ReservationActionType.PHONE_REJECTED), NOW);
        assertThat(rejected.reasonCode()).isEqualTo("PHONE_REJECTED");
        assertThat(rejected.canSubmitPhone(NOW)).isTrue();
        assertThat(rejected.canSubmitPhone(HOLD.expiresAt())).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"EXPIRED,EXPIRED", "INVALID,FAILED", "CONFIRMED,CONFIRMED", "CANCELLED,CANCELLED"})
    void aResultClosesThePendingProcess(ReservationActionType type, ReservationPhase phase) {
        assertThat(waitingForPhone().queuePhone().apply(action(type), NOW).phase()).isEqualTo(phase);
    }

    @ParameterizedTest
    @EnumSource(value = ReservationActionType.class, names = "CANCELLED", mode = EnumSource.Mode.EXCLUDE)
    void aLateEventNeverReopensAConfirmedReservation(ReservationActionType type) {
        var process = confirmed();
        assertThat(process.apply(action(type), NOW)).isSameAs(process);
    }

    @ParameterizedTest
    @EnumSource(ReservationActionType.class)
    void aLateEventNeverReopensAnExpiredProcess(ReservationActionType type) {
        var process = waitingForPhone().apply(action(ReservationActionType.EXPIRED), NOW);
        assertThat(process.apply(action(type), NOW)).isSameAs(process);
    }

    @Test
    void eventsWithAnotherCorrelationAreIgnored() {
        var process = waitingForPhone();
        var otherHold = new ReservationAction(ReservationActionType.EXPIRED,
                new ReservationAction.Correlation("e", HOLD.centralProcessId(), "other", "request-1"), null, null, null);
        var otherRequest = new ReservationAction(ReservationActionType.EXPIRED,
                new ReservationAction.Correlation("e", HOLD.centralProcessId(), HOLD.holdId(), "other"), null, null, null);
        var otherSlot = new ReservationAction(ReservationActionType.CONFIRMED,
                new ReservationAction.Correlation("e", HOLD.centralProcessId(), HOLD.holdId(), "request-1"), null, 8251L,
                new ReservationSelection(99, SLOT.date(), SLOT.startTime()));
        assertThat(process.apply(otherHold, NOW)).isSameAs(process);
        assertThat(process.apply(otherRequest, NOW)).isSameAs(process);
        assertThat(process.apply(otherSlot, NOW)).isSameAs(process);
    }

    @Test
    void onlyTheCancellationOfTheSameReservationClosesAConfirmedOne() {
        var process = confirmed();
        assertThat(process.apply(action(ReservationActionType.CANCELLED), NOW).phase()).isEqualTo(CANCELLED);
        var other = new ReservationAction(ReservationActionType.CANCELLED,
                action(ReservationActionType.CANCELLED).correlation(), null, 1L, SLOT);
        assertThat(process.apply(other, NOW)).isSameAs(process);
    }

    @ParameterizedTest
    @CsvSource({"PHONE_PENDING,WAITING_FOR_REQUEST", "CONFIRMED,CONFIRMED", "CANCELLED,CANCELLED", "FAILED,FAILED"})
    void restEvidenceResolvesALostConfirmationResponse(CentralAppointmentState state, ReservationPhase phase) {
        assertThat(held().reconcile(evidence(held(), state), NOW).phase()).isEqualTo(phase);
    }

    @Test
    void aFailureInformedByRestAfterTheDeadlineIsAnExpiration() {
        var process = waitingForPhone();
        var failed = evidence(process, CentralAppointmentState.FAILED);
        assertThat(process.reconcile(failed, HOLD.expiresAt().minusNanos(1)).reasonCode())
                .isEqualTo("CENTRAL_PROCESS_FAILED");
        var expired = process.reconcile(failed, HOLD.expiresAt());
        assertThat(expired.phase()).isEqualTo(EXPIRED);
        assertThat(expired.reasonCode()).isEqualTo("HOLD_EXPIRED");
    }

    @Test
    void restEvidenceDoesNotRevertAClosedProcessOrApplyToAnotherOne() {
        var process = confirmed();
        assertThat(process.reconcile(evidence(process, CentralAppointmentState.FAILED), NOW)).isSameAs(process);
        var foreign = new CentralAppointment(
                HOLD.centralProcessId(), "user-99", SLOT, 8251, CentralAppointmentState.CONFIRMED);
        var pending = held();
        assertThat(pending.reconcile(foreign, NOW)).isSameAs(pending);
    }

    @Test
    void aHoldExpiresOnlyAfterTheGracePeriod() {
        var process = waitingForPhone();
        assertThat(process.expireIfOverdue(HOLD.expiresAt().plusSeconds(60))).isSameAs(process);
        assertThat(process.expireIfOverdue(HOLD.expiresAt().plusSeconds(61)).phase()).isEqualTo(EXPIRED);
        assertThat(confirmed().expireIfOverdue(HOLD.expiresAt().plusSeconds(61)).phase()).isEqualTo(CONFIRMED);
    }
}
