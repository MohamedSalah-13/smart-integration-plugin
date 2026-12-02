package com.smart.integration.ai;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

final class BuiltInChatProvider implements ChatProvider {
    private static final Logger log = LoggerFactory.getLogger(BuiltInChatProvider.class);
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
    private final Gson gson = new Gson();
    private final AIProvider provider;
    private final String apiKey;

    BuiltInChatProvider(AIProvider provider, String apiKey) {
        this.provider = provider;
        this.apiKey = apiKey;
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

    private JsonObject sendRequest(HttpRequest request) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            UUID requestId = UUID.randomUUID();
            log.warn("AI request to {} returned HTTP {} (requestId={})", provider, response.statusCode(), requestId);
            throw new AIServiceException(provider + " returned HTTP " + response.statusCode() + " (requestId=" + requestId + ")");
        }
        return gson.fromJson(response.body(), JsonObject.class);
    }

    private String sendOpenAIFormat(ChatRequest chat) throws Exception {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", chat.model());
        requestBody.addProperty("max_tokens", 1000);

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

        JsonObject jsonResponse = sendRequest(request);
        return jsonResponse.getAsJsonArray("choices").get(0).getAsJsonObject()
                .getAsJsonObject("message").get("content").getAsString();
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

        HttpRequest request = chat.newHttpRequest()
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(requestBody)))
                .build();

        JsonObject jsonResponse = sendRequest(request);
        return jsonResponse.getAsJsonArray("candidates").get(0).getAsJsonObject()
                .getAsJsonObject("content").getAsJsonArray("parts")
                .get(0).getAsJsonObject().get("text").getAsString();
    }

    private String sendAnthropicFormat(ChatRequest chat) throws Exception {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", chat.model());
        requestBody.addProperty("max_tokens", 1000);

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

        JsonObject jsonResponse = sendRequest(request);
        return jsonResponse.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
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

        HttpRequest request = chat.newHttpRequest()
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(requestBody)))
                .build();

        JsonObject jsonResponse = sendRequest(request);
        return jsonResponse.getAsJsonObject("message").get("content").getAsString();
    }

}
