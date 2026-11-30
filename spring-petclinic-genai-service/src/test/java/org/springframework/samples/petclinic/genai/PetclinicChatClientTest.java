package org.springframework.samples.petclinic.genai;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.session.DefaultSessionService;
import org.springframework.ai.session.InMemorySessionRepository;
import org.springframework.ai.session.SessionService;
import org.springframework.samples.petclinic.genai.dto.OwnerDetails;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests the Spring AI Session Memory wiring of {@link PetclinicChatClient} against a
 * scripted chat model, so no LLM is needed.
 */
class PetclinicChatClientTest {

	private final ScriptedChatModel chatModel = new ScriptedChatModel();

	private final AIDataProvider dataProvider = mock(AIDataProvider.class);

	private PetclinicChatClient chatClient;

	@BeforeEach
	void setUp() {
		SessionService sessionService = DefaultSessionService.builder()
			.sessionRepository(InMemorySessionRepository.builder().build())
			.build();
		this.chatClient = new PetclinicChatClient(ChatClient.builder(this.chatModel), sessionService,
				new PetclinicTools(this.dataProvider));
	}

	@Test
	void keepsHistoryWithinTheSameSession() {
		this.chatModel.answer("Hello George!");
		this.chatModel.answer("Your name is George.");

		this.chatClient.exchange("My name is George", "session-a");
		String answer = this.chatClient.exchange("What is my name?", "session-a");

		assertThat(answer).isEqualTo("Your name is George.");
		assertThat(texts(this.chatModel.prompts.get(1))).containsSequence("My name is George", "Hello George!",
				"What is my name?");
	}

	@Test
	void isolatesHistoryBetweenSessions() {
		this.chatModel.answer("Hello George!");
		this.chatModel.answer("I don't know your name.");

		this.chatClient.exchange("My name is George", "session-a");
		this.chatClient.exchange("What is my name?", "session-b");

		assertThat(texts(this.chatModel.prompts.get(1))).doesNotContain("My name is George", "Hello George!")
			.contains("What is my name?");
	}

	@Test
	void doesNotShareHistoryBetweenCallersWithoutSessionId() {
		this.chatModel.answer("Hello George!");
		this.chatModel.answer("I don't know your name.");

		this.chatClient.exchange("My name is George", null);
		this.chatClient.exchange("What is my name?", null);

		assertThat(texts(this.chatModel.prompts.get(1))).doesNotContain("My name is George");
	}

	@Test
	void callsToolsAndKeepsTheirOutcomeInTheSession() {
		when(this.dataProvider.getAllOwners())
			.thenReturn(List.of(new OwnerDetails(1, "George", "Franklin", "110 W. Liberty St.", "Madison",
					"6085551023", List.of())));
		this.chatModel.reply(prompt -> AssistantMessage.builder()
			.toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "listOwners", "{}")))
			.build());
		this.chatModel.reply(prompt -> {
			// The tool result is sent back to the model within the same turn.
			assertThat(prompt.getInstructions()).anyMatch(message -> message instanceof ToolResponseMessage toolResponse
					&& toolResponse.getResponses().get(0).responseData().contains("Franklin"));
			return AssistantMessage.builder().content("George Franklin is an owner.").build();
		});
		this.chatModel.answer("He lives in Madison.");

		String answer = this.chatClient.exchange("Who are the owners?", "session-a");
		this.chatClient.exchange("Where does he live?", "session-a");

		assertThat(answer).isEqualTo("George Franklin is an owner.");
		verify(this.dataProvider).getAllOwners();
		assertThat(texts(this.chatModel.prompts.get(2))).contains("Who are the owners?", "George Franklin is an owner.",
				"Where does he live?");
	}

	@Test
	void acceptsOnlyWellFormedSessionIds() {
		assertThat(PetclinicChatClient.resolveSessionId("6f1c0b8e-6d0a-4c43-9d1e-2f0f8b8f3a11"))
			.isEqualTo("6f1c0b8e-6d0a-4c43-9d1e-2f0f8b8f3a11");
		assertThat(PetclinicChatClient.resolveSessionId("session_1")).isEqualTo("session_1");
		assertThat(PetclinicChatClient.resolveSessionId(null)).isNotBlank();
		assertThat(PetclinicChatClient.resolveSessionId("")).isNotEmpty();
		assertThat(PetclinicChatClient.resolveSessionId("../../etc/passwd")).doesNotContain("/");
		assertThat(PetclinicChatClient.resolveSessionId("x".repeat(65))).hasSizeLessThanOrEqualTo(64);
		assertThat(PetclinicChatClient.resolveSessionId(null)).isNotEqualTo(PetclinicChatClient.resolveSessionId(null));
	}

	private static List<String> texts(Prompt prompt) {
		return prompt.getInstructions()
			.stream()
			.filter(message -> message.getMessageType() != MessageType.SYSTEM)
			.map(Message::getText)
			.filter(text -> text != null && !text.isEmpty())
			.toList();
	}

	/** A chat model that records each prompt and replies with scripted messages. */
	private static final class ScriptedChatModel implements ChatModel {

		private final Deque<Function<Prompt, AssistantMessage>> replies = new ArrayDeque<>();

		private final List<Prompt> prompts = new ArrayList<>();

		void answer(String content) {
			reply(prompt -> AssistantMessage.builder().content(content).build());
		}

		void reply(Function<Prompt, AssistantMessage> reply) {
			this.replies.add(reply);
		}

		@Override
		public ChatOptions getOptions() {
			// Like real models, so that the chat client runs the tool-calling loop.
			return ToolCallingChatOptions.builder().build();
		}

		@Override
		public ChatResponse call(Prompt prompt) {
			this.prompts.add(prompt);
			assertThat(this.replies).as("unexpected call to the chat model").isNotEmpty();
			return new ChatResponse(List.of(new Generation(this.replies.poll().apply(prompt))));
		}

	}

}
