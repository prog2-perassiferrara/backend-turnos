package com.prog2.appointment.reservation.infrastructure.client.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Respuesta de cancelación. Los campos adicionales se ignoran. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CancellationResponse(String reservationProcessId, String status) {}
