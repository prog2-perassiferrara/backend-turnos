package com.prog2.appointment.reservation.infrastructure.persistence.entity;

import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Fila del outbox. El contenido no cambia, solo se registran su publicación y su cierre. */
@Entity
@Getter
@Table(name = "reservation_phone_submission")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PhoneSubmissionEntity {
    @Id
    private String id;

    @Column(name = "process_id")
    private String processId;

    @Column(name = "central_process_id")
    private String centralProcessId;

    @Column(name = "hold_id")
    private String holdId;

    @Column(name = "request_event_id")
    private String requestEventId;

    @Column(name = "phone_number")
    private String phoneNumber;

    @Column(name = "occurred_at")
    private Instant occurredAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    public PhoneSubmissionEntity(PhoneSubmission phone) {
        id = phone.id().toString();
        processId = phone.processId().toString();
        centralProcessId = phone.centralProcessId();
        holdId = phone.holdId();
        requestEventId = phone.requestEventId();
        phoneNumber = phone.phoneNumber();
        occurredAt = phone.occurredAt();
        expiresAt = phone.expiresAt();
    }
}
