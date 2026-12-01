package com.prog2.appointment.infrastructure.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.netty.channel.ChannelOption;
import java.net.URI;
import java.time.Duration;
import java.util.function.BiFunction;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/** Configuración HTTP compartida y lectura del código de error sin conservar el cuerpo. */
public final class HttpTransport {
    private HttpTransport() {}

    public static WebClient client(URI baseUrl, Duration timeout) {
        var transport = HttpClient.create().disableRetry(true).followRedirect(false)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, Math.toIntExact(timeout.toMillis()))
                .responseTimeout(timeout);
        return WebClient.builder().baseUrl(baseUrl.toString())
                .clientConnector(new ReactorClientHttpConnector(transport)).build();
    }

    public static <T> Mono<T> failure(ClientResponse response,
            BiFunction<Integer, String, ? extends RuntimeException> classify) {
        return response.bodyToMono(Problem.class).onErrorReturn(new Problem(null))
                .defaultIfEmpty(new Problem(null))
                .flatMap(problem -> Mono.error(classify.apply(response.statusCode().value(), problem.code())));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Problem(String code) {}
}
