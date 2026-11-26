package org.springframework.samples.petclinic.api;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Real Redis in a container, and a stand-in vets-service that answers at once, so every request
 * goes through the whole route. Skipped on a machine without Docker.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class RateLimitIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static MockWebServer vets = new MockWebServer();

    @DynamicPropertySource
    static void vetsService(DynamicPropertyRegistry registry) throws IOException {
        vets.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return new MockResponse.Builder().addHeader("Content-Type", "application/json").body("[]").build();
            }
        });
        vets.start();
        // Eureka is off in tests; the simple discovery client finds vets-service here instead
        registry.add("spring.cloud.discovery.client.simple.instances.vets-service[0].uri", () -> vets.url("/").toString());
    }

    @AfterAll
    static void stopVets() throws IOException {
        vets.close();
    }

    @Autowired
    WebTestClient client;

    @Test
    void aBurstAboveTheLimitGetsTooManyRequests() {
        WebTestClient timed = client.mutate().responseTimeout(Duration.ofSeconds(10)).build();
        List<Integer> statuses = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            statuses.add(timed.get().uri("/api/vet/vets").exchange().returnResult(Void.class).getStatus().value());
        }

        // The first 20 requests use the burst allowance and reach vets-service
        assertThat(statuses.subList(0, 20)).containsOnly(200);
        assertThat(statuses.subList(20, 40)).contains(429);
    }
}
