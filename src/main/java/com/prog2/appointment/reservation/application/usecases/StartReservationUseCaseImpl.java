package com.prog2.appointment.reservation.application.usecases;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import com.prog2.appointment.reservation.application.service.ReservationExecutionGuard;
import com.prog2.appointment.reservation.application.exception.ReservationOperationException;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.exception.ReservationStorageException;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.domain.model.StartReservationRequest;
import com.prog2.appointment.reservation.domain.ports.in.StartReservationUseCase;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationMessagingReadiness;
import com.prog2.appointment.reservation.domain.ports.out.ReservationPatientGateway;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;

/**
 * Una intención durable por acción; las repeticiones nunca ejecutan los POST de una ejecución
 * anterior.
 */
@RequiredArgsConstructor
public final class StartReservationUseCaseImpl implements StartReservationUseCase {
    private final ReservationPatientGateway patients;
    private final ReservableSlotGateway slots;
    private final AppointmentHoldGateway holds;
    private final ReservationProcessRepository repository;
    private final ReservationMessagingReadiness messaging;
    private final ReservationExecutionGuard guard;
    private final Clock clock;

    // Recibe el usuario del JWT y el pedido de Android. Si el pedido es nuevo,
    // primero lo guarda y después coordina los dos POST a cátedra.
    @Override
    public StartResult start(long ownerId, StartReservationRequest request) {
        if (ownerId <= 0 || request == null) {
            throw error(ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
        // Por UUID busca este mismo pedido. Si existe, devuelve lo que ya quedó guardado.
        var existing = repository.find(request.requestId());
        if (existing.isPresent()) {
            return replay(existing.get(), ownerId, request);
        }
        // Por usuario busca otro pedido en curso que impediría iniciar uno nuevo.
        repository
                .findPending(ownerId)
                .ifPresent(
                        value -> {
                            throw error(ReservationFailure.ACTIVE_RESERVATION_PROCESS, value);
                        });
        validTime(request.selection());
        var patient = patients.get(ownerId);
        if (patient.ownerId() != ownerId) {
            throw error(ReservationFailure.PROFILE_NOT_RESERVABLE, null);
        }

        // Vuelve a comprobar la hora. La misma consulta trae el nombre que se guardará en el historial.
        var professionalName = slots.verify(request.selection());

        messaging.requireReady();

        // El begin de ReservationProcess arma el objeto en memoria. El del repositorio lo registra en MySQL
        // como HOLD_PENDING, antes de pedir el bloqueo externo.
        var begin = repository.begin(ReservationProcess.begin(request, patient, professionalName));
        var process = begin.process();

        // Entre la lectura y la escritura pudo registrarse otro pedido. La base devuelve el proceso que existe.
        if (!begin.created()) {
            if (!process.id().equals(request.requestId())) {
                throw error(ReservationFailure.ACTIVE_RESERVATION_PROCESS, process);
            }
            return replay(process, ownerId, request);
        }
        // Pasa startKnownIntent como la operación que se ejecutará dentro del guard.
        return new StartResult(guarded(process.id(), this::startKnownIntent), false);
    }

    // Entrada de recuperación para un hold ya guardado. Continúa la confirmación a partir de sus IDs.
    @Override
    public ReservationProcess resumeKnownHold(UUID processId) {
        return guarded(processId, process -> confirmHold(process, true));
    }

    // Lee de MySQL el último estado del proceso identificado por este UUID local.
    private ReservationProcess current(UUID id) {
        return repository.find(id).orElseThrow(ReservationStorageException::new);
    }

    // Limita a una ejecución por proceso dentro de esta instancia. El recurso del try libera el guard al salir.
    private ReservationProcess guarded(UUID id, UnaryOperator<ReservationProcess> operation) {
        var acquired = guard.tryAcquire(id);
        if (acquired.isEmpty()) return current(id);
        try (var _ = acquired.orElseThrow()) {
            // Relee el proceso y lo usa como argumento. En el inicio normal equivale a startKnownIntent(current(id)).
            return operation.apply(current(id));
        }
    }

    // El mismo usuario puede repetir el mismo UUID con la misma selección.
    // La marca true indica que el controller debe devolver 200 por repetición.
    private StartResult replay(
            ReservationProcess process, long ownerId, StartReservationRequest request) {
        if (!process.matches(ownerId, request)) {
            throw error(ReservationFailure.REQUEST_ID_CONFLICT, null);
        }
        return new StartResult(process, true);
    }

    // El recorrido normal entra en HOLD_PENDING. Si la relectura muestra que la recuperación
    // ya cerró el intento, devuelve ese estado y termina antes de llamar a cátedra.
    private ReservationProcess startKnownIntent(ReservationProcess process) {
        if (process.phase() != ReservationPhase.HOLD_PENDING) return process;
        try {
            var held = createHold(process);
            return confirmHold(held, false);
        } catch (ReservationGatewayException failure) {
            return recordFailure(process, failure);
        } catch (ReservationStorageException _) {
            throw error(ReservationFailure.STORAGE_UNAVAILABLE, process);
        }
    }

    // Recibe un hold con IDs centrales y vencimiento. Registra que va a confirmarlo
    // y luego hace la solicitud REST que permite pasar a la etapa del teléfono.
    private ReservationProcess confirmHold(ReservationProcess process, boolean recovering) {
        if (process.phase() != ReservationPhase.HELD) return process;
        var id = process.id();
        var now = clock.instant();
        if (!now.isBefore(process.hold().expiresAt())) {
            return repository.update(id, value -> value.expireUnconfirmedHold(now));
        }
        if (recovering) messaging.requireReady();
        try {
            // Intenta guardar CONFIRMATION_PENDING. Solo la ejecución que guarda esa transición
            // recibe el proceso actualizado y puede avanzar hasta el POST.
            var claim = repository.beginInitialConfirmation(id, clock.instant());
            if (claim.isEmpty()) return current(id);
            var claimed = claim.orElseThrow();
            // El hold pudo vencer mientras se guardaba la transición. Se mira el reloj justo antes del POST.
            var beforeTransport = clock.instant();
            if (!beforeTransport.isBefore(claimed.hold().expiresAt())) {
                return repository.update(id, value -> value.expireUnsentConfirmation(claimed, beforeTransport));
            }
            var accepted = holds.confirm(claimed);
            // Con la aceptación de REST queda esperando el pedido de teléfono. Si Kafka ya adelantó
            // el proceso, el dominio conserva la etapa alcanzada.
            return repository.update(id, value -> value.acceptInitialConfirmation(accepted));
        } catch (ReservationGatewayException failure) {
            return recordFailure(process, failure);
        } catch (ReservationStorageException _) {
            throw error(ReservationFailure.STORAGE_UNAVAILABLE, process);
        }
    }

    // Aplica el fallo sobre el estado guardado más reciente. Si el proceso ya avanzó
    // por otra evidencia, devuelve ese estado. Si hace falta, lanza el error al controller.
    private ReservationProcess recordFailure(ReservationProcess process, ReservationGatewayException failure) {
        var current = repository.update(process.id(), value -> value.recordFailure(failure, clock.instant()));
        return switch (current.phase()) {
            case WAITING_FOR_PHONE, WAITING_FOR_REQUEST, CONFIRMED, CANCELLED -> current;
            default -> throw error(failure.failure(), current);
        };
    }

    // Si la creación quedó sin resultado conocido, consulta ocupaciones. Si la hora sigue libre
    // y la selección sigue siendo válida, permite un único POST adicional.
    private ReservationProcess createHold(ReservationProcess process) {
        try {
            return sendHold(process);
        } catch (ReservationGatewayException failure) {
            if (!uncertain(failure)) throw failure;
        }
        requireFreeAfterUncertainty(process);
        if (!isFuture(process.selection())) {
            throw abandon(process, ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
        try {
            slots.verify(process.selection());
            messaging.requireReady();
            return sendHold(process);
        } catch (ReservationGatewayException failure) {
            if (uncertain(failure)) requireFreeAfterUncertainty(process);
            throw abandon(process, failure.failure(), null);
        }
    }

    // Pide el hold por REST. Si llega la respuesta, guarda juntos sus IDs y su vencimiento.
    private ReservationProcess sendHold(ReservationProcess process) {
        if (!isFuture(process.selection())) {
            throw new ReservationGatewayException(ReservationFailure.INVALID_RESERVATION_SELECTION, false, true);
        }
        var hold = holds.create(process);
        // El store carga el estado actual y se lo pasa a la lambda como value.
        // acceptHold produce el proceso en HELD con los datos que devolvió cátedra.
        return repository.update(process.id(), value -> value.acceptHold(hold));
    }

    // Se intentó enviar el pedido y el fallo dejó abierto qué hizo cátedra con él.
    private static boolean uncertain(ReservationGatewayException failure) {
        return failure.attempted() && !failure.definitive();
    }

    // Para volver a pedir el hold necesita comprobar que la hora está libre. Si está
    // ocupada, conserva el vencimiento observado para orientar la próxima consulta.
    private void requireFreeAfterUncertainty(ReservationProcess process) {
        try {
            holds.findOccupancy(process.selection()).ifPresent(occupied -> {
                // Una ocupación observada no acredita que el hold sea nuestro.
                throw abandon(process, ReservationFailure.SLOT_NOT_AVAILABLE, occupied.expiresAt());
            });
        } catch (ReservationGatewayException failure) {
            throw abandon(process, failure.failure(), null);
        }
    }

    // Cierra el intento local que quedó sin IDs. Cátedra administra el bloqueo que pudiera haber quedado.
    private ReservationOperationException abandon(
            ReservationProcess process, ReservationFailure failure, Instant recheckAt) {
        var closed =
                repository.update(
                        process.id(),
                        value ->
                                value.abandonHoldAttempt(
                                        ReservationFailure.HOLD_CREATION_UNCERTAIN.name(),
                                        clock.instant()));
        return new ReservationOperationException(failure, closed.id(), recheckAt);
    }

    // Rechaza horas pasadas antes de crear el proceso. El handler de la API traduce la excepción a 400.
    private void validTime(ReservationSelection selection) {
        if (!isFuture(selection)) {
            throw error(ReservationFailure.INVALID_RESERVATION_SELECTION, null);
        }
    }

    // Compara la fecha y hora del turno con la hora actual en la zona del backend.
    private boolean isFuture(ReservationSelection selection) {
        var now = clock.instant().atZone(clock.getZone()).toLocalDateTime();
        return selection.date().atTime(selection.startTime()).isAfter(now);
    }

    // Construye el error que verá la API, con el ID del proceso cuando está disponible.
    private static ReservationOperationException error(
            ReservationFailure failure, ReservationProcess process) {
        return new ReservationOperationException(failure, process == null ? null : process.id());
    }
}
