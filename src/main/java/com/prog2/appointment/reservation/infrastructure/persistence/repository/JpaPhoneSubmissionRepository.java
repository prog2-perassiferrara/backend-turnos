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
    Optional<PhoneSubmissionEntity> findFirstByProcessIdOrderBySequenceIdDesc(String processId);

    List<PhoneSubmissionEntity> findByPublishedAtIsNullAndClosedAtIsNullAndExpiresAtAfterOrderByOccurredAt(Instant now);

    @Modifying
    @Query("update PhoneSubmissionEntity p set p.closedAt = :now"
            + " where p.processId = :processId and p.closedAt is null")
    void closeActive(String processId, Instant now);

    @Modifying
    @Query("update PhoneSubmissionEntity p set p.publishedAt = :now where p.id = :id")
    void markPublished(String id, Instant now);
}
