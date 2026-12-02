package example.orders;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.ai.ChatProvider;
import com.smart.integration.ai.ChatRequest;
import com.smart.integration.whatsapp.AbstractJsonWhatsAppSender;
import com.smart.integration.whatsapp.WhatsAppSender.SendResult;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class OrderNotifications {
    private final SmartIntegrationClient client;

    public OrderNotifications(URI aiUrl, String aiKey, Duration aiTimeout,
                              URI messagingUrl, String messagingToken, Duration messagingTimeout) {
        client = new SmartIntegrationClient.Builder()
                .withAIProvider(new OrderChatProvider(aiKey))
                .withAIEndpoint(aiUrl)
                .withAITimeout(aiTimeout)
                .withAIModel("order-writer")
                .withSystemPrompt("Write a short customer notification using only the supplied order details.")
                .withWhatsAppSender(OrderSender::new, messagingUrl.toString(), messagingToken)
                .withWhatsAppTimeout(messagingTimeout)
                .build();
    }

    public SendResult notifyCustomer(String orderId, String phone, String status) throws AIServiceException {
        String reply = client.askAI(orderId, "Order " + orderId + ": " + status);
        return client.sendWhatsAppMessage(phone, reply);
    }

    // This gateway takes a model and conversation, then returns a JSON object with a "reply" field.
    static final class OrderChatProvider implements ChatProvider {
        private final ObjectMapper json = new ObjectMapper();
        private final HttpClient http = HttpClient.newHttpClient();
        private final String key;

        OrderChatProvider(String key) {
            this.key = key;
        }

        @Override
        public String reply(ChatRequest chat) throws IOException, InterruptedException {
            ObjectNode body = json.createObjectNode().put("engine", chat.model());
            body.set("conversation", json.valueToTree(chat.messages()));
            HttpRequest request = chat.newHttpRequest()
                    .header("X-Service-Key", key)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) throw new IOException("Chat gateway returned HTTP " + response.statusCode());
            JsonNode reply = json.readTree(response.body()).path("reply");
            if (!reply.isTextual()) throw new IOException("Chat gateway response is missing reply");
            return reply.textValue();
        }
    }

    // The library sends the JSON with Bearer authentication and the configured timeout.
    static final class OrderSender extends AbstractJsonWhatsAppSender {
        OrderSender(Duration timeout) {
            super(timeout);
        }

        @Override
        protected ObjectNode buildPayload(String phone, String message) {
            return JSON.createObjectNode().put("recipient", phone).put("notification", message);
        }
    }
}
