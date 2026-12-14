package com.smart.integration.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpEntity;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("whatsapp")
@ExtendWith(OutputCaptureExtension.class)
class IntegrationHttpTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger sends = new AtomicInteger();
    private static final AtomicInteger chats = new AtomicInteger();
    private static final AtomicReference<JsonNode> lastSend = new AtomicReference<>();
    private static final AtomicReference<String> lastAuth = new AtomicReference<>();
    private static HttpServer gateway;
    @Autowired TestRestTemplate http;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry properties) throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/chat", exchange -> {
            chats.incrementAndGet();
            var messages = JSON.readTree(exchange.getRequestBody()).path("messages");
            String latest = messages.get(messages.size() - 1).path("content").asString();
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
            switch (payload.path("message").asString()) {
                case "fail" -> respond(exchange, 403, "private WhatsApp diagnostic");
                case "reported-failure" -> respond(exchange, 200, "{\"success\":false,\"error\":\"private WhatsApp diagnostic\"}");
                case "outage" -> respond(exchange, 503, "private WhatsApp diagnostic");
                default -> respond(exchange, 202, "{}");
            }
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
        return result.getBody().path("reply").asString();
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
    void rejectsOversizedMessagesAndNonInternationalPhonesBeforeCallingProviders() {
        int sendsBefore = sends.get();
        int chatsBefore = chats.get();
        String longestChat = "a".repeat(IntegrationController.MAX_CHAT_MESSAGE_CHARS);
        String longestText = "a".repeat(IntegrationController.MAX_WHATSAPP_MESSAGE_CHARS);

        assertThat(post("/api/v1/ai/chat", Map.of("sessionId", "limits", "message", longestChat + "a")))
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(post("/api/v1/whatsapp/messages", Map.of("phone", "+201111111111", "message", longestText + "a")))
                .isEqualTo(HttpStatus.BAD_REQUEST);
        for (String phone : java.util.List.of("123", "201111111111", "+0201111111111", "+20 111 111 1111", "+2011111111111111")) {
            assertThat(post("/api/v1/whatsapp/messages", Map.of("phone", phone, "message", "hello")))
                    .as(phone).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(sends.get()).isEqualTo(sendsBefore);
        assertThat(chats.get()).isEqualTo(chatsBefore);

        assertThat(post("/api/v1/ai/chat", Map.of("sessionId", "limits", "message", longestChat))).isEqualTo(HttpStatus.OK);
        assertThat(post("/api/v1/whatsapp/messages", Map.of("phone", "+201111111111", "message", longestText)))
                .isEqualTo(HttpStatus.OK);
    }

    private HttpStatus post(String path, Map<String, String> body) {
        return HttpStatus.valueOf(http.postForEntity(path, authenticated(body, "orders-test-key"), String.class)
                .getStatusCode().value());
    }

    @Test
    void auditLinesNameTheApplicationWithoutMessageTextOrFullPhoneNumbers(CapturedOutput output) {
        http.postForEntity("/api/v1/whatsapp/messages",
                authenticated(Map.of("phone", "+201234567890", "message", "audit-secret-text"), "support-test-key"), String.class);
        http.postForEntity("/api/v1/whatsapp/messages",
                authenticated(Map.of("phone", "+201234567890", "message", "fail"), "support-test-key"), String.class);
        http.postForEntity("/api/v1/ai/chat",
                authenticated(Map.of("sessionId", "audit-session", "message", "audit-secret-text"), "orders-test-key"), String.class);
        http.postForEntity("/api/v1/ai/chat",
                authenticated(Map.of("sessionId", "audit-session", "message", "fail"), "orders-test-key"), String.class);

        assertThat(output.getOut()).contains(
                "whatsapp app=support to=***7890 chars=17 accepted=true providerStatus=202",
                "whatsapp app=support to=***7890 chars=4 accepted=false providerStatus=403",
                "chat app=orders chars=17 outcome=ok",
                "chat app=orders chars=4 outcome=failed");
        assertThat(output.getOut()).doesNotContain("audit-secret-text", "+201234567890", "audit-session", "test-key");
    }

    @Test
    void providerWithoutTemplatesAnswersNotImplementedAndSendsNothing() {
        int before = sends.get();
        var response = http.postForEntity("/api/v1/whatsapp/templates", authenticated(
                Map.of("phone", "+201111111111", "template", "order_ready", "language", "ar"), "orders-test-key"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_IMPLEMENTED);
        assertThat(response.getBody()).contains("does not support template messages");
        assertThat(sends.get()).isEqualTo(before);
    }

    @Test
    void receiptOmitsMessageIdWhenTheProviderReturnsNone() {
        var result = http.postForEntity("/api/v1/whatsapp/messages",
                authenticated(Map.of("phone", "+201111111111", "message", "hello"), "orders-test-key"), JsonNode.class);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().has("messageId")).isFalse();
    }

    @Test
    void providerFailuresDoNotExposeProviderResponses() {
        var ai = http.postForEntity("/api/v1/ai/chat", authenticated(Map.of("sessionId","A", "message","fail"), "orders-test-key"), String.class);
        var wa = http.postForEntity("/api/v1/whatsapp/messages", authenticated(Map.of("phone","+201111111111", "message","fail"), "orders-test-key"), String.class);
        for (var response : java.util.List.of(ai, wa)) {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
            assertThat(response.getBody()).contains("Provider request failed").doesNotContain("private", "local-test-key");
        }
    }

    /** Compared as text, because the JSON library's defaults decide the order of the fields. */
    @Test
    void errorBodiesKeepTheirFieldsAndTheirOrder() {
        String problem = "{\"type\":\"about:blank\",\"title\":\"%s\",\"status\":%d,\"detail\":\"%s\",\"instance\":\"/api/v1/ai/chat\"}";

        assertThat(chatBody(Map.of("message", "hello")))
                .isEqualTo(problem.formatted("Bad Request", 400, "Invalid request content."));
        assertThat(chatBody("{"))
                .isEqualTo(problem.formatted("Bad Request", 400, "Failed to read request"));
        assertThat(chatBody(Map.of("sessionId", "error-body", "message", "fail")))
                .isEqualTo(problem.formatted("Bad Gateway", 502, "Provider request failed."));
    }

    /**
     * The client may send again only when the message was certainly not sent: after HTTP 4xx or an answer that
     * reports a failure, but not after HTTP 5xx.
     */
    @Test
    void failedSendsSayWhetherTheMessageMayHaveBeenSent(CapturedOutput output) {
        String problem = "{\"type\":\"about:blank\",\"title\":\"Bad Gateway\",\"status\":502,"
                + "\"detail\":\"Provider request failed.\",\"instance\":\"/api/v1/whatsapp/messages\",\"outcomeUnknown\":%s}";

        assertThat(failedSend("fail")).isEqualTo(problem.formatted(false));
        assertThat(failedSend("reported-failure")).isEqualTo(problem.formatted(false));
        assertThat(failedSend("outage")).isEqualTo(problem.formatted(true));
        assertThat(output.getOut()).contains("whatsapp app=orders to=***1111 chars=16 accepted=false providerStatus=200");
    }

    private String failedSend(String message) {
        var response = http.postForEntity("/api/v1/whatsapp/messages",
                authenticated(Map.of("phone", "+201111111111", "message", message), "orders-test-key"), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        return response.getBody();
    }

    @Test
    void contentAfterTheJsonObjectIsStillIgnored() {
        assertThat(chatBody("{\"sessionId\":\"trailing\",\"message\":\"hello\"} {}")).isEqualTo("{\"reply\":\"2\"}");
    }

    private String chatBody(Object body) {
        var headers = new HttpHeaders();
        headers.set("X-API-Key", "orders-test-key");
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.postForEntity("/api/v1/ai/chat", new HttpEntity<>(body, headers), String.class).getBody();
    }

    private static void respond(HttpExchange exchange, int status, String message) throws IOException {
        try (exchange) {
            byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
