package org.springframework.samples.petclinic.api;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A stand-in visits-service that can be switched to failing: the breaker opens, answers with the
 * visits fallback without calling the service, then closes again once the service recovers.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "petclinic.visits-circuit-breaker.wait-in-open-state=2s")
@AutoConfigureWebTestClient
@ActiveProfiles("test")
class VisitsCircuitBreakerTest {

    static final AtomicBoolean failing = new AtomicBoolean(true);

    static MockWebServer visits = new MockWebServer();

    @DynamicPropertySource
    static void visitsService(DynamicPropertyRegistry registry) throws IOException {
        visits.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                if (request.getPath().contains("boom")) {
                    return new MockResponse.Builder().code(500).body("a bug").build();
                }
                return failing.get()
                    ? new MockResponse.Builder().code(503).body("unavailable").build()
                    : new MockResponse.Builder().addHeader("Content-Type", "application/json").body("[]").build();
            }
        });
        visits.start();
        registry.add("spring.cloud.discovery.client.simple.instances.visits-service[0].uri", () -> visits.url("/").toString());
    }

    @AfterAll
    static void stopVisits() throws IOException {
        visits.close();
    }

    @Autowired
    WebTestClient client;

    @Test
    void opensServesTheVisitsFallbackAndClosesAgain() throws Exception {
        failing.set(true);
        WebTestClient timed = client.mutate().responseTimeout(Duration.ofSeconds(15)).build();

        // 10 failing calls: each is answered by the visits fallback, and the breaker opens
        for (int i = 0; i < 10; i++) {
            expectFallback(timed.get().uri("/api/visit/owners/1/pets/1/visits").exchange());
        }
        int callsWhenOpened = visits.getRequestCount();

        // Open: reads and bookings get the fallback without reaching visits-service
        expectFallback(timed.get().uri("/api/visit/owners/1/pets/1/visits").exchange());
        expectFallback(timed.post().uri("/api/visit/owners/1/pets/1/visits")
            .contentType(MediaType.APPLICATION_JSON).bodyValue("{\"date\":\"2026-12-01\",\"description\":\"x\"}")
            .exchange());
        assertThat(visits.getRequestCount()).isEqualTo(callsWhenOpened);

        // visits-service recovers; after the open period, 3 trial calls succeed and the breaker closes
        failing.set(false);
        Thread.sleep(2500);
        for (int i = 0; i < 4; i++) {
            timed.get().uri("/api/visit/owners/1/pets/1/visits").exchange()
                .expectStatus().isOk()
                .expectHeader().doesNotExist("X-Petclinic-Degraded");
        }
        assertThat(visits.getRequestCount()).isEqualTo(callsWhenOpened + 4);
    }

    @Test
    void aServerErrorIsPassedThroughNotHiddenAsAnOutage() {
        client.get().uri("/api/visit/owners/1/pets/1/visits?boom").exchange()
            .expectStatus().isEqualTo(500)
            .expectHeader().doesNotExist("X-Petclinic-Degraded");
    }

    private static void expectFallback(WebTestClient.ResponseSpec response) {
        response.expectStatus().isEqualTo(503)
            .expectHeader().valueEquals("X-Petclinic-Degraded", "true")
            .expectBody().jsonPath("$.degraded").isEqualTo(true);
    }
}
