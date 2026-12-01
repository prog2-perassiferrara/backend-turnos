package com.prog2.appointment.reservation.infrastructure.persistence.adapter;

import com.prog2.appointment.reservation.domain.exception.ReservationConflictException;
import com.prog2.appointment.reservation.domain.model.OwnReservationPage;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.ports.out.ReservationProcessRepository;
import com.prog2.appointment.reservation.infrastructure.persistence.entity.ReservationProcessEntity;
import com.prog2.appointment.reservation.infrastructure.persistence.mapper.ReservationPersistenceMapper;
import com.prog2.appointment.reservation.infrastructure.persistence.repository.JpaReservationProcessRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Guarda los procesos en MySQL. El índice único de active_owner_id impide dos pendientes del mismo usuario
 * y la columna version (@Version) detecta que otra escritura modificó la fila.
 */
@Component
@RequiredArgsConstructor
public class JpaReservationProcessAdapter implements ReservationProcessRepository {
    private static final int RECOVERY_BATCH = 50;
    private final JpaReservationProcessRepository processes;
    private final ReservationPersistenceMapper mapper;
    private final Clock clock;

    @Override
    public Optional<ReservationProcess> find(UUID id) {
        return processes.findById(id.toString()).map(mapper::toDomain);
    }

    @Override
    public Optional<ReservationProcess> findPending(long ownerId) {
        return processes.findPending(ownerId).map(mapper::toDomain);
    }

    @Override
    public Optional<ReservationProcess> findByCentralProcessId(String centralProcessId) {
        return processes.findByCentralProcessId(centralProcessId).map(mapper::toDomain);
    }

    @Override
    public List<ReservationProcess> findStale(Instant before) {
        return processes.findStale(before, PageRequest.of(0, RECOVERY_BATCH)).stream()
                .map(mapper::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public OwnReservationPage findOwn(long ownerId, int page, int size) {
        var pending = findPending(ownerId).orElse(null);
        var history = processes.history(ownerId, PageRequest.of(page, size));
        return new OwnReservationPage(pending,
                history.getContent().stream().map(mapper::toDomain).toList(), history.getTotalElements());
    }

    @Override
    @Transactional
    public ReservationProcess create(ReservationProcess process) {
        try {
            processes.saveAndFlush(new ReservationProcessEntity(process, clock.instant()));
            return process;
        } catch (DataIntegrityViolationException _) {
            throw new ReservationConflictException();
        }
    }

    @Override
    @Transactional
    public ReservationProcess update(UUID id, UnaryOperator<ReservationProcess> change) {
        var entity = processes.findById(id.toString()).orElseThrow();
        var before = mapper.toDomain(entity);
        var after = change.apply(before);
        if (after.equals(before)) return before;
        try {
            entity.apply(after, clock.instant());
            processes.flush();
            return after;
        } catch (OptimisticLockingFailureException _) {
            throw new ReservationConflictException();
        }
    }
}
