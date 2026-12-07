package com.prog2.appointment.reservation.infrastructure.messaging.mapper;

import com.prog2.appointment.infrastructure.config.TechnicalAccessProperties;
import com.prog2.appointment.reservation.domain.enums.ReservationActionType;
import com.prog2.appointment.reservation.domain.model.HoldDetails;
import com.prog2.appointment.reservation.domain.model.ReservationAction;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.infrastructure.messaging.dto.ReservationActionEvent;
import java.time.LocalTime;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** Pasa un evento de cátedra al dominio si cumple el contrato v1; si no, devuelve vacío. */
@Component
public class ReservationActionMapper {
    private final String group;

    public ReservationActionMapper(TechnicalAccessProperties properties) {
        this.group = properties.expectedGroup();
    }

    /**
     * @param key clave del mensaje, que debe ser el proceso al que se refiere
     * @return acción validada o vacío para mensajes que no cumplen el contrato
     */
    public Optional<ReservationAction> toDomain(String key, ReservationActionEvent event) {
        try {
            if (event == null
                    || !Integer.valueOf(1).equals(event.schemaVersion())
                    || event.occurredAt() == null
                    || !HoldDetails.identifier(event.eventType())
                    || !event.reservationProcessId().equals(key)
                    || event.groupId() != null && !group.equals(event.groupId())) {
                return Optional.empty();
            }
            var type = type(event.eventType());
            var correlation = new ReservationAction.Correlation(
                    event.eventId(), event.reservationProcessId(), event.holdId(), event.requestEventId());
            var selection = selection(event, type);
            if ((type == ReservationActionType.CONFIRMED
                            || type == ReservationActionType.EXPIRED
                            || type == ReservationActionType.INVALID
                            || type == ReservationActionType.PHONE_REJECTED)
                    && !HoldDetails.identifier(event.requestEventId())) {
                return Optional.empty();
            }
            return Optional.of(new ReservationAction(
                    type, correlation, event.expiresAt(), event.reservationId(), selection));
        } catch (RuntimeException _) {
            return Optional.empty();
        }
    }

    private ReservationSelection selection(ReservationActionEvent event, ReservationActionType type) {
        if (type == ReservationActionType.PHONE_REJECTED
                && (!group.equals(event.groupId())
                        || event.expiresAt() == null
                        || !HoldDetails.identifier(event.reason()))) {
            throw new IllegalArgumentException();
        }
        if (type == ReservationActionType.PHONE_REQUESTED
                && (event.expiresAt() == null || !"PHONE_NUMBER".equals(event.requiredField()))) {
            throw new IllegalArgumentException();
        }
        if (type != ReservationActionType.CONFIRMED && type != ReservationActionType.CANCELLED) {
            return null;
        }
        String status = type == ReservationActionType.CONFIRMED ? "CONFIRMED" : "CANCELLED";
        if (!group.equals(event.groupId())
                || event.reservationId() == null
                || event.reservationId() <= 0
                || !status.equals(event.status())) {
            throw new IllegalArgumentException();
        }
        return new ReservationSelection(
                event.professionalId(), event.date(), LocalTime.parse(event.startTime()));
    }

    private static ReservationActionType type(String eventType) {
        return switch (eventType) {
            case "AdditionalInformationRequested" -> ReservationActionType.PHONE_REQUESTED;
            case "AdditionalInformationRejected" -> ReservationActionType.PHONE_REJECTED;
            case "AppointmentProcessExpired" -> ReservationActionType.EXPIRED;
            case "AppointmentProcessInvalid" -> ReservationActionType.INVALID;
            case "AppointmentConfirmed" -> ReservationActionType.CONFIRMED;
            case "AppointmentCancelled" -> ReservationActionType.CANCELLED;
            default -> ReservationActionType.OTHER;
        };
    }
}
