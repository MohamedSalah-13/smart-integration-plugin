package example.orders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIProvider;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.ai.ChatRequest;
import com.smart.integration.whatsapp.WhatsAppProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OrderNotificationsTest {
    private final ObjectMapper json = new ObjectMapper();
    private final CountDownLatch releaseSlowRequests = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private HttpServer server;
    private URI base;

    @BeforeEach
    void startGateways() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/slow", exchange -> {
            try {
                releaseSlowRequests.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 503, "{}");
        });
        server.start();
        base = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterEach
    void stopGateways() {
        releaseSlowRequests.countDown();
        server.stop(0);
        executor.shutdownNow();
    }

    @Test
    void orderUpdateUsesBothExternalProvidersAndTheirOwnWireFormats() throws Exception {
        var chat = new AtomicReference<JsonNode>();
        var notification = new AtomicReference<JsonNode>();
        var chatKey = new AtomicReference<String>();
        var messagingKey = new AtomicReference<String>();
        server.createContext("/company/chat", exchange -> {
            chatKey.set(exchange.getRequestHeaders().getFirst("X-Service-Key"));
            chat.set(json.readTree(exchange.getRequestBody()));
            respond(exchange, 200, "{\"reply\":\"طلبك جاهز للاستلام\"}");
        });
        server.createContext("/company/notify", exchange -> {
            messagingKey.set(exchange.getRequestHeaders().getFirst("Authorization"));
            notification.set(json.readTree(exchange.getRequestBody()));
            respond(exchange, 202, "{}");
        });
        var orders = new OrderNotifications(base.resolve("/company/chat"), "chat-key", Duration.ofSeconds(3),
                base.resolve("/company/notify"), "notify-key", Duration.ofSeconds(2));
        var result = orders.notifyCustomer("A17", "+201111111111", "ready for pickup");
        assertTrue(result.success());
        assertEquals(202, result.statusCode());
        assertEquals("chat-key", chatKey.get());
        assertEquals("Bearer notify-key", messagingKey.get());
        assertEquals("order-writer", chat.get().path("engine").asText());
        assertEquals("system", chat.get().at("/conversation/0/role").asText());
        assertEquals("Order A17: ready for pickup", chat.get().at("/conversation/1/content").asText());
        assertEquals("+201111111111", notification.get().path("recipient").asText());
        assertEquals("طلبك جاهز للاستلام", notification.get().path("notification").asText());
    }

    @Test
    void externalAIReceivesImmutableHistoryAndOnlyCompletedTurns() throws Exception {
        List<ChatRequest> seen = new ArrayList<>();
        var client = new SmartIntegrationClient.Builder()
                .withAIEndpoint(base.resolve("/chat"))
                .withAITimeout(Duration.ofSeconds(4))
                .withSystemPrompt(null)
                .withAIProvider(request -> {
                    seen.add(request);
                    if (seen.size() == 2) throw new IOException("gateway unavailable");
                    return "ok";
                }).build();
        client.askAI("A", "one");
        assertThrows(AIServiceException.class, () -> client.askAI("A", "failed"));
        client.askAI("A", "next");
        client.askAI("B", "separate");
        client.clearAIChat("A");
        client.askAI("A", "fresh");
        assertEquals(base.resolve("/chat"), seen.getFirst().endpoint());
        assertEquals(Duration.ofSeconds(4), seen.getFirst().timeout());
        assertThrows(UnsupportedOperationException.class, () -> seen.getFirst().messages().clear());
        assertEquals(1, seen.getFirst().messages().size());
        assertEquals(List.of("one", "ok", "next"), seen.get(2).messages().stream().map(m -> m.content()).toList());
        assertEquals(1, seen.get(3).messages().size());
        assertEquals(1, seen.getLast().messages().size());
    }

    @ParameterizedTest
    @EnumSource(AIProvider.class)
    void builtInChatHonorsEndpointAndRequestTimeout(AIProvider provider) {
        var client = new SmartIntegrationClient.Builder().withAI(provider, "key")
                .withAIEndpoint(base.resolve("/slow")).withAITimeout(Duration.ofMillis(200)).build();
        var failure = assertThrows(AIServiceException.class, () -> client.askAI("hello"));
        assertInstanceOf(HttpTimeoutException.class, failure.getCause());
    }

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void builtInWhatsAppHonorsRequestTimeout(WhatsAppProvider provider) {
        var client = new SmartIntegrationClient.Builder()
                .withWhatsAppTimeout(Duration.ofMillis(200))
                .withWhatsApp(provider, base.resolve("/slow").toString(), "token").build();
        var result = client.sendWhatsAppMessage("123", "hello");
        assertFalse(result.success());
        assertEquals(-1, result.statusCode());
        assertTimedOut(result.errorMessage());
    }

    @Test
    void externalProvidersHonorIndependentRequestTimeouts() throws Exception {
        server.createContext("/fast-chat", exchange -> respond(exchange, 200, "{\"reply\":\"ready\"}"));
        var slowChat = new OrderNotifications(base.resolve("/slow"), "key", Duration.ofMillis(200),
                base.resolve("/unused"), "token", Duration.ofSeconds(3));
        var failure = assertThrows(AIServiceException.class, () -> slowChat.notifyCustomer("A", "123", "ready"));
        assertInstanceOf(HttpTimeoutException.class, failure.getCause());
        var slowMessaging = new OrderNotifications(base.resolve("/fast-chat"), "key", Duration.ofSeconds(3),
                base.resolve("/slow"), "token", Duration.ofMillis(200));
        var result = slowMessaging.notifyCustomer("B", "456", "ready");
        assertFalse(result.success());
        assertTimedOut(result.errorMessage());
    }

    /**
     * A send reports the exception's simple name. When the timeout expires before the connection is set up, as
     * under load, the JDK throws HttpConnectTimeoutException, a subclass of HttpTimeoutException.
     */
    private static void assertTimedOut(String errorMessage) {
        assertTrue(errorMessage.startsWith("HttpTimeoutException:")
                || errorMessage.startsWith("HttpConnectTimeoutException:"), errorMessage);
    }

    @Test
    void rejectsUnusableSettingsBeforeSending() {
        var builder = new SmartIntegrationClient.Builder();
        assertThrows(IllegalArgumentException.class, () -> builder.withAITimeout(Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> builder.withWhatsAppTimeout(Duration.ofSeconds(-1)));
        assertThrows(IllegalArgumentException.class, () -> builder.withAIEndpoint(URI.create("relative")));
        assertThrows(IllegalStateException.class, () -> builder.withAIProvider(chat -> "ok").build());
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        try (exchange) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
