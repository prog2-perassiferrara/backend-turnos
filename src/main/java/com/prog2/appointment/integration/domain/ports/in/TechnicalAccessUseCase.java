package com.prog2.appointment.integration.domain.ports.in;

/** Acceso técnico a cátedra. El JWT es un secreto entre backends y nunca llega a Android. */
public interface TechnicalAccessUseCase {
    /**
     * @return JWT técnico vigente
     * @throws com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException
     *     si no se puede obtener
     */
    String getToken();

    /** Descarta el token que cátedra rechazó, salvo que ya se haya reemplazado por otro. */
    void reject(String token);
}
