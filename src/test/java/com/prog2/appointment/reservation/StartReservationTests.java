package com.prog2.appointment.reservation;

import static com.prog2.appointment.reservation.ReservationProcessTests.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.application.usecases.StartReservationUseCaseImpl;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.ProfessionalName;
import com.prog2.appointment.reservation.domain.model.ReservationPatient;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.StartReservationRequest;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationPatientGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Orden de los pasos y resultados inciertos del inicio. */
class StartReservationTests {
    private final ReservationPatientGateway patients = mock();
    private final ReservableSlotGateway slots = mock();
    private final AppointmentHoldGateway holds = mock();
    private final ReservationProcessRepository repository = mock();
    private final AtomicReference<ReservationProcess> stored = new AtomicReference<>();
    private final StartReservationRequest request = new StartReservationRequest(UUID.randomUUID(), SLOT);
    private final StartReservationUseCaseImpl start = new StartReservationUseCaseImpl(patients, slots, holds,
            repository, Clock.fixed(NOW, ZoneId.of("America/Argentina/Buenos_Aires")));

    @BeforeEach
    void setup() {
        when(patients.get(42)).thenReturn(new ReservationPatient(42, "Paciente", "Ficticio"));
        when(slots.verify(SLOT)).thenReturn(new ProfessionalName("Ana", "Torres"));
        when(repository.find(any())).thenAnswer(_ -> Optional.ofNullable(stored.get()));
        when(repository.create(any())).thenAnswer(call -> {
            stored.set(call.getArgument(0));
            return stored.get();
        });
        when(repository.update(any(), any())).thenAnswer(call ->
                stored.updateAndGet(call.<UnaryOperator<ReservationProcess>>getArgument(1)));
        when(holds.create(any())).thenReturn(HOLD);
    }

    private void fails(ReservationFailure expected) {
        assertThatThrownBy(() -> start.start(42, request)).isInstanceOfSatisfying(
                ReservationOperationException.class, error -> assertThat(error.failure()).isEqualTo(expected));
    }

    @Test
    void savesTheIntentionBeforeTheHoldAndTheHoldBeforeConfirming() {
        var result = start.start(42, request);
        assertThat(result.replayed()).isFalse();
        assertThat(result.process().phase()).isEqualTo(ReservationPhase.WAITING_FOR_REQUEST);
        assertThat(result.process().professionalName()).isEqualTo(new ProfessionalName("Ana", "Torres"));
        var order = inOrder(slots, repository, holds);
        order.verify(slots).verify(SLOT);
        order.verify(repository).create(any());
        order.verify(holds).create(any());
        order.verify(repository).update(any(), any());
        order.verify(holds).confirm(argThat(process -> HOLD.equals(process.hold())));
        order.verify(repository).update(any(), any());
    }

    @Test
    void repeatingTheRequestReturnsTheSavedProcessWithoutAnotherPost() {
        start.start(42, request);
        clearInvocations(holds);
        assertThat(start.start(42, request).replayed()).isTrue();
        verifyNoInteractions(holds);
    }

    @Test
    void anotherUserCannotReuseTheRequestId() {
        start.start(42, request);
        assertThatThrownBy(() -> start.start(43, request)).isInstanceOfSatisfying(
                ReservationOperationException.class, error -> {
                    assertThat(error.failure()).isEqualTo(ReservationFailure.REQUEST_ID_CONFLICT);
                    assertThat(error.processId()).isNull();
                });
    }

    @Test
    void anotherPendingProcessPreventsTheStart() {
        when(repository.findPending(42)).thenReturn(Optional.of(held()));
        fails(ReservationFailure.ACTIVE_RESERVATION_PROCESS);
        verify(repository, never()).create(any());
    }

    @Test
    void aSimultaneousRequestThatSavedFirstIsResolvedWithoutAnotherPost() {
        doThrow(new ReservationConflictException()).when(repository).create(any());
        var other = held();
        when(repository.findPending(42)).thenReturn(Optional.empty(), Optional.of(other));
        fails(ReservationFailure.ACTIVE_RESERVATION_PROCESS);
        verifyNoInteractions(holds);
    }

    @Test
    void aPastHourOrAnUnavailableSlotDoesNotCreateAProcess() {
        var past = new StartReservationUseCaseImpl(patients, slots, holds, repository,
                Clock.fixed(NOW.plusSeconds(3600), ZoneId.of("America/Argentina/Buenos_Aires")));
        assertThatThrownBy(() -> past.start(42, request)).isInstanceOf(ReservationOperationException.class);
        when(slots.verify(SLOT)).thenThrow(
                new ReservationGatewayException(ReservationFailure.CATALOG_UNAVAILABLE, false));
        assertThatThrownBy(() -> start.start(42, request)).isInstanceOf(ReservationGatewayException.class);
        verify(repository, never()).create(any());
        verifyNoInteractions(holds);
    }

    @Test
    void aLostHoldResponseClosesTheAttemptWithoutRepeatingThePost() {
        when(holds.create(any())).thenThrow(
                new ReservationGatewayException(ReservationFailure.HOLD_CREATION_UNCERTAIN, false));
        fails(ReservationFailure.HOLD_CREATION_UNCERTAIN);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.FAILED);
        verify(holds, times(1)).create(any());
        verify(holds, never()).confirm(any());
    }

    @Test
    void aLostConfirmationResponseKeepsTheHoldForRecovery() {
        doThrow(new ReservationGatewayException(ReservationFailure.CONFIRMATION_UNCERTAIN, false))
                .when(holds).confirm(any());
        fails(ReservationFailure.CONFIRMATION_UNCERTAIN);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.HELD);
        verify(holds, times(1)).confirm(any());
    }

    @Test
    void aRejectedConfirmationClosesTheProcess() {
        doThrow(new ReservationGatewayException(ReservationFailure.HOLD_EXPIRED, true)).when(holds).confirm(any());
        fails(ReservationFailure.HOLD_EXPIRED);
        assertThat(stored.get().phase()).isEqualTo(ReservationPhase.EXPIRED);
    }

    @Test
    void anEventSavedDuringTheConfirmationIsReturnedAsTheNewestState() {
        doAnswer(_ -> {
            stored.set(stored.get().apply(
                    action(com.prog2.appointment.reservation.domain.enums.ReservationActionType.PHONE_REQUESTED), NOW));
            doThrow(new ReservationConflictException()).when(repository).update(any(), any());
            return null;
        }).when(holds).confirm(any());
        assertThat(start.start(42, request).process().phase()).isEqualTo(ReservationPhase.WAITING_FOR_PHONE);
    }
}
