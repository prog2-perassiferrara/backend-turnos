package com.prog2.appointment.integration.application.usecases;

import com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException;
import com.prog2.appointment.integration.domain.model.TechnicalToken;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import com.prog2.appointment.integration.domain.ports.out.CatalogTechnicalTokenGateway;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Conserva el JWT técnico en memoria y se lo pide a Catálogo solo si falta o venció. Así, Turnos puede
 * seguir operando con cátedra aunque Catálogo se caiga después.
 */
@Component
@RequiredArgsConstructor
public class TechnicalAccessUseCaseImpl implements TechnicalAccessUseCase {
    private final CatalogTechnicalTokenGateway catalog;
    private final Clock clock;
    private TechnicalToken current;

    @Override
    public synchronized String getToken() {
        if (current == null || !current.isUsableAt(clock.instant())) {
            current = null;
            var token = catalog.fetchToken();
            if (!token.isUsableAt(clock.instant())) {
                throw new TechnicalAccessUnavailableException("TECHNICAL_TOKEN_EXPIRED");
            }
            current = token;
        }
        return current.value();
    }

    @Override
    public synchronized void reject(String token) {
        if (current != null && current.value().equals(token)) current = null;
    }
}
