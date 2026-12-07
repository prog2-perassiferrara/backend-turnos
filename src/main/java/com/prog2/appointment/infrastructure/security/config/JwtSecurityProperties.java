package com.prog2.appointment.infrastructure.security.config;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.core.env.Environment;
import com.prog2.appointment.infrastructure.config.TechnicalAccessProperties;

/**
 * Confianza JWT local y orígenes web explícitos; no descarga claves ni conserva la privada.
 * La privada la lee la configuración compartida y solo se usa para derivar su pública.
 * @param publicKey pública correspondiente a la privada externa de Turnos
 * @param allowedOrigins orígenes CORS, vacíos por defecto
 */
public record JwtSecurityProperties(RSAPublicKey publicKey, List<String> allowedOrigins) {

    public JwtSecurityProperties {
        allowedOrigins = List.copyOf(allowedOrigins);
    }

    /**
     * @param access configuración compartida con la privada RSA
     * @param environment propiedades del proceso, sin leer archivos .env
     * @return pública local y orígenes configurados
     * @throws BeanCreationException si la pública no puede construirse
     */
    public static JwtSecurityProperties from(TechnicalAccessProperties access, Environment environment) {
        try {
            var privateKey = access.privateKey();
            var publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
                    new RSAPublicKeySpec(privateKey.getModulus(), privateKey.getPublicExponent()));
            return new JwtSecurityProperties(publicKey,
                    readOrigins(environment.getProperty("CORS_ALLOWED_ORIGINS", "")));
        } catch (GeneralSecurityException _) {
            // No adjuntar la causa: puede contener datos de configuración privados.
            throw new BeanCreationException("Invalid security setting: " + TechnicalAccessProperties.PRIVATE_KEY_PATH);
        }
    }

    private static List<String> readOrigins(String configured) {
        return configured.isBlank() ? List.of()
                : Arrays.stream(configured.split(",")).map(String::trim).toList();
    }

    @Override
    public String toString() {
        return "JwtSecurityProperties[publicKey=RSA, allowedOriginCount=" + allowedOrigins.size() + "]";
    }
}
