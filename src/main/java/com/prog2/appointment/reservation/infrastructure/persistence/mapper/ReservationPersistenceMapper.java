package com.prog2.appointment.reservation.infrastructure.persistence.mapper;

import com.prog2.appointment.reservation.domain.enums.ReservationPhase;
import com.prog2.appointment.reservation.domain.model.HoldDetails;
import com.prog2.appointment.reservation.domain.model.PhoneSubmission;
import com.prog2.appointment.reservation.domain.model.ProfessionalName;
import com.prog2.appointment.reservation.domain.model.ReservationPatient;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.infrastructure.persistence.entity.PhoneSubmissionEntity;
import com.prog2.appointment.reservation.infrastructure.persistence.entity.ReservationProcessEntity;
import java.util.UUID;
import org.springframework.stereotype.Component;
import java.time.Instant;

/** Traduce entre el dominio y las entidades JPA de reservas. */
@Component
public class ReservationPersistenceMapper {
    public ReservationProcess toDomain(ReservationProcessEntity entity) {
        var hold = entity.getHoldId() == null ? null
                : new HoldDetails(entity.getHoldId(), entity.getCentralProcessId(), entity.getExpiresAt());
        return ReservationProcess.builder()
                .id(UUID.fromString(entity.getId()))
                .patient(new ReservationPatient(
                        entity.getOwnerId(), entity.getPatientFirstName(), entity.getPatientLastName()))
                .selection(new ReservationSelection(
                        entity.getProfessionalId(), entity.getAppointmentDate(), entity.getStartTime()))
                .phase(ReservationPhase.valueOf(entity.getPhase()))
                .hold(hold)
                .requestEventId(entity.getRequestEventId())
                .reservationId(entity.getReservationId())
                .reasonCode(entity.getReasonCode())
                .closedAt(entity.getClosedAt())
                .professionalName(ProfessionalName.from(
                        entity.getProfessionalFirstName(), entity.getProfessionalLastName()))
                .build();
    }

    public PhoneSubmission toDomain(PhoneSubmissionEntity entity) {
        return new PhoneSubmission(UUID.fromString(entity.getId()), UUID.fromString(entity.getProcessId()),
                entity.getCentralProcessId(), entity.getHoldId(), entity.getRequestEventId(),
                entity.getPhoneNumber(), entity.getOccurredAt(), entity.getExpiresAt());
    }

    /** @return fila nueva con la intención inicial; JPA asigna la versión al insertarla */
    public ReservationProcessEntity toEntity(ReservationProcess process, Instant now) {
        var entity = new ReservationProcessEntity();
        entity.setId(process.id().toString());
        entity.setOwnerId(process.patient().ownerId());
        entity.setPatientFirstName(process.patient().firstName());
        entity.setPatientLastName(process.patient().lastName());
        entity.setProfessionalId(process.selection().professionalId());
        entity.setAppointmentDate(process.selection().date());
        entity.setStartTime(process.selection().startTime());
        if (process.professionalName() != null) {
            entity.setProfessionalFirstName(process.professionalName().firstName());
            entity.setProfessionalLastName(process.professionalName().lastName());
        }
        entity.setCreatedAt(now);
        apply(entity, process, now);
        return entity;
    }

    /**
     * Copia a la fila cargada lo que puede cambiar. Se modifica esa misma instancia, y no una nueva, para que
     * JPA conserve la versión y detecte otra escritura simultánea. El dueño y la selección quedan fijos.
     */
    public void apply(ReservationProcessEntity entity, ReservationProcess process, Instant now) {
        entity.setPhase(process.phase().name());
        if (process.hold() != null) {
            entity.setHoldId(process.hold().holdId());
            entity.setCentralProcessId(process.hold().centralProcessId());
            entity.setExpiresAt(process.hold().expiresAt());
        }
        entity.setRequestEventId(process.requestEventId());
        entity.setReservationId(process.reservationId());
        entity.setReasonCode(process.reasonCode());
        entity.setClosedAt(process.closedAt());
        entity.setUpdatedAt(now);
    }

    public PhoneSubmissionEntity toEntity(PhoneSubmission phone) {
        return new PhoneSubmissionEntity(phone.id().toString(), phone.processId().toString(),
                phone.centralProcessId(), phone.holdId(), phone.requestEventId(), phone.phoneNumber(),
                phone.occurredAt(), phone.expiresAt(), null, null, null);
    }
}
