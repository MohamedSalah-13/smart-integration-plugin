package com.smart.integration.ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.smart.integration.SmartIntegrationClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MaxTokensTest {

    /** Without a configured limit, Anthropic, Gemini, and Ollama receive 1.3.0's bodies; OpenAI and Groq only rename the field. */
    @ParameterizedTest
    @EnumSource(AIProvider.class)
    void unsetLimitSendsEachProvidersDefault(AIProvider provider) throws Exception {
        String expected = switch (provider) {
            case OPENAI, GROQ -> "{\"model\":\"m\",\"max_completion_tokens\":1000,"
                    + "\"messages\":[{\"role\":\"system\",\"content\":\"sys\"},{\"role\":\"user\",\"content\":\"hi\"}]}";
            case ANTHROPIC -> "{\"model\":\"m\",\"max_tokens\":1000,\"system\":\"sys\","
                    + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
            case GOOGLE_GEMINI -> "{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"hi\"}]}],"
                    + "\"systemInstruction\":{\"parts\":[{\"text\":\"sys\"}]}}";
            case LOCAL -> "{\"model\":\"m\",\"stream\":false,"
                    + "\"messages\":[{\"role\":\"system\",\"content\":\"sys\"},{\"role\":\"user\",\"content\":\"hi\"}]}";
        };

        assertEquals(expected, sentBody(provider, null));
    }

    @ParameterizedTest
    @EnumSource(AIProvider.class)
    void configuredLimitUsesEachProvidersField(AIProvider provider) throws Exception {
        String expected = switch (provider) {
            case OPENAI, GROQ -> "{\"model\":\"m\",\"max_completion_tokens\":4096,"
                    + "\"messages\":[{\"role\":\"system\",\"content\":\"sys\"},{\"role\":\"user\",\"content\":\"hi\"}]}";
            case ANTHROPIC -> "{\"model\":\"m\",\"max_tokens\":4096,\"system\":\"sys\","
                    + "\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}";
            case GOOGLE_GEMINI -> "{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"hi\"}]}],"
                    + "\"systemInstruction\":{\"parts\":[{\"text\":\"sys\"}]},\"generationConfig\":{\"maxOutputTokens\":4096}}";
            case LOCAL -> "{\"model\":\"m\",\"stream\":false,"
                    + "\"messages\":[{\"role\":\"system\",\"content\":\"sys\"},{\"role\":\"user\",\"content\":\"hi\"}],"
                    + "\"options\":{\"num_predict\":4096}}";
        };

        assertEquals(expected, sentBody(provider, 4096));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, Integer.MIN_VALUE})
    void rejectsLimitsBelowOne(int maxTokens) {
        URI endpoint = URI.create("http://127.0.0.1:1/");
        var service = assertThrows(IllegalArgumentException.class,
                () -> new AIService(AIProvider.OPENAI, "key", null, "m", endpoint, null, maxTokens));
        var builder = assertThrows(IllegalArgumentException.class,
                () -> new SmartIntegrationClient.Builder().withAIMaxTokens(maxTokens));

        assertEquals("maxTokens must be positive", service.getMessage());
        assertEquals("maxTokens must be positive", builder.getMessage());
        assertDoesNotThrow(() -> new AIService(AIProvider.OPENAI, "key", null, "m", endpoint, null, null));
    }

    /** A reply cut off after some text is returned and kept in history, with a warning that holds no private data. */
    @ParameterizedTest
    @EnumSource(AIProvider.class)
    @ResourceLock(Resources.SYSTEM_ERR)
    void replyCutOffAfterSomeTextIsReturnedWithAWarning(AIProvider provider) throws Exception {
        String cutOff = switch (provider) {
            case OPENAI, GROQ -> "{\"choices\":[{\"message\":{\"content\":\"" + PARTIAL + "\"},\"finish_reason\":\"length\"}]}";
            case GOOGLE_GEMINI -> "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"" + PARTIAL + "\"}]},"
                    + "\"finishReason\":\"MAX_TOKENS\"}]}";
            case ANTHROPIC -> "{\"content\":[{\"type\":\"text\",\"text\":\"" + PARTIAL + "\"}],\"stop_reason\":\"max_tokens\"}";
            case LOCAL -> "{\"message\":{\"content\":\"" + PARTIAL + "\"},\"done\":true,\"done_reason\":\"length\"}";
        };

        assertCutOffReplyIsReturnedWithAWarning(provider, cutOff);
    }

    /** Gemini reports a reply that reached its per-request token limit with finishReason CONTINUATION. */
    @Test
    @ResourceLock(Resources.SYSTEM_ERR)
    void geminiContinuationIsACutOffReply() throws Exception {
        assertCutOffReplyIsReturnedWithAWarning(AIProvider.GOOGLE_GEMINI, "{\"candidates\":[{\"content\":{\"parts\":"
                + "[{\"text\":\"" + PARTIAL + "\"}]},\"finishReason\":\"CONTINUATION\",\"continuationToken\":\"c\"}]}");
    }

    private static final String PARTIAL = "private-partial-reply";

    private static void assertCutOffReplyIsReturnedWithAWarning(AIProvider provider, String cutOff) throws Exception {
        String reply = PARTIAL;
        String session = "+201234567890";
        String question = "private-question";
        String model = "private-model";
        String key = "private-key";
        AtomicReference<String> lastRequest = new AtomicReference<>();
        var bytes = new ByteArrayOutputStream();
        var original = System.err;
        try (var capture = new PrintStream(bytes, true, StandardCharsets.UTF_8);
             var mock = MockHttpServer.start(exchange -> {
                 lastRequest.set(MockHttpServer.readBody(exchange));
                 MockHttpServer.reply(exchange, 200, cutOff);
             })) {
            System.setErr(capture);
            var service = new AIService(provider, key, null, model, mock.endpoint(), null, 50);

            assertEquals(reply, service.sendMessage(session, question));
            service.sendMessage(session, "next");
        } finally {
            System.setErr(original);
        }

        String conversationKey = provider == AIProvider.GOOGLE_GEMINI ? "contents" : "messages";
        assertEquals(3, JsonParser.parseString(lastRequest.get()).getAsJsonObject().getAsJsonArray(conversationKey).size(),
                "the cut-off reply must stay in history");
        String logs = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(logs.contains("WARN"), logs);
        assertTrue(logs.contains(provider.name() + " stopped at the output token limit"), logs);
        for (String privateValue : new String[]{reply, session, question, model, key}) {
            assertFalse(logs.contains(privateValue), "Private data appeared in library logs");
        }
    }

    /** A complete reply logs no warning. */
    @Test
    @ResourceLock(Resources.SYSTEM_ERR)
    void completeReplyLogsNoLimitWarning() throws Exception {
        var bytes = new ByteArrayOutputStream();
        var original = System.err;
        try (var capture = new PrintStream(bytes, true, StandardCharsets.UTF_8);
             var mock = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, 200,
                     "{\"choices\":[{\"message\":{\"content\":\"done\"},\"finish_reason\":\"stop\"}]}"))) {
            System.setErr(capture);
            assertEquals("done", new AIService(AIProvider.OPENAI, "key", null, "m", mock.endpoint(), null, 50)
                    .sendMessage("hi"));
        } finally {
            System.setErr(original);
        }
        assertFalse(bytes.toString(StandardCharsets.UTF_8).contains("output token limit"));
    }

    private static String sentBody(AIProvider provider, Integer maxTokens) throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            body.set(MockHttpServer.readBody(exchange));
            MockHttpServer.reply(exchange, 200, okReply(provider));
        })) {
            new AIService(provider, "key", "sys", "m", mock.endpoint(), null, maxTokens).sendMessage("hi");
        }
        JsonObject json = JsonParser.parseString(body.get()).getAsJsonObject();
        if (provider == AIProvider.OPENAI || provider == AIProvider.GROQ) {
            assertFalse(json.has("max_tokens"), "reasoning models reject max_tokens");
        }
        return body.get();
    }

    static String okReply(AIProvider provider) {
        return switch (provider) {
            case OPENAI, GROQ -> "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}";
            case GOOGLE_GEMINI -> "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]}}]}";
            case ANTHROPIC -> "{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}";
            case LOCAL -> "{\"message\":{\"content\":\"ok\"}}";
        };
    }
}
