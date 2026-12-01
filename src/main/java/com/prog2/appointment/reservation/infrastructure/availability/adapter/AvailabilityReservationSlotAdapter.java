package com.prog2.appointment.reservation.infrastructure.availability.adapter;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import com.prog2.appointment.availability.domain.enums.AvailabilityFailure;
import com.prog2.appointment.availability.domain.exception.AvailabilityGatewayException;
import com.prog2.appointment.availability.domain.ports.in.GetAvailabilityUseCase;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.domain.model.ProfessionalName;
import com.prog2.appointment.reservation.domain.ports.out.ReservableSlotGateway;

/**
 * Reutiliza la consulta pública de disponibilidad para comprobar que la hora siga libre.
 */
@Component
@RequiredArgsConstructor
public final class AvailabilityReservationSlotAdapter implements ReservableSlotGateway {
    private final GetAvailabilityUseCase availability;

    @Override
    public ProfessionalName verify(ReservationSelection selection) {
        try {
            var result = availability.get(selection.professionalId(), selection.date());
            if (!result.availableStartTimes().contains(selection.startTime())) {
                throw new ReservationGatewayException(
                        ReservationFailure.SLOT_NOT_AVAILABLE, true);
            }
            return ProfessionalName.from(result.firstName(), result.lastName());
        } catch (AvailabilityGatewayException unavailable) {
            throw new ReservationGatewayException(reason(unavailable.failure()), false);
        } catch (IllegalArgumentException _) {
            throw new ReservationGatewayException(
                    ReservationFailure.INVALID_RESERVATION_SELECTION, true);
        }
    }

    /** Distingue qué dependencia falló: Catálogo, las ocupaciones o el acceso técnico. */
    private static ReservationFailure reason(AvailabilityFailure failure) {
        return switch (failure) {
            case OCCUPANCIES_UNAVAILABLE -> ReservationFailure.OCCUPANCIES_UNAVAILABLE;
            case TECHNICAL_INTEGRATION_UNAVAILABLE -> ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE;
            default -> ReservationFailure.CATALOG_UNAVAILABLE;
        };
    }
}
