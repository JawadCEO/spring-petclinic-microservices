package org.springframework.samples.petclinic.alerts.push;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private TaskScheduler heartbeatScheduler;

    @Autowired
    void setHeartbeatScheduler(@Lazy TaskScheduler messageBrokerTaskScheduler) {
        this.heartbeatScheduler = messageBrokerTaskScheduler;
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // Heartbeats every 10 seconds both ways, for clients that ask for them, so a dropped
        // connection is noticed instead of looking quiet
        registry.enableSimpleBroker("/topic")
            .setHeartbeatValue(new long[] {10000, 10000})
            .setTaskScheduler(heartbeatScheduler);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // Browsers reach this through the gateway, so the origin is not this service's own.
        // The project has no login yet (out of scope), so there is nothing to restrict it to.
        registry.addEndpoint("/ws").setAllowedOriginPatterns("*");
    }
}
