package com.prog2.appointment.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prog2.appointment.infrastructure.client.HttpTransport;
import com.prog2.appointment.integration.TestIntegrationSupport.TestClock;
import com.prog2.appointment.integration.application.usecases.TechnicalAccessUseCaseImpl;
import com.prog2.appointment.integration.domain.exception.TechnicalAccessUnavailableException;
import com.prog2.appointment.integration.domain.model.TechnicalToken;
import com.prog2.appointment.integration.infrastructure.client.adapter.WebClientCatalogTechnicalTokenAdapter;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.prog2.appointment.integration.infrastructure.client.mapper.TechnicalTokenMapper;

/** Acceso técnico contra un Catálogo ficticio que valida el JWT de servicio. */
@Timeout(20)
class TechnicalAccessTests {
    private final TestIntegrationSupport providers = new TestIntegrationSupport();
    private final TestClock clock = new TestClock(Instant.now());
    private TechnicalAccessUseCaseImpl access;

    @BeforeEach
    void setup() {
        var client = HttpTransport.client(providers.catalogUrl(), Duration.ofMillis(500));
        access = new TechnicalAccessUseCaseImpl(
                new WebClientCatalogTechnicalTokenAdapter(client, TestIntegrationSupport.issuer(clock), new TechnicalTokenMapper()), clock);
    }

    @AfterEach
    void close() {
        providers.close();
    }

    private void offers(String token) {
        providers.catalogBody.set("{\"idToken\":\"" + token + "\",\"futureField\":true}");
    }

    private void fails() {
        assertThatThrownBy(access::getToken).isInstanceOf(TechnicalAccessUnavailableException.class).hasNoCause()
                .hasMessageNotContaining(providers.centralToken);
    }

    @Test
    void asksCatalogOnceWithAServiceJwtAndKeepsTheToken() {
        assertThat(IntStream.range(0, 8).parallel().mapToObj(_ -> access.getToken()))
                .containsOnly(providers.centralToken);
        assertThat(providers.catalogCalls).hasValue(1);
        assertThat(providers.serviceValidationFailure.get()).isNull();
        assertThat(providers.unexpectedCalls).hasValue(0);
    }

    @Test
    void simultaneousRequestsShareOneQuery() throws Exception {
        var calls = new AtomicInteger();
        var slow = new TechnicalAccessUseCaseImpl(() -> {
            calls.incrementAndGet();
            LockSupport.parkNanos(Duration.ofMillis(200).toNanos());
            return new TechnicalToken("token", null);
        }, clock);
        try (var threads = Executors.newFixedThreadPool(8)) {
            for (var result : threads.invokeAll(Collections.nCopies(8, (Callable<String>) slow::getToken))) {
                assertThat(result.get()).isEqualTo("token");
            }
        }
        assertThat(calls).hasValue(1);
    }

    @Test
    void keepsWorkingWhileCatalogIsUnavailable() {
        access.getToken();
        providers.catalogStatus.set(503);
        assertThat(access.getToken()).isEqualTo(providers.centralToken);
    }

    @Test
    void anExpiredTokenIsReplaced() {
        access.getToken();
        clock.advance(Duration.ofHours(2));
        fails();
        var renewed = TestIntegrationSupport.token(clock.instant().plusSeconds(3600));
        offers(renewed);
        assertThat(access.getToken()).isEqualTo(renewed);
    }

    @Test
    void onlyTheRejectedTokenIsDiscarded() {
        access.getToken();
        access.reject("older-token");
        access.getToken();
        assertThat(providers.catalogCalls).hasValue(1);
        access.reject(providers.centralToken);
        access.getToken();
        assertThat(providers.catalogCalls).hasValue(2);
    }

    @ParameterizedTest
    @ValueSource(ints = {302, 401, 403, 500, 503})
    void aFailureDoesNotRequireARestart(int status) {
        providers.catalogStatus.set(status);
        fails();
        providers.catalogStatus.set(200);
        assertThat(access.getToken()).isEqualTo(providers.centralToken);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "not-json", "{\"idToken\":\"\"}", "{\"idToken\":\"not-a-jwt\"}"})
    void anUnreadableResponseIsRejected(String body) {
        providers.catalogBody.set(body);
        fails();
    }

    @Test
    void aTokenWithoutExpirationIsAccepted() {
        var token = TestIntegrationSupport.token(null);
        offers(token);
        assertThat(access.getToken()).isEqualTo(token);
    }
}
