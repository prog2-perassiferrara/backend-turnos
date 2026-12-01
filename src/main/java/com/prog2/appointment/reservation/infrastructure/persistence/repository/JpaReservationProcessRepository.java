package com.prog2.appointment.reservation.infrastructure.persistence.repository;

import com.prog2.appointment.reservation.infrastructure.persistence.entity.ReservationProcessEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Consultas de procesos. active_owner_id es una columna generada que solo tienen los pendientes. */
public interface JpaReservationProcessRepository extends JpaRepository<ReservationProcessEntity, String> {
    @Query(value = "SELECT * FROM reservation_process WHERE active_owner_id = :ownerId", nativeQuery = true)
    Optional<ReservationProcessEntity> findPending(long ownerId);

    Optional<ReservationProcessEntity> findByCentralProcessId(String centralProcessId);

    @Query("select p from ReservationProcessEntity p where p.closedAt is null and p.updatedAt <= :before"
            + " order by p.updatedAt")
    List<ReservationProcessEntity> findStale(Instant before, Pageable page);

    @Query("select p from ReservationProcessEntity p where p.ownerId = :ownerId and p.closedAt is not null"
            + " order by p.appointmentDate desc, p.startTime desc, p.id")
    Page<ReservationProcessEntity> history(long ownerId, Pageable page);
}
