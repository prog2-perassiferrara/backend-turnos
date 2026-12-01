package com.prog2.appointment.reservation.infrastructure.persistence.repository;

import com.prog2.appointment.reservation.infrastructure.persistence.entity.PhoneSubmissionEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Consultas del outbox. */
public interface JpaPhoneSubmissionRepository extends JpaRepository<PhoneSubmissionEntity, String> {
    @Query(value = "SELECT * FROM reservation_phone_submission WHERE process_id = :processId"
            + " ORDER BY sequence_id DESC LIMIT 1", nativeQuery = true)
    Optional<PhoneSubmissionEntity> findLatest(String processId);

    @Query("select p from PhoneSubmissionEntity p where p.publishedAt is null and p.closedAt is null"
            + " and p.expiresAt > :now order by p.occurredAt")
    List<PhoneSubmissionEntity> findUnpublished(Instant now);

    @Modifying
    @Query("update PhoneSubmissionEntity p set p.closedAt = :now"
            + " where p.processId = :processId and p.closedAt is null")
    void closeActive(String processId, Instant now);

    @Modifying
    @Query("update PhoneSubmissionEntity p set p.publishedAt = :now where p.id = :id")
    void markPublished(String id, Instant now);
}
