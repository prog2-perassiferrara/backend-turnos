package com.prog2.appointment.integration.infrastructure.client.adapter;

import com.nimbusds.jwt.JWTParser;
import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.infrastructure.security.jwt.ServiceTokenIssuer;
import com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException;
import com.prog2.appointment.integration.domain.model.TechnicalToken;
import com.prog2.appointment.integration.domain.ports.out.CatalogTechnicalTokenGateway;
import com.prog2.appointment.integration.infrastructure.client.dto.TechnicalTokenResponse;
import java.text.ParseException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

/** Pide el JWT técnico a Catálogo, con un JWT de servicio firmado para la consulta. */
@Component
@RequiredArgsConstructor
public class WebClientCatalogTechnicalTokenAdapter implements CatalogTechnicalTokenGateway {
    private final WebClient catalogClient;
    private final ServiceTokenIssuer issuer;

    @Override
    public TechnicalToken fetchToken() {
        try {
            var response = catalogClient.get().uri("/api/internal/catedra/token")
                    .headers(headers -> headers.setBearerAuth(issuer.issue()))
                    .retrieve().bodyToMono(TechnicalTokenResponse.class)
                    .blockOptional(HttpTransport.MAX_WAIT).orElseThrow();
            return toDomain(response.idToken());
        } catch (ParseException | RuntimeException _) {
            // Sin causa encadenada: podría contener el cuerpo con el JWT.
            throw new TechnicalAccessUnavailableException("CATALOG_TOKEN_UNAVAILABLE");
        }
    }

    /** Lee el vencimiento sin verificar la firma: quien valida el JWT técnico es cátedra. */
    private static TechnicalToken toDomain(String token) throws ParseException {
        var expiration = JWTParser.parse(token).getJWTClaimsSet().getExpirationTime();
        return new TechnicalToken(token, expiration == null ? null : expiration.toInstant());
    }
}
