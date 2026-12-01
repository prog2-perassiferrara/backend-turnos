package com.prog2.appointment.reservation.infrastructure.persistence.entity;

import com.prog2.appointment.reservation.domain.model.ReservationProcess;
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

/** Estado JPA del proceso, separado del modelo de dominio. */
@Entity
@Getter
@Table(name = "reservation_process")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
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
    private Long version;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Column(name = "created_at")
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    public ReservationProcessEntity(ReservationProcess process, Instant now) {
        id = process.id().toString();
        ownerId = process.patient().ownerId();
        patientFirstName = process.patient().firstName();
        patientLastName = process.patient().lastName();
        professionalId = process.selection().professionalId();
        appointmentDate = process.selection().date();
        startTime = process.selection().startTime();
        if (process.professionalName() != null) {
            professionalFirstName = process.professionalName().firstName();
            professionalLastName = process.professionalName().lastName();
        }
        createdAt = now;
        apply(process, now);
    }

    /** Copia solo lo que puede cambiar. El dueño y la selección quedan fijos desde el inicio. */
    public void apply(ReservationProcess process, Instant now) {
        phase = process.phase().name();
        if (process.hold() != null) {
            holdId = process.hold().holdId();
            centralProcessId = process.hold().centralProcessId();
            expiresAt = process.hold().expiresAt();
        }
        requestEventId = process.requestEventId();
        reservationId = process.reservationId();
        reasonCode = process.reasonCode();
        closedAt = process.closedAt();
        updatedAt = now;
    }
}
