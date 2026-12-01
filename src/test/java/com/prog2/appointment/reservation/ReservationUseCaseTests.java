package com.prog2.appointment.reservation;

import static com.prog2.appointment.reservation.ReservationProcessTests.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.application.usecases.CancelReservationUseCaseImpl;
import com.prog2.appointment.reservation.application.usecases.PublishPendingPhonesUseCaseImpl;
import com.prog2.appointment.reservation.application.usecases.ReceiveReservationActionUseCaseImpl;
import com.prog2.appointment.reservation.application.usecases.RecoverReservationProcessesUseCaseImpl;
import com.prog2.appointment.reservation.application.usecases.SubmitReservationPhoneUseCaseImpl;
import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.enums.ReservationActionType;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.SubmitPhoneRequest;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.domain.ports.out.PhonePublicationGateway;
import com.prog2.appointment.reservation.domain.ports.out.PhoneSubmissionOutbox;
import com.prog2.appointment.reservation.domain.ports.out.ProcessedEventRepository;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Teléfono, eventos, cancelación y recuperación con puertos sustituidos. */
class ReservationUseCaseTests {
    private final ReservationProcessRepository repository = mock();
    private final PhoneSubmissionOutbox outbox = mock();
    private final ProcessedEventRepository events = mock();
    private final CentralAppointmentGateway central = mock();
    private final PhonePublicationGateway publisher = mock();
    private final AtomicReference<ReservationProcess> stored = new AtomicReference<>();

    private void store(ReservationProcess process) {
        stored.set(process);
        when(repository.find(process.id())).thenAnswer(_ -> Optional.of(stored.get()));
        when(repository.findByCentralProcessId(HOLD.centralProcessId())).thenAnswer(_ -> Optional.of(stored.get()));
        when(repository.findStale(any())).thenAnswer(_ -> List.of(stored.get()));
        doAnswer(call -> stored.updateAndGet(call.<UnaryOperator<ReservationProcess>>getArgument(1)))
                .when(repository).update(any(), any());
    }

    private static Clock at(Instant instant) {
        return Clock.fixed(instant, ZoneOffset.UTC);
    }

    private void fails(ReservationFailure expected, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(
                ReservationOperationException.class, error -> assertThat(error.failure()).isEqualTo(expected));
    }

    private SubmitReservationPhoneUseCaseImpl submit(Instant now) {
        return new SubmitReservationPhoneUseCaseImpl(repository, outbox, at(now));
    }

    private static PhoneSubmission submission(ReservationProcess process) {
        return PhoneSubmission.create(UUID.randomUUID(), process, "+5492615551234", NOW);
    }

