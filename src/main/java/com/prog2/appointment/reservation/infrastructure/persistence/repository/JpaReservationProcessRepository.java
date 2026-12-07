package com.prog2.appointment.reservation.infrastructure.persistence.repository;

import com.prog2.appointment.reservation.infrastructure.persistence.entity.ReservationProcessEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Consultas de procesos. Un proceso sin closedAt es el pendiente de su usuario. */
public interface JpaReservationProcessRepository extends JpaRepository<ReservationProcessEntity, String> {
    Optional<ReservationProcessEntity> findByOwnerIdAndClosedAtIsNull(long ownerId);

    Optional<ReservationProcessEntity> findByCentralProcessId(String centralProcessId);

    List<ReservationProcessEntity> findByClosedAtIsNullAndUpdatedAtLessThanEqualOrderByUpdatedAt(Instant before);

    Page<ReservationProcessEntity> findByOwnerIdAndClosedAtIsNotNullOrderByAppointmentDateDescStartTimeDescIdAsc(
            long ownerId, Pageable page);
}
