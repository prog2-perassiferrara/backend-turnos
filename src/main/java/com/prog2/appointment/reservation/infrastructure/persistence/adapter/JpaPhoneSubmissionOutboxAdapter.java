package com.prog2.appointment.reservation.infrastructure.persistence.adapter;

import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.ports.out.PhoneSubmissionOutbox;
import com.prog2.appointment.reservation.infrastructure.persistence.entity.PhoneSubmissionEntity;
import com.prog2.appointment.reservation.infrastructure.persistence.mapper.ReservationPersistenceMapper;
import com.prog2.appointment.reservation.infrastructure.persistence.repository.JpaPhoneSubmissionRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Outbox en MySQL: lo que todavía no tiene published_at está pendiente de publicar. */
@Component
@RequiredArgsConstructor
public class JpaPhoneSubmissionOutboxAdapter implements PhoneSubmissionOutbox {
    private final JpaPhoneSubmissionRepository phones;
    private final ReservationPersistenceMapper mapper;

    @Override
    public Optional<PhoneSubmission> find(UUID id) {
        return phones.findById(id.toString()).map(mapper::toDomain);
    }

    @Override
    public Optional<PhoneSubmission> findLatest(UUID processId) {
        return phones.findLatest(processId.toString()).map(mapper::toDomain);
    }

    @Override
    @Transactional
    public void add(PhoneSubmission submission) {
        phones.closeActive(submission.processId().toString(), submission.occurredAt());
        phones.saveAndFlush(new PhoneSubmissionEntity(submission));
    }

    @Override
    public List<PhoneSubmission> findUnpublished(Instant now) {
        return phones.findUnpublished(now).stream().map(mapper::toDomain).toList();
    }

    @Override
    @Transactional
    public void markPublished(UUID id, Instant now) {
        phones.markPublished(id.toString(), now);
    }
}
