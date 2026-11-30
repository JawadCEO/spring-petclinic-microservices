package org.springframework.samples.petclinic.api;

import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.config.GatewayProperties;
import org.springframework.cloud.gateway.route.RouteDefinition;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class GatewayRoutesTest {

    @Autowired
    GatewayProperties gateway;

    @Test
    void aBookingIsNeverRetried() {
        assertThat(gateway.getDefaultFilters()).noneMatch(filter -> filter.getName().equals("Retry"));
        assertThat(hasRetry("visits-service")).isFalse();
    }

    @Test
    void visitsHaveTheirOwnCircuitBreakerAndFallback() {
        assertThat(gateway.getDefaultFilters()).noneMatch(filter -> filter.getName().equals("CircuitBreaker"));
        assertThat(filter("visits-service", "CircuitBreaker").getArgs())
            .containsEntry("name", "visitsCircuitBreaker")
            .containsEntry("fallbackUri", "forward:/fallback/visits");
        assertThat(filter("customers-service", "CircuitBreaker").getArgs()).containsEntry("name", "defaultCircuitBreaker");
        assertThat(filter("vets-service", "CircuitBreaker").getArgs()).containsEntry("name", "defaultCircuitBreaker");
    }

    @Test
    void everyRouteIsRateLimitedPerClient() {
        assertThat(gateway.getDefaultFilters()).anySatisfy(filter -> {
            assertThat(filter.getName()).isEqualTo("RequestRateLimiter");
            assertThat(filter.getArgs())
                .containsEntry("redis-rate-limiter.replenishRate", "10")
                .containsEntry("redis-rate-limiter.burstCapacity", "20")
                .containsEntry("key-resolver", "#{@clientIpKeyResolver}");
        });
    }

    @Test
    void theOtherRoutesKeepTheirRetry() {
        assertThat(hasRetry("vets-service")).isTrue();
        assertThat(hasRetry("customers-service")).isTrue();
        assertThat(hasRetry("genai-service")).isTrue();
    }

    private org.springframework.cloud.gateway.filter.FilterDefinition filter(String routeId, String name) {
        return gateway.getRoutes().stream().filter(route -> route.getId().equals(routeId)).findFirst().orElseThrow()
            .getFilters().stream().filter(filter -> filter.getName().equals(name)).findFirst().orElseThrow();
    }

    private boolean hasRetry(String routeId) {
        Map<String, RouteDefinition> routes = gateway.getRoutes().stream()
            .collect(Collectors.toMap(RouteDefinition::getId, route -> route));
        return routes.get(routeId).getFilters().stream().anyMatch(filter -> filter.getName().equals("Retry"));
    }
}
