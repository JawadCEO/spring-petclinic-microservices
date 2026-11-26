package org.springframework.samples.petclinic.api;

import java.net.InetSocketAddress;
import java.util.Optional;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

@Configuration
public class RateLimitConfig {

    /**
     * One token bucket per client IP address. Every client behind the same address, for example
     * a laptop reaching the stack through Docker's port mapping, shares one bucket.
     */
    @Bean
    KeyResolver clientIpKeyResolver() {
        return exchange -> Mono.just(Optional.ofNullable(exchange.getRequest().getRemoteAddress())
            .map(InetSocketAddress::getAddress)
            .map(address -> address.getHostAddress())
            .orElse("unknown"));
    }
}
