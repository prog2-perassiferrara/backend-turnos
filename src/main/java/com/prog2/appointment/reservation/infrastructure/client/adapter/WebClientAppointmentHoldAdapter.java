package com.prog2.appointment.reservation.infrastructure.client.adapter;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.HoldDetails;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.ports.out.AppointmentHoldGateway;
import com.prog2.appointment.reservation.infrastructure.client.dto.HoldResponse;
import java.util.Map;
import java.util.function.BiFunction;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

/** POST de hold y de confirmación inicial. Un timeout o un 5xx no prueba que la operación haya fallado. */
@Component
@RequiredArgsConstructor
public class WebClientAppointmentHoldAdapter implements AppointmentHoldGateway {
    private final WebClient centralClient;
    private final TechnicalAccessUseCase access;

    @Override
    public HoldDetails create(ReservationProcess process) {
        var slot = process.selection();
        var body = Map.<String, Object>of("professionalId", slot.professionalId(), "date", slot.date().toString(),
                "startTime", slot.startTime().toString(),
                "externalPatientId", process.patient().externalPatientId());
        var response = post("/api/appointment-holds", body, 201,
                ReservationFailure.HOLD_CREATION_UNCERTAIN, WebClientAppointmentHoldAdapter::createRejection);
        try {
            return new HoldDetails(response.holdId(), response.reservationProcessId(), response.expiresAt());
        } catch (IllegalArgumentException | NullPointerException _) {
            throw new ReservationGatewayException(ReservationFailure.HOLD_CREATION_UNCERTAIN, false);
        }
    }

    @Override
    public void confirm(ReservationProcess process) {
        var patient = process.patient();
        var body = Map.<String, Object>of("externalPatientId", patient.externalPatientId(),
                "patientFirstName", patient.firstName(), "patientLastName", patient.lastName());
        var response = post("/api/appointment-holds/" + process.hold().holdId() + "/confirm", body, 202,
                ReservationFailure.CONFIRMATION_UNCERTAIN, WebClientAppointmentHoldAdapter::confirmRejection);
        if (!process.hold().centralProcessId().equals(response.reservationProcessId())) {
            throw new ReservationGatewayException(ReservationFailure.CONFIRMATION_UNCERTAIN, false);
        }
    }

    /** @param uncertain motivo si no se pudo conocer el resultado */
    private HoldResponse post(String path, Map<String, Object> body, int accepted, ReservationFailure uncertain,
            BiFunction<Integer, String, ReservationFailure> rejection) {
        var token = token();
        try {
            var result = centralClient.post().uri(path).headers(headers -> headers.setBearerAuth(token))
                    .bodyValue(body)
                    .exchangeToMono(response -> response.statusCode().value() == accepted
                            ? response.bodyToMono(HoldResponse.class)
                            : HttpTransport.failure(response, (status, code) -> {
                                if (status == 401) access.reject(token);
                                return failure(rejection.apply(status, code), uncertain);
                            }))
                    .block(HttpTransport.MAX_WAIT);
            if (result != null) return result;
        } catch (ReservationGatewayException failure) {
            throw failure;
        } catch (RuntimeException _) {
            // Timeout, corte o cuerpo ilegible: el resultado no se conoce.
        }
        throw new ReservationGatewayException(uncertain, false);
    }

    /** @param rejected motivo del rechazo, o null si el resultado no se conoce */
    private static ReservationGatewayException failure(ReservationFailure rejected, ReservationFailure uncertain) {
        return rejected == null ? new ReservationGatewayException(uncertain, false)
                : new ReservationGatewayException(rejected, true);
    }

    private String token() {
        try {
            return access.getToken();
        } catch (TechnicalAccessUnavailableException _) {
            throw new ReservationGatewayException(ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE, false);
        }
    }

    /** @return motivo del rechazo, o null si la respuesta no permite conocer el resultado */
    private static ReservationFailure createRejection(int status, String code) {
        return switch (status) {
            case 401, 403 -> ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE;
            case 400, 404 -> ReservationFailure.INVALID_RESERVATION_SELECTION;
            case 409 -> ReservationFailure.SLOT_NOT_AVAILABLE;
            default -> null;
        };
    }

    private static ReservationFailure confirmRejection(int status, String code) {
        if ("HOLD_EXPIRED".equals(code)) return ReservationFailure.HOLD_EXPIRED;
        if ("SLOT_ALREADY_RESERVED".equals(code)) return ReservationFailure.SLOT_NOT_AVAILABLE;
        // Cátedra ya la había aceptado: el resultado se conoce por Kafka o por la recuperación.
        if ("RESERVATION_PROCESS_ALREADY_CONFIRMED".equals(code)) return null;
        return switch (status) {
            case 401 -> ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE;
            case 400, 403, 404, 409 -> ReservationFailure.CONFIRMATION_REJECTED;
            default -> null;
        };
    }
}
