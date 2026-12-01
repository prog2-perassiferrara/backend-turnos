package com.prog2.appointment.integration.domain.ports.out;

import com.prog2.appointment.integration.domain.model.TechnicalToken;

/** Entrega protegida del JWT técnico por parte de Catálogo, que inicia la sesión ante cátedra. */
public interface CatalogTechnicalTokenGateway {
    /**
     * @throws com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException
     *     si Catálogo no responde o no tiene un token
     */
    TechnicalToken fetchToken();
}
