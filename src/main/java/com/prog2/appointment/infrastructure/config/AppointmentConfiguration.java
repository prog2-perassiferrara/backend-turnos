package com.prog2.appointment.infrastructure.config;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.reactive.function.client.WebClient;

/** Objetos de librerías y configuración compartida. Las clases propias se descubren con @Component. */
@Configuration(proxyBeanMethods = false)
public class AppointmentConfiguration {
    @Bean
    TechnicalAccessProperties technicalAccessProperties(Environment environment) {
        return TechnicalAccessProperties.from(environment);
    }

    /** Reloj en la zona de atención. Los instantes siguen siendo UTC. */
    @Bean
    Clock clock(@Value("${app.time-zone}") ZoneId zone) {
        return Clock.system(zone);
    }

    @Bean
    WebClient centralClient(TechnicalAccessProperties properties, @Value("${app.http-timeout}") Duration timeout) {
        return HttpTransport.client(properties.centralBaseUrl(), timeout);
    }

    @Bean
    WebClient catalogClient(TechnicalAccessProperties properties, @Value("${app.http-timeout}") Duration timeout) {
        return HttpTransport.client(properties.catalogBaseUrl(), timeout);
    }
}
