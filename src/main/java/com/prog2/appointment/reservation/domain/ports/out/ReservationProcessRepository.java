package com.prog2.appointment.reservation.domain.ports.out;

import com.prog2.appointment.reservation.domain.model.OwnReservationPage;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Persistencia de los procesos. Cada escritura es una transacción corta, sin llamadas externas. */
public interface ReservationProcessRepository {
    Optional<ReservationProcess> find(UUID id);

    Optional<ReservationProcess> findPending(long ownerId);

    Optional<ReservationProcess> findByCentralProcessId(String centralProcessId);

    /** @return procesos sin terminar que no cambian desde ese instante */
    List<ReservationProcess> findStale(Instant before);

    OwnReservationPage findOwn(long ownerId, int page, int size);

    /**
     * Guarda la intención inicial.
     *
     * @throws com.prog2.appointment.reservation.domain.exception.ReservationConflictException si ese
     *     UUID ya existe o el usuario tiene otro proceso pendiente
     */
    ReservationProcess create(ReservationProcess process);

    /**
     * Lee el proceso, aplica la transición y la guarda en una transacción.
     *
     * @throws com.prog2.appointment.reservation.domain.exception.ReservationConflictException si otra
     *     escritura modificó la fila al mismo tiempo
     */
    ReservationProcess update(UUID id, UnaryOperator<ReservationProcess> change);
}
