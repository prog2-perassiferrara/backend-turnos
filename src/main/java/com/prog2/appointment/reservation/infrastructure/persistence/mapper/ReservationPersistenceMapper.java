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

/** Traduce las entidades JPA al dominio. */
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
}
