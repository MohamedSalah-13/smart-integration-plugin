package com.smart.integration.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

final class BuiltInChatProvider implements ChatProvider {
    /** The reply limit OpenAI, Groq, and Anthropic receive when none is configured, as in 1.3.0. */
    static final int DEFAULT_MAX_TOKENS = 1000;

    private static final Logger log = LoggerFactory.getLogger(BuiltInChatProvider.class);
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    private final Gson gson = new Gson();
    private final AIProvider provider;
    private final String apiKey;
    private final Integer maxTokens;

    /** A null {@code maxTokens} sends each provider's default; see {@link #DEFAULT_MAX_TOKENS}. */
    BuiltInChatProvider(AIProvider provider, String apiKey, Integer maxTokens) {
        this.provider = provider;
        this.apiKey = apiKey;
        this.maxTokens = maxTokens;
    }

    /**
     * Reads the wait an error response asked for. OpenAI sends {@code retry-after-ms}; the standard header is in
     * seconds. A date, a negative or a malformed value gives null.
     */
    static Duration retryAfter(HttpHeaders headers) {
        try {
            var millis = headers.firstValue("retry-after-ms");
            if (millis.isPresent()) return nonNegative(Duration.ofMillis(Math.round(Double.parseDouble(millis.get().strip()))));
            var seconds = headers.firstValue("retry-after");
            if (seconds.isPresent()) return nonNegative(Duration.ofSeconds(Long.parseLong(seconds.get().strip())));
        } catch (NumberFormatException | ArithmeticException notAWait) {
            // Retry-After may also be an HTTP date. Callers then fall back to their own backoff.
        }
        return null;
    }

    private static Duration nonNegative(Duration wait) {
        return wait.isNegative() ? null : wait;
    }

    /** Closes the HTTP client, waiting for requests in progress to finish. */
    void close() {
        httpClient.close();
    }

    @Override
    public String reply(ChatRequest chat) throws Exception {
        return switch (provider) {
            case OPENAI, GROQ -> sendOpenAIFormat(chat);
            case GOOGLE_GEMINI -> sendGeminiFormat(chat);
            case ANTHROPIC -> sendAnthropicFormat(chat);
            case LOCAL -> sendOllamaFormat(chat);
        };
    }

