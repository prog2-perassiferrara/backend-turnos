package com.prog2.appointment.availability.domain.ports.in;

import java.time.LocalDate;
import java.util.List;
import com.prog2.appointment.availability.domain.model.AppointmentOccupancy;

/** Lee las ocupaciones informadas por cátedra, incluso si un hold parece vencido localmente. */
public interface GetAppointmentOccupanciesUseCase {
    List<AppointmentOccupancy> get(long professionalId, LocalDate date);
}
