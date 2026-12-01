package com.prog2.appointment.reservation.application.usecases;

import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.StartReservationRequest;
import com.prog2.appointment.reservation.domain.ports.in.StartReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationPatientGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Inicia una reserva: valida, guarda la intención, crea el hold y lo confirma. Cada paso se guarda antes
 * de seguir, y ninguna transacción queda abierta mientras se espera a cátedra.
 */
@Component
@RequiredArgsConstructor
public class StartReservationUseCaseImpl implements StartReservationUseCase {
    private final ReservationPatientGateway patients;
    private final ReservableSlotGateway slots;
    private final AppointmentHoldGateway holds;
    private final ReservationProcessRepository repository;
    /** Reloj en la zona de atención. */
    private final Clock clock;

    @Override
    public StartResult start(long ownerId, StartReservationRequest request) {
        var existing = repository.find(request.requestId());
        if (existing.isPresent()) return replay(existing.get(), ownerId, request);
        repository.findPending(ownerId).ifPresent(pending -> {
            throw error(ReservationFailure.ACTIVE_RESERVATION_PROCESS, pending.id());
        });
        var selection = request.selection();
        if (!selection.date().atTime(selection.startTime()).isAfter(LocalDateTime.now(clock))) {
            throw error(ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
        var patient = patients.get(ownerId);
        var professionalName = slots.verify(selection);
        ReservationProcess process;
        try {
            process = repository.create(ReservationProcess.begin(request, patient, professionalName));
        } catch (ReservationConflictException _) {
            // Otro pedido se guardó entre la lectura y esta escritura.
            return resolveConflict(ownerId, request);
        }
        return new StartResult(confirm(hold(process)), false);
    }

    private StartResult replay(ReservationProcess process, long ownerId, StartReservationRequest request) {
        if (!process.matches(ownerId, request)) throw error(ReservationFailure.REQUEST_ID_CONFLICT, null);
        return new StartResult(process, true);
    }

    private StartResult resolveConflict(long ownerId, StartReservationRequest request) {
        var same = repository.find(request.requestId());
        if (same.isPresent()) return replay(same.get(), ownerId, request);
        var pending = repository.findPending(ownerId).map(ReservationProcess::id).orElse(null);
        throw error(ReservationFailure.ACTIVE_RESERVATION_PROCESS, pending);
    }

    /** Si se pierde la respuesta no hay IDs para recuperar el hold: se cierra el intento, sin repetir el POST. */
    private ReservationProcess hold(ReservationProcess process) {
        try {
            var hold = holds.create(process);
            return save(process.id(), current -> current.acceptHold(hold));
        } catch (ReservationGatewayException failure) {
            save(process.id(), current -> current.fail(failure.failure(), clock.instant()));
            throw error(failure.failure(), process.id());
        }
    }

    /** Si se pierde la respuesta, sigue en HELD y lo resuelven Kafka o la recuperación por REST. */
    private ReservationProcess confirm(ReservationProcess process) {
        try {
            holds.confirm(process);
            return save(process.id(), ReservationProcess::acceptConfirmation);
        } catch (ReservationGatewayException failure) {
            if (failure.definitive()) {
                save(process.id(), current -> current.fail(failure.failure(), clock.instant()));
            }
            throw error(failure.failure(), process.id());
        }
    }

    /** Si un evento de Kafka guardó primero, su estado es más nuevo y se devuelve ese. */
    private ReservationProcess save(UUID id, UnaryOperator<ReservationProcess> change) {
        try {
            return repository.update(id, change);
        } catch (ReservationConflictException conflict) {
            return repository.find(id).orElseThrow(() -> conflict);
        }
    }

    private static ReservationOperationException error(ReservationFailure failure, UUID processId) {
        return new ReservationOperationException(failure, processId);
    }
}
