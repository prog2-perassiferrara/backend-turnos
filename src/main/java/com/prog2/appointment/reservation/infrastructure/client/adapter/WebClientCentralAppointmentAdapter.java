package com.prog2.appointment.reservation.infrastructure.client.adapter;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import com.prog2.appointment.reservation.domain.enums.CentralAppointmentState;
import com.prog2.appointment.reservation.domain.enums.ReservationFailure;
import com.prog2.appointment.reservation.domain.exception.ReservationGatewayException;
import com.prog2.appointment.reservation.domain.model.CentralAppointment;
import com.prog2.appointment.reservation.domain.model.ReservationProcess;
import com.prog2.appointment.reservation.domain.model.ReservationSelection;
import com.prog2.appointment.reservation.domain.ports.out.CentralAppointmentGateway;
import com.prog2.appointment.reservation.infrastructure.client.dto.CancellationResponse;
import com.prog2.appointment.reservation.infrastructure.client.dto.CentralAppointmentResponse;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

/** Consulta y cancela reservas en cátedra. No usa filtros de fecha porque hoy responden 500. */
@Component
@RequiredArgsConstructor
public class WebClientCentralAppointmentAdapter implements CentralAppointmentGateway {
    private static final int PAGE_SIZE = 100;
    private static final int MAX_PAGES = 5;
    private final WebClient centralClient;
    private final TechnicalAccessUseCase access;

    @Override
    public Optional<CentralAppointment> find(ReservationProcess process) {
        try {
            var token = access.getToken();
            for (int page = 0; page < MAX_PAGES; page++) {
                var rows = readPage(process.patient().externalPatientId(), page, token);
                var match = Stream.of(rows)
                        .filter(row -> process.hold().centralProcessId().equals(row.reservationProcessId()))
                        .findFirst();
                if (match.isPresent()) return match.map(WebClientCentralAppointmentAdapter::toDomain);
                if (rows.length < PAGE_SIZE) return Optional.empty();
            }
        } catch (RuntimeException _) {
            throw unavailable();
        }
        // Quedaron páginas sin leer: no se puede afirmar que la reserva no exista.
        throw unavailable();
    }

    private CentralAppointmentResponse[] readPage(String patient, int page, String token) {
        return centralClient.get()
                .uri(uri -> uri.path("/api/appointments").queryParam("externalPatientId", patient)
                        .queryParam("page", page).queryParam("size", PAGE_SIZE).build())
                .headers(headers -> headers.setBearerAuth(token))
                .exchangeToMono(response -> response.statusCode().value() == 200
                        ? response.bodyToMono(CentralAppointmentResponse[].class)
                        : HttpTransport.<CentralAppointmentResponse[]>failure(response, (status, _) -> {
                            if (status == 401) access.reject(token);
                            return unavailable();
                        }))
                .blockOptional(HttpTransport.MAX_WAIT).orElseThrow();
    }

    private static CentralAppointment toDomain(CentralAppointmentResponse row) {
        return new CentralAppointment(row.reservationProcessId(), row.externalPatientId(),
                new ReservationSelection(row.professionalId(), row.appointmentDate(), row.startTime()),
                row.reservationId(), CentralAppointmentState.valueOf(row.status()));
    }

    @Override
    public void cancel(ReservationProcess process) {
        var processId = process.hold().centralProcessId();
        try {
            var token = access.getToken();
            var result = centralClient.post().uri("/api/appointments/{id}/cancel", processId)
                    .headers(headers -> headers.setBearerAuth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .exchangeToMono(response -> response.statusCode().value() == 200
                            ? response.bodyToMono(CancellationResponse.class)
                            : HttpTransport.<CancellationResponse>failure(response, (status, _) -> {
                                if (status == 401) {
                                    access.reject(token);
                                    return new ReservationGatewayException(
                                            ReservationFailure.TECHNICAL_INTEGRATION_UNAVAILABLE, false);
                                }
                                boolean rejected = status >= 400 && status < 500;
                                return new ReservationGatewayException(rejected
                                        ? ReservationFailure.CANCELLATION_REJECTED
                                        : ReservationFailure.CANCELLATION_UNCERTAIN, rejected);
                            }))
                    .block(HttpTransport.MAX_WAIT);
            if (result != null && "CANCELLED".equals(result.status())
                    && processId.equals(result.reservationProcessId())) return;
        } catch (ReservationGatewayException failure) {
            throw failure;
        } catch (RuntimeException _) {
            // Timeout, corte o acceso técnico no disponible: el resultado no se conoce.
        }
        throw new ReservationGatewayException(ReservationFailure.CANCELLATION_UNCERTAIN, false);
    }

    private static ReservationGatewayException unavailable() {
        return new ReservationGatewayException(ReservationFailure.APPOINTMENT_STATUS_UNAVAILABLE, false);
    }
}
