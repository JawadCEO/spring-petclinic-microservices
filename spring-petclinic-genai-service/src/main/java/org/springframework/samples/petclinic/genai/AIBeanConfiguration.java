package org.springframework.samples.petclinic.genai;

import java.time.Duration;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * A Configuration class for beans used by the Chat Client.
 *
 * @author Oded Shopen
 */
@Configuration
public class AIBeanConfiguration {

	/**
	 * How long a chat session is kept after it was created. Expired sessions are
	 * removed by {@link ChatSessionCleanup}.
	 */
	static final Duration CHAT_SESSION_TIME_TO_LIVE = Duration.ofHours(24);

	@Bean
	VectorStore vectorStore(EmbeddingModel embeddingModel) {
		return SimpleVectorStore.builder(embeddingModel).build();
	}

	/**
	 * Spring AI Session Memory, replacing the deprecated {@code ChatMemory} API.
	 * Spring AI does not auto-configure a session repository, so sessions are kept in
	 * memory here: they are lost on restart and not shared between instances.
	 */
	@Bean
	SessionService sessionService() {
		return DefaultSessionService.builder()
			.sessionRepository(InMemorySessionRepository.builder().build())
			.defaultTimeToLive(CHAT_SESSION_TIME_TO_LIVE)
			.build();
	}

    @Bean
    @LoadBalanced
    public WebClient.Builder loadBalancedWebClientBuilder() {
        return WebClient.builder();
    }
}
