package com.prog2.appointment.reservation.infrastructure.persistence.adapter;

import com.prog2.appointment.reservation.domain.enums.ReservationActionType;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.exception.ReservationCancellationException;
import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.exception.ReservationPhoneException;
import com.prog2.appointment.reservation.domain.exception.ReservationStorageException;
import com.prog2.appointment.reservation.domain.model.CancellationEvidence;
import com.prog2.appointment.reservation.domain.model.CentralAppointment;
import com.prog2.appointment.reservation.domain.model.OwnReservationPage;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.model.ReservationAction;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.SubmitPhoneRequest;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import com.prog2.appointment.reservation.infrastructure.persistence.entity.PhoneSubmissionEntity;
import com.prog2.appointment.reservation.infrastructure.persistence.entity.ReservationProcessEntity;
import com.prog2.appointment.reservation.infrastructure.persistence.mapper.ReservationPersistenceMapper;
import com.prog2.appointment.reservation.infrastructure.persistence.repository.JpaPhoneSubmissionRepository;
import com.prog2.appointment.reservation.infrastructure.persistence.repository.JpaProcessedReservationEventRepository;
import com.prog2.appointment.reservation.infrastructure.persistence.repository.JpaReservationProcessRepository;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import java.util.function.UnaryOperator;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** Aplica transiciones locales. El resultado solo sale del adaptador después del commit. */
@Component
@RequiredArgsConstructor
public final class JpaReservationProcessAdapter implements ReservationProcessRepository {
    private static final System.Logger LOG = System.getLogger(JpaReservationProcessAdapter.class.getName());
    private final JpaReservationProcessRepository processes;
    private final JpaProcessedReservationEventRepository events;
    private final ReservationPersistenceMapper mapper;
    private final Clock clock;
    private final JpaPhoneSubmissionRepository phones;
    private final ReservationTransactions transactions;

    @Override
    public List<UUID> dueRecovery(Instant now, Duration initialDelay, int limit) {
        return read(() -> {
            return processes.dueRecovery(now, now.minus(initialDelay), PageRequest.of(0, limit))
                    .stream().map(UUID::fromString).toList();
        });
    }

