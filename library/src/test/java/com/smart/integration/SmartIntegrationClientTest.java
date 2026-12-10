package com.smart.integration;

import com.smart.integration.ai.AIProvider;
import com.smart.integration.ai.ChatProvider;
import com.smart.integration.ai.ChatRequest;
import com.smart.integration.whatsapp.WhatsAppProvider;
import com.smart.integration.whatsapp.WhatsAppSender;
import com.smart.integration.whatsapp.WhatsAppSenderFactory;
import com.smart.integration.whatsapp.WhatsAppTemplate;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmartIntegrationClientTest {

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void withWhatsApp_rejectsBlankCredentials_whenProviderGiven() {
        SmartIntegrationClient.Builder builder = new SmartIntegrationClient.Builder();
        assertThrows(IllegalArgumentException.class,
                () -> builder.withWhatsApp(WhatsAppProvider.GENERIC, "", "token"));
        assertThrows(IllegalArgumentException.class,
                () -> builder.withWhatsApp(WhatsAppProvider.GENERIC, "https://example.com", null));
    }

    @Test
    void sendWhatsAppMessage_throwsIllegalState_whenWhatsAppNotConfigured() {
        SmartIntegrationClient client = new SmartIntegrationClient.Builder().build();
        assertThrows(IllegalStateException.class, () -> client.sendWhatsAppMessage("+201234567890", "hi"));
    }

    @Test
    void askAI_throwsIllegalState_whenAiNotConfigured() {
        SmartIntegrationClient client = new SmartIntegrationClient.Builder().build();
        assertThrows(IllegalStateException.class, () -> client.askAI("hello"));
    }

    @Test
    void sendWhatsAppMessage_roundTripsThroughConfiguredProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] response = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";

        SmartIntegrationClient client = new SmartIntegrationClient.Builder()
                .withWhatsApp(WhatsAppProvider.GENERIC, url, "token")
                .build();

        WhatsAppSender.SendResult result = client.sendWhatsAppMessage("+201234567890", "hi");

        assertTrue(result.success());
        assertEquals(200, result.statusCode());
    }

    @Test
    void withAIMaxTokens_isRejectedForCustomProviderInEitherOrder() {
        URI endpoint = URI.create("http://localhost/chat");
        var after = new SmartIntegrationClient.Builder()
                .withAIProvider(request -> "ok").withAIEndpoint(endpoint).withAIMaxTokens(100);
        var before = new SmartIntegrationClient.Builder()
                .withAIMaxTokens(100).withAIProvider(request -> "ok").withAIEndpoint(endpoint);

        for (var builder : List.of(after, before)) {
            var failure = assertThrows(IllegalStateException.class, builder::build);
            assertTrue(failure.getMessage().contains("withAIMaxTokens"), failure.getMessage());
        }
    }

    @Test
    void withAIMaxTokens_reachesTheBuiltInProviderRequest() throws Exception {
        var body = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"message\":{\"content\":\"ok\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();

        SmartIntegrationClient client = new SmartIntegrationClient.Builder()
                .withAIMaxTokens(512) // Before withAI: the order of the builder calls does not matter.
                .withAI(AIProvider.LOCAL, null)
                .withAIEndpoint(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat"))
                .build();

        assertEquals("ok", client.askAI("hi"));
        assertTrue(body.get().contains("\"options\":{\"num_predict\":512}"), body.get());
    }

    @Test
    void theDefaultSystemPromptIsEnglish_andABlankPromptSendsNone() throws Exception {
        var body = new AtomicReference<String>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"message\":{\"content\":\"ok\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat");

        new SmartIntegrationClient.Builder().withAI(AIProvider.LOCAL, null).withAIEndpoint(endpoint).build().askAI("hi");
        assertTrue(body.get().contains("{\"role\":\"system\",\"content\":\"You are a helpful assistant. Keep replies short.\"}"),
                body.get());

        new SmartIntegrationClient.Builder().withAI(AIProvider.LOCAL, null).withAIEndpoint(endpoint)
                .withSystemPrompt(" ").build().askAI("hi");
        assertFalse(body.get().contains("\"system\""), body.get());
    }

    @Test
    void close_closesWhatTheClientCreated_andRejectsLaterCalls() {
        var closes = new AtomicInteger();
        WhatsAppSender sender = new WhatsAppSender() {
            @Override
            public SendResult send(String apiUrl, String apiToken, String phone, String message) {
                return SendResult.ok(200);
            }

            @Override
            public void close() {
                closes.incrementAndGet();
            }
        };
        var client = new SmartIntegrationClient.Builder()
                .withAI(AIProvider.LOCAL, null)
                .withWhatsAppSender(timeout -> sender, "https://example.test/send", "token")
                .build();

        client.close();
        client.close();

        assertEquals(1, closes.get(), "the sender made by the factory belongs to the client");
        List<Executable> calls = List.of(() -> client.askAI("hi"), () -> client.askAI("customer", "hi"),
                () -> client.sendWhatsAppMessage("+201234567890", "hi"),
                () -> client.sendWhatsAppTemplate("+201234567890", WhatsAppTemplate.of("order_ready", "en")));
        for (Executable call : calls) {
            var failure = assertThrows(IllegalStateException.class, call);
            assertEquals("SmartIntegrationClient is closed", failure.getMessage());
        }
        assertDoesNotThrow(() -> client.clearAIChat("customer"));
    }

    @Test
    void close_leavesTheApplicationsChatProviderOpen() {
        var closed = new AtomicBoolean();
        class ClosableProvider implements ChatProvider, AutoCloseable {
            @Override
            public String reply(ChatRequest request) {
                return "ok";
            }

            @Override
            public void close() {
                closed.set(true);
            }
        }
        var client = new SmartIntegrationClient.Builder().withAIProvider(new ClosableProvider())
                .withAIEndpoint(URI.create("http://127.0.0.1:9/")).build();

        client.close();

        assertFalse(closed.get());
    }

    @Test
    void withAI_doesNotRequireApiKey_forLocalProviderAtBuildTime() {
        // Ollama needs no API key, so build() accepts a missing one for LOCAL only.
        SmartIntegrationClient client = new SmartIntegrationClient.Builder()
                .withAI(AIProvider.LOCAL, null)
                .build();
        assertDoesNotThrow(() -> client.clearAIChat());
    }

    @Test
    void build_rejectsAMissingAiKey_insteadOfFailingOnTheFirstQuestion() {
        var builder = new SmartIntegrationClient.Builder().withAI(AIProvider.OPENAI, " ");
        var failure = assertThrows(IllegalArgumentException.class, builder::build);
        assertEquals("API Key is missing for provider: OPENAI", failure.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not a url", "ftp://example.com/send", "example.com/send", "http:///send",
            "https://bad host/send?token=SECRET"})
    void withWhatsApp_rejectsAUrlNoSenderCouldCall(String apiUrl) {
        for (WhatsAppProvider provider : WhatsAppProvider.values()) {
            var failure = assertThrows(IllegalArgumentException.class,
                    () -> new SmartIntegrationClient.Builder().withWhatsApp(provider, apiUrl, "token"));
            assertEquals("apiUrl must be an absolute http or https URL", failure.getMessage());
        }
        var custom = assertThrows(IllegalArgumentException.class, () -> new SmartIntegrationClient.Builder()
                .withWhatsAppSender(timeout -> WhatsAppSenderFactory.create(WhatsAppProvider.GENERIC), apiUrl, "token"));
        assertEquals("apiUrl must be an absolute http or https URL", custom.getMessage());
    }

    @Test
    void withWhatsApp_withoutProvider_stillTurnsWhatsAppOff() {
        var client = new SmartIntegrationClient.Builder().withWhatsApp(null, null, null).build();
        assertThrows(IllegalStateException.class, () -> client.sendWhatsAppMessage("+201234567890", "hi"));
    }
}
