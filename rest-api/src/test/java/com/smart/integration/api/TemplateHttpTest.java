package com.smart.integration.api;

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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the API against a local stand-in for Meta's Cloud API, the built-in provider with template messages. */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("whatsapp")
@ExtendWith(OutputCaptureExtension.class)
class TemplateHttpTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger sends = new AtomicInteger();
    private static final AtomicReference<JsonNode> lastSend = new AtomicReference<>();
    private static final AtomicReference<String> lastAuth = new AtomicReference<>();
    private static HttpServer meta;
    @Autowired TestRestTemplate http;

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry properties) throws IOException {
        meta = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        meta.createContext("/messages", exchange -> {
            sends.incrementAndGet();
            JsonNode payload = JSON.readTree(exchange.getRequestBody());
            lastSend.set(payload);
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            boolean unknownTemplate = payload.path("template").path("name").asString().equals("missing_template");
            byte[] body = (unknownTemplate
                    ? "{\"error\":{\"code\":132001,\"message\":\"private Meta diagnostic\"}}"
                    : "{\"messaging_product\":\"whatsapp\",\"messages\":[{\"id\":\"wamid.TEST123\"}]}")
                    .getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(unknownTemplate ? 404 : 200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        meta.start();
        properties.add("WHATSAPP_PROVIDER", () -> "meta_cloud");
        properties.add("WHATSAPP_URL", () -> "http://127.0.0.1:" + meta.getAddress().getPort() + "/messages");
        properties.add("WHATSAPP_TOKEN", () -> "meta-test-token");
        properties.add("integration.api.keys.orders", () -> "orders-template-key");
    }

    @AfterAll
    static void stopProvider() {
        if (meta != null) meta.stop(0);
    }

    @Test
    void templateIsSentWithServerCredentialsAndReturnsTheProviderMessageId(CapturedOutput output) throws Exception {
        var response = post("/api/v1/whatsapp/templates", Map.of("phone", "+201234567890", "template", "order_ready",
                "language", "ar", "values", List.of("A-17", "private-branch-name")), "orders-template-key");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(JSON.readTree(
                "{\"accepted\":true,\"providerStatusCode\":200,\"messageId\":\"wamid.TEST123\"}"));
        assertThat(lastAuth.get()).isEqualTo("Bearer meta-test-token");
        assertThat(lastSend.get()).isEqualTo(JSON.readTree("""
                {
                  "messaging_product": "whatsapp",
                  "recipient_type": "individual",
                  "to": "+201234567890",
                  "type": "template",
                  "template": {
                    "name": "order_ready",
                    "language": {"code": "ar"},
                    "components": [{"type": "body", "parameters": [
                      {"type": "text", "text": "A-17"},
                      {"type": "text", "text": "private-branch-name"}
                    ]}]
                  }
                }"""));
        assertThat(output.getOut())
                .contains("whatsapp-template app=orders to=***7890 template=order_ready values=2 accepted=true providerStatus=200")
                .doesNotContain("private-branch-name", "+201234567890", "template-key", "meta-test-token");
    }

    @Test
    void templateWithoutValuesAndTextMessagesAlsoReturnTheMessageId() {
        var template = post("/api/v1/whatsapp/templates",
                Map.of("phone", "+201234567890", "template", "hello_world", "language", "en_US"), "orders-template-key");
        assertThat(template.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(lastSend.get().path("template").has("components")).isFalse();

        var text = post("/api/v1/whatsapp/messages",
                Map.of("phone", "+201234567890", "message", "hello"), "orders-template-key");
        assertThat(text.getBody().path("messageId").asString()).isEqualTo("wamid.TEST123");
        assertThat(lastSend.get().path("type").asString()).isEqualTo("text");
    }

    @Test
    void invalidTemplateRequestsAndMissingKeysNeverReachTheProvider() {
        int before = sends.get();
        Map<String, Object> valid = Map.of("phone", "+201234567890", "template", "order_ready", "language", "ar");
        List<Map<String, Object>> invalid = List.of(
                with(valid, "phone", "01234567890"),
                with(valid, "template", "Order Ready"),
                with(valid, "template", "order_ready\nforged audit line"),
                with(valid, "template", null),
                with(valid, "language", "arabic-egypt"),
                with(valid, "language", null),
                with(valid, "values", List.of("A-17", " ")),
                with(valid, "values", List.of("a".repeat(IntegrationController.MAX_TEMPLATE_VALUE_CHARS + 1))),
                with(valid, "values", Collections.nCopies(IntegrationController.MAX_TEMPLATE_VALUES + 1, "x")));
        for (var body : invalid) {
            assertThat(post("/api/v1/whatsapp/templates", body, "orders-template-key").getStatusCode())
                    .as(String.valueOf(body)).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        for (String key : List.of("", "unknown-template-key")) {
            assertThat(post("/api/v1/whatsapp/templates", valid, key).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(sends.get()).isEqualTo(before);
    }

    @Test
    void rejectedTemplateReturnsBadGatewayWithoutProviderDetails() {
        var response = http.postForEntity("/api/v1/whatsapp/templates", authenticated(
                Map.of("phone", "+201234567890", "template", "missing_template", "language", "ar"),
                "orders-template-key"), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(response.getBody()).contains("Provider request failed", "\"outcomeUnknown\":false")
                .doesNotContain("private", "132001", "meta-test-token");
    }

    /**
     * The largest request that passes validation, as a client that escapes non-ASCII sends it: every value holds
     * 512 surrogate pairs, the 1,024 UTF-16 chars allowed, written as 12-byte \\uXXXX\\uXXXX escapes.
     */
    @Test
    void largestValidRequestFitsTheDefaultBodyLimit() throws Exception {
        String pair = "\\uD83D\\uDE00";
        String largest = largestTemplateRequest(pair.repeat(IntegrationController.MAX_TEMPLATE_VALUE_CHARS / 2));
        assertThat(largest.length()).isGreaterThan(123_000).isLessThanOrEqualTo(RequestSizeLimit.DEFAULT_MAX_REQUEST_BYTES);

        var accepted = http.postForEntity("/api/v1/whatsapp/templates", rawJson(largest), JsonNode.class);
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.OK);
        var parameters = lastSend.get().path("template").path("components").get(0).path("parameters");
        assertThat(parameters).hasSize(IntegrationController.MAX_TEMPLATE_VALUES);
        assertThat(parameters.get(0).path("text").asString()).isEqualTo("😀".repeat(512));

        // One more pair in a value fails validation, so no valid request is larger.
        String tooLong = largestTemplateRequest(pair.repeat(IntegrationController.MAX_TEMPLATE_VALUE_CHARS / 2 + 1));
        assertThat(http.postForEntity("/api/v1/whatsapp/templates", rawJson(tooLong), String.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void bodyOverTheDefaultLimitIsRefusedBeforeValidation() {
        int before = sends.get();
        String prefix = "{\"phone\":\"+201234567890\",\"template\":\"order_ready\",\"language\":\"ar\",\"values\":[\"";
        String suffix = "\"]}";
        String body = prefix + "a".repeat(RequestSizeLimit.DEFAULT_MAX_REQUEST_BYTES + 1 - prefix.length() - suffix.length()) + suffix;

        var response = http.postForEntity("/api/v1/whatsapp/templates", rawJson(body), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(response.getBody()).contains("The request body exceeds 131072 bytes.");
        assertThat(sends.get()).isEqualTo(before);
    }

    private static String largestTemplateRequest(String value) {
        String values = String.join(",", Collections.nCopies(IntegrationController.MAX_TEMPLATE_VALUES, "\"" + value + "\""));
        return "{\"phone\":\"+123456789012345\",\"template\":\"%s\",\"language\":\"abc_DEFG\",\"values\":[%s]}"
                .formatted("a".repeat(512), values);
    }

    private static HttpEntity<String> rawJson(String body) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key", "orders-template-key");
        return new HttpEntity<>(body, headers);
    }

    private static Map<String, Object> with(Map<String, Object> base, String field, Object value) {
        var copy = new java.util.HashMap<>(base);
        copy.put(field, value);
        return copy;
    }

    private ResponseEntity<JsonNode> post(String path, Map<String, ?> body, String key) {
        return http.postForEntity(path, authenticated(body, key), JsonNode.class);
    }

    private static HttpEntity<?> authenticated(Object body, String key) {
        var headers = new HttpHeaders();
        if (!key.isEmpty()) headers.set("X-API-Key", key);
        return new HttpEntity<>(body, headers);
    }
}
