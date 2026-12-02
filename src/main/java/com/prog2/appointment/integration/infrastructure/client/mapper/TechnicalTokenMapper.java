package com.prog2.appointment.integration.infrastructure.client.mapper;

import com.nimbusds.jwt.JWTParser;
import com.prog2.appointment.integration.domain.model.TechnicalToken;
import java.text.ParseException;
import org.springframework.stereotype.Component;

/** Traduce el JWT técnico recibido de Catálogo al dominio, con su vencimiento. */
@Component
public class TechnicalTokenMapper {
    /** Lee el vencimiento sin verificar la firma: quien valida el JWT técnico es cátedra. */
    public TechnicalToken toDomain(String token) throws ParseException {
        var expiration = JWTParser.parse(token).getJWTClaimsSet().getExpirationTime();
        return new TechnicalToken(token, expiration == null ? null : expiration.toInstant());
    }
}