    /**
     * Sends the request and reads the reply text that {@code replyPath} locates in the provider's JSON.
     * {@code stoppedAtLimit} reads the provider's stop reason, so a reply cut off by the output token limit is reported.
     */
    private String requestReply(HttpRequest request, Function<JsonObject, JsonElement> replyPath,
                                Predicate<JsonObject> stoppedAtLimit) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            UUID requestId = UUID.randomUUID();
            log.warn("AI request to {} returned HTTP {} (requestId={})", provider, response.statusCode(), requestId);
            throw new AIServiceException(provider + " returned HTTP " + response.statusCode() + " (requestId=" + requestId + ")",
                    response.statusCode(), retryAfter(response.headers()));
        }
        JsonObject json = null;
        String text = null;
        try {
            json = gson.fromJson(response.body(), JsonObject.class);
            JsonElement reply = replyPath.apply(json);
            if (reply != null && reply.isJsonPrimitive()) text = reply.getAsString();
        } catch (RuntimeException unexpectedShape) {
            // Reported below. A blocked prompt or a tool-only answer arrives as HTTP 200 without reply text.
        }
        boolean atLimit = json != null && reachedLimit(json, stoppedAtLimit);
        if (text != null && !text.isBlank()) {
            if (atLimit) log.warn("AI reply from {} stopped at the output token limit and may be incomplete", provider);
            return text;
        }
        // A reasoning model can spend the whole limit before writing any text.
        String reason = atLimit ? " because it reached the output token limit" : "";
        UUID requestId = UUID.randomUUID();
        log.warn("AI request to {} returned HTTP 200 without reply text{} (requestId={})", provider, reason, requestId);
        throw new AIServiceException(
                provider + " returned HTTP 200 without reply text" + reason + " (requestId=" + requestId + ")", 200);
    }

    private static boolean reachedLimit(JsonObject json, Predicate<JsonObject> stoppedAtLimit) {
        try {
            return stoppedAtLimit.test(json);
        } catch (RuntimeException noStopReason) {
            return false;
        }
    }

    private static boolean isString(JsonElement element, String value) {
        return element != null && element.isJsonPrimitive() && value.equals(element.getAsString());
    }

    /** The configured limit, or the default for providers that always receive one. */
    private int limitOrDefault() {
        return maxTokens != null ? maxTokens : DEFAULT_MAX_TOKENS;
    }

    /** The first element of {@code blocks} that carries a "text" member, skipping reasoning and tool blocks. */
    private static JsonElement firstText(JsonArray blocks) {
        for (JsonElement block : blocks) {
            JsonElement text = block.getAsJsonObject().get("text");
            if (text != null && text.isJsonPrimitive()) return text;
        }
        return null;
    }

    private String sendOpenAIFormat(ChatRequest chat) throws Exception {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", chat.model());
        // Reasoning models reject max_tokens. Its replacement also counts reasoning tokens.
        requestBody.addProperty("max_completion_tokens", limitOrDefault());

        JsonArray messagesArray = new JsonArray();
        for (ChatMessage msg : chat.messages()) {
            JsonObject msgObj = new JsonObject();
            msgObj.addProperty("role", msg.role());
            msgObj.addProperty("content", msg.content());
            messagesArray.add(msgObj);
        }
        requestBody.add("messages", messagesArray);

        HttpRequest request = chat.newHttpRequest()
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(requestBody)))
                .build();

        return requestReply(request,
                json -> firstChoice(json).getAsJsonObject("message").get("content"),
                json -> isString(firstChoice(json).get("finish_reason"), "length"));
    }

    private static JsonObject firstChoice(JsonObject json) {
        return json.getAsJsonArray("choices").get(0).getAsJsonObject();
    }

    private String sendGeminiFormat(ChatRequest chat) throws Exception {
        JsonObject requestBody = new JsonObject();
        JsonArray contents = new JsonArray();

        for (ChatMessage msg : chat.messages()) {
            if ("system".equals(msg.role())) continue;
            JsonObject content = new JsonObject();
            content.addProperty("role", "user".equals(msg.role()) ? "user" : "model");
            JsonArray parts = new JsonArray();
            JsonObject part = new JsonObject();
            part.addProperty("text", msg.content());
            parts.add(part);
            content.add("parts", parts);
            contents.add(content);
        }
        requestBody.add("contents", contents);

        // الباگ الأصلي: كان بيتجاهل رسالة الـ system تمامًا مع Gemini (لأنه كان بيعمل continue
        // وميحطّهاش في أي مكان). الصح إنها تتبعت كـ systemInstruction منفصل.
        chat.messages().stream()
                .filter(m -> "system".equals(m.role()))
                .findFirst()
                .ifPresent(sys -> {
                    JsonObject systemInstruction = new JsonObject();
                    JsonArray parts = new JsonArray();
                    JsonObject part = new JsonObject();
                    part.addProperty("text", sys.content());
                    parts.add(part);
                    systemInstruction.add("parts", parts);
                    requestBody.add("systemInstruction", systemInstruction);
                });

        // Sent only when configured: thinking tokens count against it, and the model's own limit applies otherwise.
        if (maxTokens != null) {
            JsonObject generationConfig = new JsonObject();
            generationConfig.addProperty("maxOutputTokens", maxTokens);
            requestBody.add("generationConfig", generationConfig);
        }

        HttpRequest request = chat.newHttpRequest()
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(requestBody)))
                .build();

        return requestReply(request,
                json -> firstText(firstCandidate(json).getAsJsonObject("content").getAsJsonArray("parts")),
                json -> {
                    // CONTINUATION: the reply reached Gemini's per-request token limit before it was complete.
                    JsonElement reason = firstCandidate(json).get("finishReason");
                    return isString(reason, "MAX_TOKENS") || isString(reason, "CONTINUATION");
                });
    }

    private static JsonObject firstCandidate(JsonObject json) {
        return json.getAsJsonArray("candidates").get(0).getAsJsonObject();
    }

    private String sendAnthropicFormat(ChatRequest chat) throws Exception {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", chat.model());
        requestBody.addProperty("max_tokens", limitOrDefault()); // Required by Anthropic

        JsonArray messagesArray = new JsonArray();
        for (ChatMessage msg : chat.messages()) {
            if ("system".equals(msg.role())) {
                requestBody.addProperty("system", msg.content());
            } else {
                JsonObject msgObj = new JsonObject();
                msgObj.addProperty("role", msg.role());
                msgObj.addProperty("content", msg.content());
                messagesArray.add(msgObj);
            }
        }
        requestBody.add("messages", messagesArray);

        HttpRequest request = chat.newHttpRequest()
                .header("Content-Type", "application/json")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(requestBody)))
                .build();

        return requestReply(request,
                json -> firstText(json.getAsJsonArray("content")),
                json -> isString(json.get("stop_reason"), "max_tokens"));
    }

    private String sendOllamaFormat(ChatRequest chat) throws Exception {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", chat.model());
        requestBody.addProperty("stream", false);

        JsonArray messagesArray = new JsonArray();
        for (ChatMessage msg : chat.messages()) {
            JsonObject msgObj = new JsonObject();
            msgObj.addProperty("role", msg.role());
            msgObj.addProperty("content", msg.content());
            messagesArray.add(msgObj);
        }
        requestBody.add("messages", messagesArray);

        // Sent only when configured; otherwise Ollama's own default applies, as in 1.3.0.
        if (maxTokens != null) {
            JsonObject options = new JsonObject();
            options.addProperty("num_predict", maxTokens);
            requestBody.add("options", options);
        }

        HttpRequest request = chat.newHttpRequest()
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(requestBody)))
                .build();

        return requestReply(request,
                json -> json.getAsJsonObject("message").get("content"),
                json -> isString(json.get("done_reason"), "length"));
    }

}
