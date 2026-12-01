package com.prog2.appointment.integration.domain.exception;

/** No hay un JWT técnico utilizable. No conserva la respuesta que lo causó. */
public final class TechnicalAccessUnavailableException extends RuntimeException {
    public TechnicalAccessUnavailableException(String reason) {
        super(reason);
    }
}