    /**
     * Solo programa una revisión; cualquier efecto posterior necesita su permiso de
     * negocio.
     */
    @Override
    public Optional<ReservationProcess> beginRecovery(UUID id, Instant now, Duration retry, Duration initialDelay) {
        return write(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            if (!entity.recoveryDue(now, initialDelay))
                return Optional.empty();
            var next = now.plus(retry);
            // Una revisión previa al vencimiento no posterga su comprobación hasta otro
            // intervalo.
            if (entity.getExpiresAt() != null && now.isBefore(entity.getExpiresAt())
                    && entity.getExpiresAt().isBefore(next))
                next = entity.getExpiresAt();
            entity.scheduleRecovery(next);
            processes.flush();
            return Optional.of(mapper.toDomain(entity));
        });
    }

    @Override
    public OwnReservationPage readOwn(long ownerId, int page, int size) {
        return read(() -> {
            OwnReservationPage.validate(page, size);
            var pending = processes.findPending(ownerId).map(mapper::toDomain).orElse(null);
            var phone = pending == null
                    ? null
                    : phones.latest(pending.id().toString()).map(mapper::toDomain).orElse(null);
            var history = processes.history(ownerId, PageRequest.of(page, size));
            return new OwnReservationPage(
                    pending,
                    phone,
                    history.getContent().stream().map(mapper::toDomain).toList(),
                    history.getTotalElements(),
                    page,
                    size);
        });
    }

    private PhoneResult queuePhone(
            long ownerId, UUID processId, SubmitPhoneRequest request, String groupId, Instant now) {
        var entity = processes
                .findById(processId.toString())
                .filter(value -> value.getOwnerId() == ownerId)
                .orElseThrow(
                        () -> new ReservationPhoneException(
                                ReservationFailure.RESERVATION_PROCESS_NOT_FOUND));
        var process = mapper.toDomain(entity);
        var previous = phones.findById(request.requestId().toString());
        if (previous.isPresent()) {
            var phone = mapper.toDomain(previous.get());
            if (!phone.matches(processId, request)) {
                throw new ReservationPhoneException(ReservationFailure.REQUEST_ID_CONFLICT);
            }
            return new PhoneResult(process, phone, false);
        }
        if (phones.active(processId.toString()).isPresent()) {
            throw new ReservationPhoneException(ReservationFailure.PHONE_SUBMISSION_ACTIVE);
        }
        if (process.hold() != null && !now.isBefore(process.hold().expiresAt())) {
            throw new ReservationPhoneException(ReservationFailure.PHONE_WINDOW_CLOSED);
        }
        if (!process.canSubmitPhone(now)) {
            throw new ReservationPhoneException(ReservationFailure.PHONE_NOT_REQUESTED);
        }
        var phone = PhoneSubmission.create(
                request.requestId(), process, groupId, request.phoneNumber(), now);
        var row = phones.saveAndFlush(new PhoneSubmissionEntity(phone));
        var queued = writeTransition(entity, process, process.queuePhone(), now, null);
        // Releer timestamps de precisión SQL antes de que cualquier publicación use el
        // evento.
        return new PhoneResult(queued, mapper.toDomain(row), true);
    }

    @Override
    public PhoneResult submitPhone(
            long ownerId, UUID processId, SubmitPhoneRequest request, String groupId, Instant now) {
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                var result = transactions.write(() -> queuePhone(ownerId, processId, request, groupId, now));
                return new PhoneResult(
                        result.process(),
                        findPhone(request.requestId())
                                .orElseThrow(ReservationStorageException::new),
                        result.created());
            } catch (OptimisticLockingFailureException _) {
                // No hubo commit: repetir solo la aceptación local sobre datos actuales.
            } catch (DataAccessException | TransactionException failure) {
                if (!duplicate(failure))
                    throw new ReservationStorageException();
                // Solo un conflicto único conocido permite repetir la validación local, nunca
                // un
                // commit incierto. El UUID de la respuesta sigue siendo la clave de
                // idempotencia.
            }
        }
        throw new ReservationStorageException();
    }

    @Override
    public Optional<PhoneSubmission> findPhone(UUID id) {
        return read(() -> phones.findById(id.toString()).map(mapper::toDomain));
    }

    @Override
    public Optional<PhoneSubmission> latestPhone(UUID processId) {
        return read(() -> phones.latest(processId.toString()).map(mapper::toDomain));
    }

    @Override
    public List<UUID> duePhones(Instant now, int limit) {
        return read(() -> phones.due(now, PageRequest.of(0, limit)).stream().map(UUID::fromString).toList());
    }

    @Override
    public Optional<PhoneSubmission> beginPhonePublication(
            UUID id, Instant now, int attempts, Duration retry, Duration cooldown) {
        return write(() -> {
            var row = phones.findById(id.toString()).orElseThrow();
            var before = mapper.toDomain(row);
            if (!before.isDue(now))
                return Optional.empty();
            var entity = processes.findById(before.processId().toString()).orElseThrow();
            var process = mapper.toDomain(entity);
            var after = process.phase().isFinal()
                    ? before.finish(now, "PROCESS_CLOSED")
                    : before.beginAttempt(now, attempts, retry, cooldown);
            row.apply(after);
            if (after.closedAt() != null) {
                writeTransition(entity, process, process.phoneWindowClosed(), now, null);
            }
            return after.closedAt() == null ? Optional.of(mapper.toDomain(row)) : Optional.empty();
        });
    }

    @Override
    public void phonePublished(UUID id, Instant now) {
        writeVoid(() -> {
            var row = phones.findById(id.toString()).orElseThrow();
            var before = mapper.toDomain(row);
            var after = before.received(now);
            if (after.equals(before))
                return;
            row.apply(after);
            var entity = processes.findById(before.processId().toString()).orElseThrow();
            var process = mapper.toDomain(entity);
            writeTransition(entity, process, process.phonePublished(), now, null);
        });
    }

    @Override
    public ReservationProcess reconcile(UUID id, CentralAppointment evidence, Instant now) {
        return write(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            var before = mapper.toDomain(entity);
            var after = before.reconcile(evidence, now);
            return writeTransition(entity, before, after, now, after.phase().isFinal() ? after.phase().name() : null);
        });
    }

    @Override
    public ReservationProcess requestCancellation(long ownerId, UUID id, Instant now) {
        return write(() -> {
            var entity = processes.findById(id.toString())
                    .filter(value -> value.getOwnerId() == ownerId)
                    .orElseThrow(() -> new ReservationCancellationException(
                            ReservationFailure.RESERVATION_PROCESS_NOT_FOUND));
            var before = mapper.toDomain(entity);
            var after = before.requestCancellation();
            if (!after.equals(before)) entity.scheduleRecovery(now);
            return writeTransition(entity, before, after, now, null);
        });
    }

    @Override
    public Optional<ReservationProcess> beginCancellationAttempt(UUID id, Instant now,
            Duration budget) {
        return write(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            var process = mapper.toDomain(entity);
            if (process.cancellation() == null || !entity.recoveryDue(now, Duration.ZERO))
                return Optional.empty();
            entity.apply(process, UUID.randomUUID(), now);
            entity.scheduleRecovery(now.plus(budget));
            processes.flush();
            return Optional.of(mapper.toDomain(entity));
        });
    }

    @Override
    public void finishCancellationAttempt(UUID id, UUID writeId, boolean requireRetry,
            String failure, Instant now, Instant nextReview) {
        writeVoid(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            if (!entity.getWriteId().equals(writeId.toString()) || entity.getCancellationStatus() == null)
                return;
            if (requireRetry)
                entity.apply(mapper.toDomain(entity).requireCancellationRetry(failure), writeId, now);
            entity.scheduleRecovery(nextReview);
            processes.flush();
        });
    }

    @Override
    public ReservationProcess confirmCancellation(UUID id, CancellationEvidence evidence, Instant now) {
        return write(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            var before = mapper.toDomain(entity);
            var after = before.cancel(evidence, now);
            return writeTransition(entity, before, after, now, "PROCESS_CANCELLED");
        });
    }

    @Override
    public BeginResult begin(ReservationProcess candidate) {
        try {
            var persisted = transactions.write(() -> mapper.toDomain(
                    processes.saveAndFlush(new ReservationProcessEntity(candidate, clock.instant()))));
            return new BeginResult(persisted, true);
        } catch (DataAccessException | TransactionException failure) {
            if (!duplicate(failure))
                throw new ReservationStorageException();
            // Un conflicto único nunca otorga permiso de creación, aunque exista la misma
            // fila.
            var same = find(candidate.id());
            if (same.isPresent()) {
                if (same.get().ownerId() != candidate.ownerId())
                    throw new ReservationConflictException();
                return new BeginResult(same.get(), false);
            }
            return new BeginResult(findPending(candidate.ownerId())
                    .orElseThrow(ReservationStorageException::new), false);
        }
    }

    @Override
    public Optional<ReservationProcess> find(UUID id) {
        return read(() -> processes.findById(id.toString()).map(mapper::toDomain));
    }

    @Override
    public Optional<ReservationProcess> findPending(long ownerId) {
        return read(() -> processes.findPending(ownerId).map(mapper::toDomain));
    }

    @Override
    public Optional<ReservationProcess> beginInitialConfirmation(UUID id, Instant now) {
        return write(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            var before = mapper.toDomain(entity);
            if (before.phase() != ReservationPhase.HELD || !now.isBefore(before.hold().expiresAt()))
                return Optional.empty();
            return Optional.of(writeTransition(entity, before, before.beginConfirmation(), now, null));
        });
    }

    @Override
    public ReservationProcess update(
            UUID id, UnaryOperator<ReservationProcess> change) {
        return write(() -> {
            var entity = processes.findById(id.toString()).orElseThrow();
            var before = mapper.toDomain(entity);
            return writeTransition(entity, before, change.apply(before), clock.instant(), null);
        });
    }

    @Override
    public void accept(ReservationAction action) {
        writeVoid(() -> {
            String eventId = action.correlation().eventId();
            if (events.existsById(eventId))
                return;
            var entity = processes.findByCentralProcessId(action.correlation().centralProcessId());
            if (entity.isPresent()) {
                apply(entity.get(), action);
            } else {
                LOG.log(System.Logger.Level.WARNING, "Reservation action for unknown process ignored");
            }
            events.markProcessed(eventId);
        });
    }

    private void closeActive(String processId, Instant now, String reason) {
        phones.active(processId)
                .ifPresent(row -> row.apply(mapper.toDomain(row).finish(now, reason)));
    }

    private ReservationProcess writeTransition(ReservationProcessEntity entity, ReservationProcess before,
            ReservationProcess after, Instant now, String closePhoneReason) {
        if (after.equals(before)) {
            return before;
        }
        if (!before.selection().equals(after.selection())
                || !before.patient().equals(after.patient())) {
            throw new IllegalArgumentException("Cannot change reservation selection or owner");
        }
        entity.apply(after, UUID.randomUUID(), now);
        if (closePhoneReason != null) closeActive(entity.getId(), now, closePhoneReason);
        processes.flush();
        return mapper.toDomain(entity);
    }

    private void apply(ReservationProcessEntity entity, ReservationAction action) {
        if (action.type() == ReservationActionType.OTHER)
            return;
        var before = mapper.toDomain(entity);
        var now = clock.instant();
        var after = before.apply(action, now);
        var closePhone = after.phase().isFinal()
                || after.phase() == ReservationPhase.RECONCILIATION_REQUIRED
                || action.type() == ReservationActionType.PHONE_REJECTED
                || action.type() == ReservationActionType.INVALID;
        writeTransition(entity, before, after, now, closePhone ? action.type().name() : null);
    }

    /** Repite solo transacciones locales revertidas, nunca el POST central. */
    private <T> T write(Supplier<T> operation) {
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return transactions.write(operation);
            } catch (OptimisticLockingFailureException _) {
                // Releer y volver a evaluar las condiciones en otra transacción.
            } catch (DataAccessException | TransactionException _) {
                throw new ReservationStorageException();
            }
        }
        throw new ReservationStorageException();
    }

    private <T> T read(Supplier<T> operation) {
        try {
            return transactions.read(operation);
        } catch (DataAccessException | TransactionException _) {
            throw new ReservationStorageException();
        }
    }

    private static boolean duplicate(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            // Comprobación de tipo únicamente en la frontera SQL; nunca decidir por
            // mensajes del
            // proveedor.
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062) {
                return true;
            }
        }
        return false;
    }

    private void writeVoid(Runnable operation) {
        write(() -> {
            operation.run();
            return null;
        });
    }
}
