package com.prog2.appointment.availability.infrastructure.client.mapper;

import com.prog2.appointment.availability.domain.enums.AvailabilityFailure;
import com.prog2.appointment.availability.domain.enums.OccupancyStatus;
import com.prog2.appointment.availability.domain.exception.AvailabilityGatewayException;
import com.prog2.appointment.availability.domain.model.AppointmentOccupancy;
import com.prog2.appointment.availability.domain.model.ProfessionalAgenda;
import com.prog2.appointment.availability.domain.model.WeeklySchedule;
import com.prog2.appointment.availability.infrastructure.client.dto.AppointmentOccupanciesResponse;
import com.prog2.appointment.availability.infrastructure.client.dto.ProfessionalAgendaResponse;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Traduce las respuestas de Catálogo y de cátedra al dominio, validando que correspondan a lo pedido. */
@Component
public class AvailabilityClientMapper {
    public ProfessionalAgenda toDomain(ProfessionalAgendaResponse response, long id) {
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

    public List<AppointmentOccupancy> toDomain(AppointmentOccupanciesResponse response, long id, LocalDate date) {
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
}
