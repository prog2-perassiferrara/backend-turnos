package com.prog2.appointment.availability.infrastructure.client.adapter;

import lombok.RequiredArgsConstructor;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.Objects;
import java.util.Optional;
import com.prog2.appointment.availability.domain.enums.AvailabilityFailure;
import com.prog2.appointment.availability.domain.exception.AvailabilityGatewayException;
import com.prog2.appointment.availability.domain.model.ProfessionalAgenda;
import com.prog2.appointment.availability.domain.model.WeeklySchedule;
import com.prog2.appointment.availability.domain.ports.out.ProfessionalAgendaGateway;
import com.prog2.appointment.infrastructure.client.HttpTransport;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import com.prog2.appointment.availability.infrastructure.client.dto.ProfessionalAgendaResponse;
import com.prog2.appointment.infrastructure.security.jwt.ServiceTokenIssuer;

/** Pide a Catálogo la agenda del profesional. Solo la acepta si Catálogo informa que está vigente. */
@Component
@RequiredArgsConstructor
public class WebClientProfessionalAgendaAdapter implements ProfessionalAgendaGateway {
    private final WebClient catalogClient;
    private final ServiceTokenIssuer issuer;

    @Override
    public Optional<ProfessionalAgenda> find(long professionalId) {
        try {
            var response = catalogClient.get().uri("/api/internal/catalog/professionals/{id}", professionalId)
                    .headers(headers -> headers.setBearerAuth(issuer.issue()))
                    .exchangeToMono(reply -> reply.statusCode().value() == 200
                            ? reply.bodyToMono(ProfessionalAgendaResponse.class)
                            : HttpTransport.<ProfessionalAgendaResponse>failure(reply, (status, code) ->
                                    new AvailabilityGatewayException(classify(status, code))))
                    .blockOptional(HttpTransport.MAX_WAIT).orElseThrow();
            return Optional.of(toDomain(response, professionalId));
        } catch (AvailabilityGatewayException failure) {
            if (failure.failure() == AvailabilityFailure.PROFESSIONAL_NOT_FOUND) {
                return Optional.empty();
            }
            throw failure;
        } catch (RuntimeException _) {
            // Sin causa encadenada: podría contener el destino o parte del cuerpo.
            throw new AvailabilityGatewayException(AvailabilityFailure.CATALOG_UNAVAILABLE);
        }
    }

    private static ProfessionalAgenda toDomain(ProfessionalAgendaResponse response, long id) {
        var catalog = Objects.requireNonNull(response.catalog());
        if (!"CURRENT".equals(Objects.requireNonNull(catalog.state()))) {
            throw new AvailabilityGatewayException(AvailabilityFailure.CATALOG_NOT_CURRENT);
        }
        if (!Boolean.TRUE.equals(catalog.copyAvailable()) || catalog.appliedVersion() == null
                || catalog.appliedVersion() < 0 || !catalog.appliedVersion().equals(catalog.observedVersion())
                || catalog.lastCheckedAt() == null || catalog.evaluatedAt() == null
                || catalog.lastCheckedAt().isAfter(catalog.evaluatedAt())) {
            throw new IllegalArgumentException("Inconsistent catalog metadata");
        }
        var professional = Objects.requireNonNull(response.professional());
        if (!Long.valueOf(id).equals(professional.id()) || professional.enabled() == null) {
            throw new IllegalArgumentException("Inconsistent professional");
        }
        var schedules = response.weeklySchedules().stream().map(schedule -> {
            if (!Long.valueOf(id).equals(schedule.professionalId()) || schedule.enabled() == null) {
                throw new IllegalArgumentException("Inconsistent weekly schedule");
            }
            return new WeeklySchedule(DayOfWeek.valueOf(schedule.dayOfWeek()), LocalTime.parse(schedule.startTime()),
                    LocalTime.parse(schedule.endTime()), schedule.slotDurationMinutes(), schedule.enabled());
        }).toList();
        return new ProfessionalAgenda(id, professional.enabled(), schedules,
                professional.firstName(), professional.lastName());
    }

    private static AvailabilityFailure classify(int status, String code) {
        if (status == 404 && "PROFESSIONAL_NOT_FOUND".equals(code)) {
            return AvailabilityFailure.PROFESSIONAL_NOT_FOUND;
        }
        if (status == 503 && "CATALOG_NOT_CURRENT".equals(code)) {
            return AvailabilityFailure.CATALOG_NOT_CURRENT;
        }
        return AvailabilityFailure.CATALOG_UNAVAILABLE;
    }
}
