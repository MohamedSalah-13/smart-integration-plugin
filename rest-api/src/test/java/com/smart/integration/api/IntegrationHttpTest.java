package com.smart.integration.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("whatsapp")
class IntegrationHttpTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger sends = new AtomicInteger();
    private static final AtomicReference<JsonNode> lastSend = new AtomicReference<>();
    private static final AtomicReference<String> lastAuth = new AtomicReference<>();
    private static HttpServer gateway;
    @Autowired TestRestTemplate http;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry properties) throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/chat", exchange -> {
            var messages = JSON.readTree(exchange.getRequestBody()).path("messages");
            String latest = messages.get(messages.size() - 1).path("content").asText();
            if (latest.equals("fail")) {
                respond(exchange, 429, "private AI diagnostic");
            } else {
                respond(exchange, 200, "{\"message\":{\"content\":\"" + messages.size() + "\"}}");
            }
        });
        gateway.createContext("/send", exchange -> {
            sends.incrementAndGet();
            var payload = JSON.readTree(exchange.getRequestBody());
            lastSend.set(payload);
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            if (payload.path("message").asText().equals("fail")) respond(exchange, 403, "private WhatsApp diagnostic");
            else respond(exchange, 202, "{}");
        });
        gateway.start();
        String base = "http://127.0.0.1:" + gateway.getAddress().getPort();
        properties.add("smart-integration.ai.endpoint", () -> base + "/chat");
        properties.add("smart-integration.ai.system-prompt", () -> "test system prompt");
        properties.add("WHATSAPP_URL", () -> base + "/send");
        properties.add("WHATSAPP_TOKEN", () -> "local-test-key");
        properties.add("integration.api.keys.orders", () -> "orders-test-key");
        properties.add("integration.api.keys.support", () -> "support-test-key");
    }

    @AfterAll
    static void stopGateway() {
        if (gateway != null) gateway.stop(0);
    }

    @Test
    void chatUsesTheSpecifiedSessionAcrossHttpCalls() {
        assertThat(chat("first")).isEqualTo("2");
        assertThat(chat("first")).isEqualTo("4");
        assertThat(chat("second")).isEqualTo("2");
    }

    @Test
    void sameSessionIdHasIndependentHistoryForEachApplication() {
        assertThat(chat("shared", "orders-test-key")).isEqualTo("2");
        assertThat(chat("shared", "support-test-key")).isEqualTo("2");
        assertThat(chat("shared", "orders-test-key")).isEqualTo("4");
        assertThat(chat("shared", "support-test-key")).isEqualTo("4");
    }

    @Test
    void bothRoutesRejectMissingAndUnknownKeysBeforeProcessingTheBody() {
        int before = sends.get();
        for (String path : java.util.List.of("/api/v1/ai/chat", "/api/v1/whatsapp/messages")) {
            for (String key : java.util.List.of("", "unknown-test-key")) {
                assertThat(http.postForEntity(path, authenticated(Map.of(), key), String.class).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED);
            }
        }
        assertThat(sends.get()).isEqualTo(before);
    }

    private static HttpEntity<?> authenticated(Object body, String key) {
        var headers = new HttpHeaders();
        if (!key.isEmpty()) headers.set("X-API-Key", key);
        return new HttpEntity<>(body, headers);
    }

    private String chat(String session) {
        return chat(session, "orders-test-key");
    }

    private String chat(String session, String key) {
        var result = http.postForEntity("/api/v1/ai/chat", authenticated(Map.of("sessionId", session, "message", "hello"), key), JsonNode.class);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        return result.getBody().path("reply").asText();
    }

    @Test
    void sendUsesServerCredentialsAndReturnsProviderAcceptance() {
        var body = Map.of("phone", "+201111111111", "message", "طلبك جاهز");
        var result = http.postForEntity("/api/v1/whatsapp/messages", authenticated(body, "orders-test-key"), JsonNode.class);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().path("accepted").asBoolean()).isTrue();
        assertThat(result.getBody().path("providerStatusCode").asInt()).isEqualTo(202);
        assertThat(lastSend.get()).isEqualTo(JSON.valueToTree(body));
        assertThat(lastAuth.get()).isEqualTo("Bearer local-test-key");
    }

    @Test
    void rejectsMissingSessionAndBlankRecipient() {
        int before = sends.get();
        assertThat(http.postForEntity("/api/v1/ai/chat", authenticated(Map.of("message","hello"), "orders-test-key"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(http.postForEntity("/api/v1/whatsapp/messages", authenticated(Map.of("phone"," ", "message","hello"), "orders-test-key"), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sends.get()).isEqualTo(before);
    }

    @Test
    void providerFailuresDoNotExposeProviderResponses() {
        var ai = http.postForEntity("/api/v1/ai/chat", authenticated(Map.of("sessionId","A", "message","fail"), "orders-test-key"), String.class);
        var wa = http.postForEntity("/api/v1/whatsapp/messages", authenticated(Map.of("phone","123", "message","fail"), "orders-test-key"), String.class);
        for (var response : java.util.List.of(ai, wa)) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
            assertThat(response.getBody()).contains("Provider request failed").doesNotContain("private", "local-test-key");
        }
    }

    private static void respond(HttpExchange exchange, int status, String message) throws IOException {
        try (exchange) {
            byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
