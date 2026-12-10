package com.smart.integration.ai;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.URI;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AIFailureDetailsTest {

    @ParameterizedTest
    @CsvSource({"401, false", "403, false", "400, false", "404, false", "408, true", "429, true", "500, true", "503, true"})
    void providerErrorCarriesItsStatusAndWhetherRetryingCanHelp(int status, boolean retryable) throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange ->
                MockHttpServer.reply(exchange, status, "{\"error\":\"private provider detail\"}"))) {
            AIService service = new AIService(AIProvider.OPENAI, "key", "sys", "gpt-x", mock.endpoint(), null);

            AIServiceException failure = assertThrows(AIServiceException.class, () -> service.sendMessage("hi"));

            assertEquals(status, failure.statusCode());
            assertEquals(retryable, failure.isRetryable());
            assertFalse(failure.getMessage().contains("private provider detail"));
        }
    }

    @Test
    void unreachableProviderHasNoStatusAndIsRetryable() {
        AIService service = new AIService(AIProvider.LOCAL, null, "sys", "model",
                URI.create("http://127.0.0.1:1/api/chat"), Duration.ofSeconds(5));

        AIServiceException failure = assertThrows(AIServiceException.class, () -> service.sendMessage("hi"));

        assertEquals(AIServiceException.NO_STATUS, failure.statusCode());
        assertTrue(failure.isRetryable());
    }

    @Test
    void customProviderFailureIsRetryableOnlyForIoErrors() {
        URI endpoint = URI.create("http://localhost/chat");
        AIService ioFailure = new AIService(request -> { throw new java.io.IOException("connection reset"); },
                null, null, endpoint, null);
        AIService bug = new AIService(request -> { throw new IllegalStateException("bad mapping"); },
                null, null, endpoint, null);
        AIService rateLimited = new AIService(request -> { throw new AIServiceException("slow down", 429); },
                null, null, endpoint, null);

        assertTrue(assertThrows(AIServiceException.class, () -> ioFailure.sendMessage("hi")).isRetryable());
        assertFalse(assertThrows(AIServiceException.class, () -> bug.sendMessage("hi")).isRetryable());
        AIServiceException passedThrough = assertThrows(AIServiceException.class, () -> rateLimited.sendMessage("hi"));
        assertEquals(429, passedThrough.statusCode());
        assertTrue(passedThrough.isRetryable());
    }

    @Test
    void allSessionsBusyIsRetryableWithoutAStatus() throws Exception {
        ConversationSessions sessions = new ConversationSessions(1, Duration.ofMinutes(30), System::nanoTime);
        sessions.acquire("held");

        AIServiceException failure = assertThrows(AIServiceException.class, () -> sessions.acquire("another"));

        assertEquals(AIServiceException.NO_STATUS, failure.statusCode());
        assertTrue(failure.isRetryable());
    }

    /** A blocked prompt, a refusal, or a tool-only answer arrives as HTTP 200 without reply text. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "OPENAI        | {\"choices\":[{\"message\":{\"content\":null,\"refusal\":\"no\"}}]}",
            "OPENAI        | {\"choices\":[]}",
            "GROQ          | {\"unexpected\":true}",
            "GOOGLE_GEMINI | {\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}",
            "GOOGLE_GEMINI | {\"candidates\":[{\"finishReason\":\"SAFETY\"}]}",
            "ANTHROPIC     | {\"content\":[{\"type\":\"tool_use\",\"id\":\"t1\",\"name\":\"lookup\",\"input\":{}}]}",
            "ANTHROPIC     | {\"content\":[]}",
            "LOCAL         | {\"done\":true}",
            "LOCAL         | not json",
            "LOCAL         | ''",
            "OPENAI        | {\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"stop\"}]}",
            "ANTHROPIC     | {\"content\":[{\"type\":\"text\",\"text\":\" \"}],\"stop_reason\":\"end_turn\"}"})
    void okResponseWithoutReplyTextFailsClearlyAndLeavesHistoryUntouched(AIProvider provider, String body) throws Exception {
        AIServiceException failure = failsOnceThenAnswers(provider, body);

        assertFalse(failure.getMessage().contains("output token limit"), failure.getMessage());
    }

    /** A reasoning model can spend the whole output token limit before it writes any text. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "OPENAI        | {\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"length\"}]}",
            "OPENAI        | {\"choices\":[{\"message\":{\"content\":null},\"finish_reason\":\"length\"}]}",
            "GROQ          | {\"choices\":[{\"message\":{\"content\":\" \",\"reasoning\":\"r\"},\"finish_reason\":\"length\"}]}",
            "GOOGLE_GEMINI | {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"\"}],\"role\":\"model\"},\"finishReason\":\"MAX_TOKENS\"}]}",
            "GOOGLE_GEMINI | {\"candidates\":[{\"content\":{\"role\":\"model\"},\"finishReason\":\"MAX_TOKENS\"}]}",
            "GOOGLE_GEMINI | {\"candidates\":[{\"content\":{\"role\":\"model\"},\"finishReason\":\"CONTINUATION\",\"continuationToken\":\"c\"}]}",
            "ANTHROPIC     | {\"content\":[{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"s\"}],\"stop_reason\":\"max_tokens\"}",
            "LOCAL         | {\"message\":{\"role\":\"assistant\",\"content\":\"\",\"thinking\":\"p\"},\"done\":true,\"done_reason\":\"length\"}"})
    void replyCutOffBeforeAnyTextFailsAndNamesTheLimit(AIProvider provider, String body) throws Exception {
        AIServiceException failure = failsOnceThenAnswers(provider, body);

        assertTrue(failure.getMessage().contains("without reply text because it reached the output token limit"),
                failure.getMessage());
    }

    /** Checks the failure for {@code body}, then that a successful retry does not resend the failed question. */
    private static AIServiceException failsOnceThenAnswers(AIProvider provider, String body) throws Exception {
        AtomicReference<String> response = new AtomicReference<>(body);
        AtomicReference<String> lastRequest = new AtomicReference<>();
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            lastRequest.set(MockHttpServer.readBody(exchange));
            MockHttpServer.reply(exchange, 200, response.get());
        })) {
            AIService service = new AIService(provider, "key", null, "model-x", mock.endpoint(), null);

            AIServiceException failure = assertThrows(AIServiceException.class, () -> service.sendMessage("s", "first"));

            assertEquals(200, failure.statusCode());
            assertFalse(failure.isRetryable());
            assertTrue(failure.getMessage().contains("without reply text"), failure.getMessage());

            response.set(MaxTokensTest.okReply(provider));
            assertEquals("ok", service.sendMessage("s", "second"));
            String conversationKey = provider == AIProvider.GOOGLE_GEMINI ? "contents" : "messages";
            assertEquals(1, JsonParser.parseString(lastRequest.get()).getAsJsonObject().getAsJsonArray(conversationKey).size(),
                    "the failed question must not be resent as history");
            return failure;
        }
    }

    @Test
    void replyTextIsReadPastReasoningBlocks() throws Exception {
        try (MockHttpServer anthropic = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, 200,
                "{\"content\":[{\"type\":\"thinking\",\"thinking\":\"plan\"},{\"type\":\"text\",\"text\":\"answer\"}]}"));
             MockHttpServer gemini = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, 200,
                     "{\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"x\"}},{\"text\":\"answer\"}]}}]}"))) {
            assertEquals("answer", new AIService(AIProvider.ANTHROPIC, "key", null, "m", anthropic.endpoint(), null)
                    .sendMessage("hi"));
            assertEquals("answer", new AIService(AIProvider.GOOGLE_GEMINI, "key", null, "m", gemini.endpoint(), null)
                    .sendMessage("hi"));
        }
    }
}
