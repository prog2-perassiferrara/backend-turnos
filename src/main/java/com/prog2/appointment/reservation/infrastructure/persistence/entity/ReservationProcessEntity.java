package com.prog2.appointment.reservation.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Estado JPA del proceso, separado del modelo de dominio. La conversión está en ReservationPersistenceMapper. */
@Entity
@Getter
@Setter
@Table(name = "reservation_process")
@NoArgsConstructor
public class ReservationProcessEntity {
    @Id
    private String id;

    @Column(name = "owner_id")
    private long ownerId;

    @Column(name = "professional_id")
    private long professionalId;

    @Column(name = "appointment_date")
    private LocalDate appointmentDate;

    @Column(name = "start_time")
    private LocalTime startTime;

    @Column(name = "patient_first_name")
    private String patientFirstName;

    @Column(name = "patient_last_name")
    private String patientLastName;

    @Column(name = "professional_first_name")
    private String professionalFirstName;

    @Column(name = "professional_last_name")
    private String professionalLastName;

    private String phase;

    @Column(name = "hold_id")
    private String holdId;

    @Column(name = "central_process_id")
    private String centralProcessId;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "request_event_id")
    private String requestEventId;

    @Column(name = "reservation_id")
    private Long reservationId;

    @Column(name = "reason_code")
    private String reasonCode;

    /** Hibernate la compara al guardar y rechaza la escritura si otra transacción modificó la fila. */
    @Version
    @Setter(AccessLevel.NONE)
    private Long version;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;
}
