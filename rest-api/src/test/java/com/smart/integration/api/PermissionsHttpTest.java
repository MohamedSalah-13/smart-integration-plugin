package com.smart.integration.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * assistant may only chat, notifier may only send WhatsApp messages, and backoffice has no entry, so it keeps
 * every operation as before permissions existed.
 */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "integration.api.keys.assistant=assistant-permission-key",
        "integration.api.keys.notifier=notifier-permission-key",
        "integration.api.keys.backoffice=backoffice-permission-key",
        "integration.api.permissions.assistant=chat",
        "integration.api.permissions.notifier[0]=whatsapp"})
@ActiveProfiles("whatsapp")
@ExtendWith(OutputCaptureExtension.class)
class PermissionsHttpTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger chats = new AtomicInteger();
    private static final AtomicInteger sends = new AtomicInteger();
    private static final Map<String, String> CHAT = Map.of("sessionId", "permission-session", "message", "private chat text");
    private static final Map<String, String> TEXT = Map.of("phone", "+201234567890", "message", "private whatsapp text");
    private static final Map<String, String> TEMPLATE = Map.of("phone", "+201234567890", "template", "order_ready", "language", "ar");
    private static HttpServer gateway;
    @Autowired TestRestTemplate http;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping routes;

    @DynamicPropertySource
    static void providers(DynamicPropertyRegistry properties) throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/chat", exchange -> {
            chats.incrementAndGet();
            respond(exchange, "{\"message\":{\"content\":\"ok\"}}");
        });
        gateway.createContext("/send", exchange -> {
            sends.incrementAndGet();
            respond(exchange, "{}");
        });
        gateway.start();
        String base = "http://127.0.0.1:" + gateway.getAddress().getPort();
        properties.add("smart-integration.ai.endpoint", () -> base + "/chat");
        properties.add("WHATSAPP_URL", () -> base + "/send");
        properties.add("WHATSAPP_TOKEN", () -> "permission-test-token");
    }

    @AfterAll
    static void stopGateway() {
        if (gateway != null) gateway.stop(0);
    }

    @Test
    void chatOnlyApplicationIsRefusedWhatsAppBeforeAnyProviderCall(CapturedOutput output) throws Exception {
        assertThat(post("/api/v1/ai/chat", CHAT, "assistant-permission-key").getStatusCode()).isEqualTo(HttpStatus.OK);

        int sendsBefore = sends.get();
        for (var route : Map.of("/api/v1/whatsapp/messages", TEXT, "/api/v1/whatsapp/templates", TEMPLATE).entrySet()) {
            var response = post(route.getKey(), route.getValue(), "assistant-permission-key");
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(JSON.readTree(response.getBody())).isEqualTo(JSON.readTree("""
                    {"type": "about:blank", "title": "Forbidden", "status": 403,
                     "detail": "This application is not permitted to use the whatsapp operation.",
                     "instance": "%s"}""".formatted(route.getKey())));
        }
        // Refused before the body is read, so an invalid body is not reported as one.
        assertThat(post("/api/v1/whatsapp/messages", Map.of(), "assistant-permission-key").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(sends.get()).isEqualTo(sendsBefore);

        assertThat(output.getOut()).containsOnlyOnce("chat app=assistant chars=17 outcome=ok");
        // One audit line per refused request.
        assertThat(output.getOut().split("forbidden app=assistant operation=whatsapp", -1)).hasSize(3 + 1);
        assertThat(output.getOut()).doesNotContain("whatsapp app=assistant", "whatsapp-template app=assistant",
                "private whatsapp text", "+201234567890", "permission-key", "permission-test-token");
    }

    @Test
    void whatsAppOnlyApplicationIsRefusedChatBeforeAnyProviderCall(CapturedOutput output) {
        int chatsBefore = chats.get();
        var refused = post("/api/v1/ai/chat", CHAT, "notifier-permission-key");
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(refused.getBody()).contains("not permitted to use the chat operation");
        assertThat(chats.get()).isEqualTo(chatsBefore);

        assertThat(post("/api/v1/whatsapp/messages", TEXT, "notifier-permission-key").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(output.getOut()).contains("forbidden app=notifier operation=chat")
                .doesNotContain("chat app=notifier", "private chat text", "permission-session");
    }

    @Test
    void applicationWithoutAnEntryKeepsEveryOperation() {
        assertThat(post("/api/v1/ai/chat", CHAT, "backoffice-permission-key").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(post("/api/v1/whatsapp/messages", TEXT, "backoffice-permission-key").getStatusCode())
                .isEqualTo(HttpStatus.OK);
        // The generic provider has no templates, so passing the permission check ends in 501, not 403.
        assertThat(post("/api/v1/whatsapp/templates", TEMPLATE, "backoffice-permission-key").getStatusCode())
                .isEqualTo(HttpStatus.NOT_IMPLEMENTED);
    }

    @Test
    void everyApiRouteDeclaresTheOperationItNeeds() {
        var apiRoutes = routes.getHandlerMethods().entrySet().stream()
                .filter(route -> route.getKey().getPatternValues().stream().anyMatch(path -> path.startsWith("/api/")))
                .toList();
        assertThat(apiRoutes).isNotEmpty().allSatisfy(route ->
                assertThat(route.getValue().hasMethodAnnotation(RequiresOperation.class)).as(route.getKey().toString()).isTrue());
    }

    private ResponseEntity<String> post(String path, Object body, String key) {
        var headers = new HttpHeaders();
        headers.set("X-API-Key", key);
        return http.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try (exchange) {
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
