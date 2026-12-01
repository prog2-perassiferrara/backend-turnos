package com.prog2.appointment.infrastructure.security.jwt;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

/** Firma el JWT de servicio que identifica a Turnos ante Catálogo. No representa a ningún usuario. */
@Component
@RequiredArgsConstructor
public class ServiceTokenIssuer {
    private final JwtEncoder encoder;
    private final Clock clock;

    /** @return JWT de cinco minutos, para una sola consulta */
    public String issue() {
        var issued = clock.instant();
        var claims = JwtClaimsSet.builder().issuer("backend-turnos").subject("backend-turnos")
                .audience(List.of("catalog")).issuedAt(issued).expiresAt(issued.plus(Duration.ofMinutes(5)))
                .claim("token_use", "service").claim("auth", "ROLE_CATALOG_INTEGRATION").build();
        var header = JwsHeader.with(SignatureAlgorithm.RS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }
}
