package com.smart.integration.api;

import com.smart.integration.SmartIntegrationClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Each application keeps its AI conversations in its own client, so its 1,000-session limit is its own. */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "integration.api.keys.orders=orders-isolation-key",
        "integration.api.keys.support=support-isolation-key",
        "integration.api.requests-per-minute=5000"})
class ApplicationIsolationHttpTest {
    /** The library's in-memory session limit per client. */
    private static final int SESSIONS_PER_CLIENT = 1000;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicReference<String> lastConversation = new AtomicReference<>();
    private static HttpServer gateway;
    @Autowired TestRestTemplate http;
    @Autowired ApplicationChatClients applicationClients;
    @Autowired SmartIntegrationClient sharedClient;

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry properties) throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/chat", exchange -> {
            var messages = JSON.readTree(exchange.getRequestBody()).path("messages");
            lastConversation.set(messages.toString());
            byte[] body = ("{\"message\":{\"content\":\"" + messages.size() + "\"}}").getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        gateway.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        gateway.start();
        properties.add("smart-integration.ai.endpoint", () -> "http://127.0.0.1:" + gateway.getAddress().getPort() + "/chat");
        properties.add("smart-integration.ai.system-prompt", () -> "isolation system prompt");
    }

    @AfterAll
    static void stopGateway() {
        if (gateway != null) gateway.stop(0);
    }

    @Test
    void sameSessionIdNeverCarriesAnotherApplicationsHistory() {
        assertThat(chat("orders-isolation-key", "shared-id", "orders-only note")).isEqualTo("2");

        assertThat(chat("support-isolation-key", "shared-id", "support question")).isEqualTo("2");
        assertThat(lastConversation.get()).contains("support question").doesNotContain("orders-only note");

        assertThat(chat("orders-isolation-key", "shared-id", "orders follow-up")).isEqualTo("4");
        assertThat(lastConversation.get()).contains("orders-only note").doesNotContain("support question");
    }

    @Test
    void applicationFillingItsSessionsCannotEvictAnotherApplicationsHistory() throws Exception {
        assertThat(chat("orders-isolation-key", "kept", "remember this")).isEqualTo("2");
        assertThat(chat("support-isolation-key", "oldest", "first")).isEqualTo("2");

        // Both conversations above are older than every filler, so they would be the first to go.
        try (var pool = Executors.newFixedThreadPool(8)) {
            var fillers = IntStream.range(0, SESSIONS_PER_CLIENT)
                    .mapToObj(i -> pool.submit(() -> chat("support-isolation-key", "filler-" + i, "hello")))
                    .toList();
            for (var filler : fillers) assertThat(filler.get()).isEqualTo("2");
        }
        // Support's own store overflowed and dropped its oldest conversation...
        assertThat(chat("support-isolation-key", "oldest", "second")).isEqualTo("2");
        // ...while the orders conversation, older still, kept its history.
        assertThat(chat("orders-isolation-key", "kept", "still there?")).isEqualTo("4");
        assertThat(lastConversation.get()).contains("remember this");
    }

    @Test
    void eachApplicationReusesItsOwnClientAndNeverTheSharedOne() {
        var orders = applicationClients.forApplication("orders");
        assertThat(applicationClients.forApplication("orders")).isSameAs(orders);
        assertThat(applicationClients.forApplication("support")).isNotSameAs(orders).isNotSameAs(sharedClient);
        assertThat(orders).isNotSameAs(sharedClient);
    }

    private String chat(String key, String session, String message) {
        var headers = new HttpHeaders();
        headers.set("X-API-Key", key);
        var response = http.postForEntity("/api/v1/ai/chat",
                new HttpEntity<>(Map.of("sessionId", session, "message", message), headers), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().path("reply").asString();
    }
}