    @Test
    void thePhoneIsNormalizedAndSavedTogetherWithTheProcess() {
        store(waitingForPhone());
        var id = UUID.randomUUID();
        var result = submit(NOW).submit(42, stored.get().id(), new SubmitPhoneRequest(id, "+54 9 (261) 555-12.34"));
        assertThat(result.replayed()).isFalse();
        assertThat(result.status().phoneRequestId()).isEqualTo(id);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.PHONE_QUEUED);
        verify(outbox).add(argThat(phone -> phone.id().equals(id) && phone.phoneNumber().equals("+5492615551234")
                && phone.requestEventId().equals("request-1")));
    }

    @Test
    void repeatingThePhoneRequestDoesNotAddAnotherSubmission() {
        store(waitingForPhone().queuePhone());
        var previous = submission(stored.get());
        when(outbox.find(previous.id())).thenReturn(Optional.of(previous));
        var useCase = submit(NOW);
        var processId = stored.get().id();
        assertThat(useCase.submit(42, processId, new SubmitPhoneRequest(previous.id(), "+5492615551234")).replayed())
                .isTrue();
        fails(ReservationFailure.REQUEST_ID_CONFLICT,
                () -> useCase.submit(42, processId, new SubmitPhoneRequest(previous.id(), "1234567")));
        verify(outbox, never()).add(any());
    }

    @Test
    void aPhoneIsOnlyAcceptedWhileItIsRequested() {
        var request = new SubmitPhoneRequest(UUID.randomUUID(), "1234567");
        store(waitingForPhone());
        var id = stored.get().id();
        fails(ReservationFailure.RESERVATION_PROCESS_NOT_FOUND, () -> submit(NOW).submit(43, id, request));
        fails(ReservationFailure.PHONE_WINDOW_CLOSED, () -> submit(HOLD.expiresAt()).submit(42, id, request));
        stored.set(stored.get().queuePhone());
        fails(ReservationFailure.PHONE_SUBMISSION_ACTIVE, () -> submit(NOW).submit(42, id, request));
        store(held());
        fails(ReservationFailure.PHONE_NOT_REQUESTED, () -> submit(NOW).submit(42, stored.get().id(), request));
        verify(outbox, never()).add(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "123456", "1234567890123456", "12a4567", "++1234567", "12+34567"})
    void anInvalidPhoneIsRejectedLocally(String phone) {
        store(waitingForPhone());
        fails(ReservationFailure.INVALID_PHONE_NUMBER,
                () -> submit(NOW).submit(42, stored.get().id(), new SubmitPhoneRequest(UUID.randomUUID(), phone)));
    }

    @Test
    void publishingMarksTheSubmissionAndAdvancesTheProcess() {
        store(waitingForPhone().queuePhone());
        var phone = submission(stored.get());
        when(outbox.findUnpublished(NOW)).thenReturn(List.of(phone));
        new PublishPendingPhonesUseCaseImpl(outbox, repository, publisher, at(NOW)).publishPending();
        verify(publisher).publish(phone);
        verify(outbox).markPublished(phone.id(), NOW);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.WAITING_FOR_RESULT);
    }

    @Test
    void aFailedPublicationStaysPendingAndDoesNotStopTheOthers() {
        store(waitingForPhone().queuePhone());
        var failed = submission(stored.get());
        var next = submission(stored.get());
        when(outbox.findUnpublished(NOW)).thenReturn(List.of(failed, next));
        doThrow(new ReservationGatewayException(ReservationFailure.PHONE_PUBLICATION_UNCERTAIN, false))
                .when(publisher).publish(failed);
        new PublishPendingPhonesUseCaseImpl(outbox, repository, publisher, at(NOW)).publishPending();
        verify(outbox, never()).markPublished(failed.id(), NOW);
        verify(outbox).markPublished(next.id(), NOW);
    }

    @Test
    void aRepeatedEventHasNoEffect() {
        store(held());
        var receive = new ReceiveReservationActionUseCaseImpl(repository, events, at(NOW));
        receive.receive(action(ReservationActionType.PHONE_REQUESTED));
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.WAITING_FOR_PHONE);
        verify(events).add("request-1");
        when(events.exists("request-1")).thenReturn(true);
        receive.receive(action(ReservationActionType.PHONE_REQUESTED));
        verify(repository, times(1)).update(any(), any());
        verify(events, times(1)).add(any());
    }

    @Test
    void anEventOfAnUnknownProcessIsRegisteredAndIgnored() {
        new ReceiveReservationActionUseCaseImpl(repository, events, at(NOW))
                .receive(action(ReservationActionType.CONFIRMED));
        verify(repository, never()).update(any(), any());
        verify(events).add("event-CONFIRMED");
    }

    @Test
    void cancelsInCentralBeforeSavingItLocally() {
        store(confirmed());
        var cancel = new CancelReservationUseCaseImpl(repository, central, at(NOW));
        assertThat(cancel.cancel(42, stored.get().id()).phase()).isEqualTo(ReservationPhase.CANCELLED);
        var order = inOrder(central, repository);
        order.verify(central).cancel(any());
        order.verify(repository).update(any(), any());
        cancel.cancel(42, stored.get().id());
        verify(central, times(1)).cancel(any());
    }

    @Test
    void aForeignOrUnconfirmedReservationIsNotCancelled() {
        var cancel = new CancelReservationUseCaseImpl(repository, central, at(NOW));
        store(confirmed());
        fails(ReservationFailure.RESERVATION_PROCESS_NOT_FOUND, () -> cancel.cancel(43, stored.get().id()));
        store(waitingForPhone());
        fails(ReservationFailure.CANCELLATION_NOT_ALLOWED, () -> cancel.cancel(42, stored.get().id()));
        verifyNoInteractions(central);
    }

    @Test
    void anUncertainCancellationKeepsTheReservationAndCanBeRepeated() {
        store(confirmed());
        var cancel = new CancelReservationUseCaseImpl(repository, central, at(NOW));
        var id = stored.get().id();
        doThrow(new ReservationGatewayException(ReservationFailure.CANCELLATION_UNCERTAIN, false))
                .doNothing().when(central).cancel(any());
        assertThatThrownBy(() -> cancel.cancel(42, id)).isInstanceOf(ReservationGatewayException.class);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.CONFIRMED);
        assertThat(cancel.cancel(42, id).phase()).isEqualTo(ReservationPhase.CANCELLED);
    }

    private void recover(Instant now) {
        new RecoverReservationProcessesUseCaseImpl(repository, central, at(now)).recoverPending();
    }

    @Test
    void recoveryClosesAnIntentionWithoutHold() {
        store(creating());
        recover(NOW);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.FAILED);
        verify(repository).findStale(NOW.minusSeconds(30));
        verifyNoInteractions(central);
    }

    @Test
    void recoveryAppliesTheStateInformedByCentral() {
        store(waitingForPhone().queuePhone().phonePublished());
        when(central.find(any())).thenReturn(Optional.of(evidence(stored.get(), CentralAppointmentState.CONFIRMED)));
        recover(HOLD.expiresAt().plusSeconds(120));
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.CONFIRMED);
        verify(central, never()).cancel(any());
    }

    @Test
    void recoveryExpiresTheHoldOnlyWhenCentralAnswers() {
        store(held());
        var late = HOLD.expiresAt().plusSeconds(120);
        when(central.find(any())).thenThrow(
                new ReservationGatewayException(ReservationFailure.APPOINTMENT_STATUS_UNAVAILABLE, false))
                .thenReturn(Optional.empty());
        recover(late);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.HELD);
        recover(late);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.EXPIRED);
    }

    @Test
    void recoveryKeepsWaitingWhileTheHoldIsAlive() {
        store(held());
        when(central.find(any())).thenReturn(Optional.empty());
        recover(NOW.plusSeconds(60));
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.HELD);
    }
}
