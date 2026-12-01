package com.prog2.appointment.integration.infrastructure.startup;

import com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException;
import com.prog2.appointment.integration.domain.ports.in.TechnicalAccessUseCase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Obtiene el acceso al arrancar. Si falla, se vuelve a intentar cuando alguien lo necesite. */
@Slf4j
@Component
@RequiredArgsConstructor
public class TechnicalAccessInitializer {
    private final TechnicalAccessUseCase access;

    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        try {
            access.getToken();
            log.info("Technical access available");
        } catch (TechnicalAccessUnavailableException failure) {
            log.warn("Technical access unavailable: {}", failure.getMessage());
        }
    }
}
