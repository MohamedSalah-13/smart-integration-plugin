package example.bootorders;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.smart.integration.ai.AIServiceException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class OrderNotificationServiceTest {
    @Test
    void bootsFromYamlAndSendsAnOrderNotificationThroughTheInjectedClient() throws IOException, AIServiceException {
        var chat = new AtomicReference<JsonObject>();
        var notification = new AtomicReference<JsonObject>();
        var authorization = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", exchange -> {
            chat.set(readJson(exchange));
            respond(exchange, "{\"message\":{\"content\":\"Your order is ready.\"}}");
        });
        server.createContext("/whatsapp", exchange -> {
            notification.set(readJson(exchange));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, "{}");
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try (var context = new SpringApplicationBuilder(OrderNotificationsApplication.class).run(
                "--OLLAMA_CHAT_URL=" + base + "/api/chat",
                "--WHATSAPP_URL=" + base + "/whatsapp",
                "--WHATSAPP_TOKEN=example-token")) {
            var result = context.getBean(OrderNotificationService.class)
                    .notifyOrderReady("A17", "+201111111111");
            assertThat(result.success()).isTrue();
            assertThat(chat.get().get("model").getAsString()).isEqualTo("llama3.1");
            var messages = chat.get().getAsJsonArray("messages");
            assertThat(messages.get(0).getAsJsonObject().get("content").getAsString())
                    .isEqualTo("Write a short customer notification based on the order status.");
            assertThat(messages.get(1).getAsJsonObject().get("content").getAsString())
                    .isEqualTo("Order A17 is ready for pickup.");
            assertThat(authorization.get()).isEqualTo("Bearer example-token");
            assertThat(notification.get().get("phone").getAsString()).isEqualTo("+201111111111");
            assertThat(notification.get().get("message").getAsString()).isEqualTo("Your order is ready.");
        } finally {
            server.stop(0);
        }
    }

    private static JsonObject readJson(HttpExchange exchange) throws IOException {
        return JsonParser.parseString(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8))
                .getAsJsonObject();
    }

    private static void respond(HttpExchange exchange, String response) throws IOException {
        try (exchange) {
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }
}
