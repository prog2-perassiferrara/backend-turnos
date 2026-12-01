package com.prog2.appointment.availability.infrastructure.client.adapter;

import lombok.RequiredArgsConstructor;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import com.prog2.appointment.availability.domain.enums.AvailabilityFailure;
import com.prog2.appointment.availability.domain.enums.OccupancyStatus;
import com.prog2.appointment.availability.domain.exception.AvailabilityGatewayException;
import com.prog2.appointment.availability.domain.model.AppointmentOccupancy;
import com.prog2.appointment.availability.domain.ports.out.AppointmentOccupanciesGateway;
import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import com.prog2.appointment.availability.infrastructure.client.dto.AppointmentOccupanciesResponse;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;

/** Consulta en cátedra las horas confirmadas o bloqueadas de un profesional en una fecha. */
@Component
@RequiredArgsConstructor
public class WebClientAppointmentOccupanciesAdapter implements AppointmentOccupanciesGateway {
    private final WebClient centralClient;
    private final TechnicalAccessUseCase access;

    @Override
    public List<AppointmentOccupancy> get(long professionalId, LocalDate date) {
        try {
            var token = access.getToken();
            var response = centralClient.get()
                    .uri("/api/appointment-occupancies?professionalId={id}&from={from}&to={to}",
                            professionalId, date, date)
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchangeToMono(reply -> reply.statusCode().value() == 200
                            ? reply.bodyToMono(AppointmentOccupanciesResponse.class)
                            : HttpTransport.<AppointmentOccupanciesResponse>failure(reply, (status, code) -> {
                                if (status == 401) access.reject(token);
                                return new AvailabilityGatewayException(classify(status, code));
                            }))
                    .blockOptional(HttpTransport.MAX_WAIT).orElseThrow();
            return toDomain(response, professionalId, date);
        } catch (AvailabilityGatewayException failure) {
            throw failure;
        } catch (TechnicalAccessUnavailableException _) {
            throw new AvailabilityGatewayException(AvailabilityFailure.TECHNICAL_INTEGRATION_UNAVAILABLE);
        } catch (RuntimeException _) {
            // Sin causa encadenada: podría contener el destino o parte del cuerpo.
            throw new AvailabilityGatewayException(AvailabilityFailure.OCCUPANCIES_UNAVAILABLE);
        }
    }

    private static List<AppointmentOccupancy> toDomain(AppointmentOccupanciesResponse response, long id, LocalDate date) {
        if (!Long.valueOf(id).equals(response.professionalId()) || !date.equals(response.from())
                || !date.equals(response.to())) {
            throw new IllegalArgumentException("Inconsistent occupancy range");
        }
        return response.occupancies().stream().map(position -> {
            if (!date.equals(position.date())) {
                throw new IllegalArgumentException("Inconsistent occupancy date");
            }
            var time = LocalTime.parse(position.startTime());
            var status = OccupancyStatus.valueOf(position.status());
            if (time.getNano() != 0 || (status == OccupancyStatus.CONFIRMED && position.expiresAt() != null)) {
                throw new IllegalArgumentException("Inconsistent occupancy details");
            }
            return new AppointmentOccupancy(position.date(), time, status, position.expiresAt());
        }).toList();
    }

    private static AvailabilityFailure classify(int status, String code) {
        return status == 401 || "STUDENT_INTEGRATION_NOT_FOUND".equals(code)
                ? AvailabilityFailure.TECHNICAL_INTEGRATION_UNAVAILABLE
                : AvailabilityFailure.OCCUPANCIES_UNAVAILABLE;
    }
}
