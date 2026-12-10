package com.smart.integration;

import com.smart.integration.ai.AIProvider;
import com.smart.integration.ai.AIServiceException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Duration;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Calls the real AI providers to confirm they accept the requests the library builds, in particular the reply token
 * limit: {@code max_completion_tokens} for OpenAI and Groq, {@code max_tokens} for Anthropic,
 * {@code maxOutputTokens} for Gemini and {@code num_predict} for Ollama.
 * <p>
 * It never runs in the normal build. Surefire's default includes skip classes that do not end in {@code Test}, and
 * each provider runs only when its key is set. Run it before a release, from the repository root:
 * <pre>
 * ./mvnw -pl library test -Dtest=LiveProviderCheck
 * </pre>
 * Keys: {@code OPENAI_API_KEY}, {@code GROQ_API_KEY}, {@code ANTHROPIC_API_KEY}, {@code GEMINI_API_KEY}. Set
 * {@code OLLAMA_MODEL} to include a local Ollama. Models can be changed with {@code OPENAI_MODEL},
 * {@code OPENAI_REASONING_MODEL}, {@code GROQ_MODEL}, {@code ANTHROPIC_MODEL} and {@code GEMINI_MODEL}. Each provider
 * gets two short requests, billed to its key.
 */
class LiveProviderCheck {

    /** Room for a reasoning model to think and still answer. */
    private static final int GENEROUS_LIMIT = 2000;
    /** A full answer to {@link #LONG_ANSWER} is about 200 tokens, so this limit must cut it short. */
    private static final int TINY_LIMIT = 5;
    private static final String LONG_ANSWER = "Count from 1 to 200, separated by spaces. Do not skip any number.";

    record Target(String name, AIProvider provider, String keyVariable, String modelVariable, String defaultModel) {
        String key() {
            return keyVariable == null ? null : System.getenv(keyVariable);
        }

        String model() {
            String model = System.getenv(modelVariable);
            return model == null || model.isBlank() ? defaultModel : model;
        }

        boolean configured() {
            if (keyVariable == null) return System.getenv(modelVariable) != null; // Ollama: opt in by naming a model
            String key = key();
            return key != null && !key.isBlank();
        }

        @Override
        public String toString() {
            return name + " (" + model() + ")";
        }
    }

    static Stream<Target> targets() {
        return Stream.of(
                new Target("OpenAI chat model", AIProvider.OPENAI, "OPENAI_API_KEY", "OPENAI_MODEL",
                        AIProvider.OPENAI.getDefaultModel()),
                new Target("OpenAI reasoning model", AIProvider.OPENAI, "OPENAI_API_KEY", "OPENAI_REASONING_MODEL",
                        "gpt-5-mini"),
                new Target("Groq", AIProvider.GROQ, "GROQ_API_KEY", "GROQ_MODEL", AIProvider.GROQ.getDefaultModel()),
                new Target("Anthropic", AIProvider.ANTHROPIC, "ANTHROPIC_API_KEY", "ANTHROPIC_MODEL",
                        AIProvider.ANTHROPIC.getDefaultModel()),
                new Target("Gemini", AIProvider.GOOGLE_GEMINI, "GEMINI_API_KEY", "GEMINI_MODEL",
                        AIProvider.GOOGLE_GEMINI.getDefaultModel()),
                new Target("Ollama", AIProvider.LOCAL, null, "OLLAMA_MODEL", AIProvider.LOCAL.getDefaultModel()));
    }

    @ParameterizedTest(name = "{0} accepts the token limit")
    @MethodSource("targets")
    void acceptsTheTokenLimit(Target target) {
        assumeTrue(target.configured(), () -> "not configured: set " + variableToSet(target));
        try (SmartIntegrationClient client = client(target, GENEROUS_LIMIT)) {
            String reply = client.askAI("Reply with the word pong and nothing else.");
            assertFalse(reply.isBlank(), target + " returned a blank reply");
            System.out.printf("PASS %s, limit %d: replied \"%s\"%n", target, GENEROUS_LIMIT, excerpt(reply));
        } catch (AIServiceException e) {
            fail(target + " failed with limit " + GENEROUS_LIMIT + ": " + e.getMessage() + hint(e, target));
        }
    }

    /**
     * A provider that ignored the limit would count to 200. One that applies it either returns a few numbers, or,
     * for a reasoning model that spends the limit thinking, fails with HTTP 200 and no text. An HTTP error means
     * the request was rejected.
     */
    @ParameterizedTest(name = "{0} applies a small token limit")
    @MethodSource("targets")
    void appliesASmallTokenLimit(Target target) {
        assumeTrue(target.configured(), () -> "not configured: set " + variableToSet(target));
        try (SmartIntegrationClient client = client(target, TINY_LIMIT)) {
            String reply = client.askAI(LONG_ANSWER);
            int words = reply.trim().split("\\s+").length;
            assertTrue(words <= 10, target + " ignored the limit of " + TINY_LIMIT + " tokens: " + words
                    + " words came back, starting \"" + excerpt(reply) + "\"");
            System.out.printf("PASS %s, limit %d: stopped after %d words \"%s\"%n", target, TINY_LIMIT, words,
                    excerpt(reply));
        } catch (AIServiceException e) {
            boolean limitReached = e.statusCode() == 200 && e.getMessage().contains("output token limit");
            if (!limitReached) fail(target + " failed with limit " + TINY_LIMIT + ": " + e.getMessage() + hint(e, target));
            System.out.printf("PASS %s, limit %d: the limit ran out before any text, reported as expected%n",
                    target, TINY_LIMIT);
        }
    }

    private static SmartIntegrationClient client(Target target, int maxTokens) {
        return new SmartIntegrationClient.Builder()
                .withAI(target.provider(), target.key())
                .withAIModel(target.model())
                .withAIMaxTokens(maxTokens)
                .withAITimeout(Duration.ofSeconds(90))
                .withAIRetries(2) // Rate limits and outages should not fail the check; a rejected request is not retried.
                .withSystemPrompt("") // The default prompt asks for short replies, which would hide an ignored limit.
                .build();
    }

    private static String variableToSet(Target target) {
        return target.keyVariable() == null ? target.modelVariable() : target.keyVariable();
    }

    private static String hint(AIServiceException e, Target target) {
        return switch (e.statusCode()) {
            case 400 -> ". The provider rejected the request body, for example the token limit field.";
            case 401, 403 -> ". Check " + target.keyVariable() + ".";
            case 404 -> ". The model or endpoint is unknown; set " + target.modelVariable() + " to a current model.";
            case 429 -> ". Rate limit or quota, still failing after 2 retries.";
            case AIServiceException.NO_STATUS -> ". No HTTP response: the service is unreachable or timed out.";
            default -> ".";
        };
    }

    private static String excerpt(String reply) {
        String oneLine = reply.strip().replaceAll("\\s+", " ");
        return oneLine.length() <= 60 ? oneLine : oneLine.substring(0, 60) + "...";
    }
}
