package com.prog2.appointment.infrastructure.config;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.RSAPrivateCrtKey;
import org.springframework.core.env.Environment;
import org.springframework.security.converter.RsaKeyConverters;

/** Configuración externa compartida; no imprime rutas sensibles ni material de firma. */
public record TechnicalAccessProperties(URI catalogBaseUrl, URI centralBaseUrl, String expectedGroup,
        RSAPrivateCrtKey privateKey) {
    public static final String PRIVATE_KEY_PATH = "JWT_PRIVATE_KEY_PATH";

    /**
     * @param environment propiedades del proceso; no lee archivos .env
     * @return configuración completa con la privada RSA PKCS#8 externa
     * @throws IllegalArgumentException si falta una variable o la privada no se puede leer
     */
    public static TechnicalAccessProperties from(Environment environment) {
        return new TechnicalAccessProperties(
                URI.create(required(environment, "CATALOG_BASE_URL")),
                URI.create(required(environment, "CATEDRA_BASE_URL")),
                required(environment, "CATEDRA_GROUP_ID"),
                readPrivateKey(required(environment, PRIVATE_KEY_PATH)));
    }

    private static String required(Environment environment, String name) {
        String value = environment.getProperty(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Required integration setting is missing or blank: " + name);
        }
        return value;
    }

    private static RSAPrivateCrtKey readPrivateKey(String location) {
        try (var input = Files.newInputStream(Path.of(location))) {
            return (RSAPrivateCrtKey) RsaKeyConverters.pkcs8().convert(input);
        } catch (IOException | RuntimeException _) {
            // Nunca encadenar excepciones de parsing: pueden contener parte del secreto leído.
            throw new IllegalArgumentException("Invalid " + PRIVATE_KEY_PATH);
        }
    }

    @Override
    public String toString() {
        return "TechnicalAccessProperties[REDACTED]";
    }
}
