package org.springframework.samples.petclinic.genai;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.session.SessionService;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Removes expired chat sessions. The in-memory session repository never evicts
 * sessions by itself, and every caller without an {@code X-Session-Id} header gets a
 * new session, so without this the session store would grow without bound.
 */
@Configuration
@EnableScheduling
class ChatSessionCleanup {

	private static final Logger LOG = LoggerFactory.getLogger(ChatSessionCleanup.class);

	private final SessionService sessionService;

	ChatSessionCleanup(SessionService sessionService) {
		this.sessionService = sessionService;
	}

	@Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT1H")
	void deleteExpiredSessions() {
		int deleted = this.sessionService.deleteExpiredSessions(Instant.now());
		if (deleted > 0) {
			LOG.debug("Deleted {} expired chat sessions", deleted);
		}
	}

}
