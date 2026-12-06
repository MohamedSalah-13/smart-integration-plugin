package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smart.integration.SmartIntegrationClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateMessageTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** The expected body is the template example from Meta's Cloud API documentation. */
    @Test
    void metaCloudSendsTheDocumentedTemplatePayloadThroughTheClient() throws Exception {
        AtomicReference<String> body = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            body.set(MockHttpServer.readBody(exchange));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            MockHttpServer.reply(exchange, 200, "{\"messages\":[{\"id\":\"wamid.TEMPLATE\"}]}");
        })) {
            SmartIntegrationClient client = new SmartIntegrationClient.Builder()
                    .withWhatsApp(WhatsAppProvider.META_CLOUD, mock.baseUrl(), "meta-token")
                    .build();

            var result = client.sendWhatsAppTemplate("+16505551234",
                    WhatsAppTemplate.of("order_confirmation", "en_US", "Jessica", "SKBUP2-4CPIG9"));

            assertTrue(result.success());
            assertEquals("wamid.TEMPLATE", result.messageId());
            assertEquals("Bearer meta-token", authorization.get());
            JsonNode expected = JSON.readTree("""
                    {
                      "messaging_product": "whatsapp",
                      "recipient_type": "individual",
                      "to": "+16505551234",
                      "type": "template",
                      "template": {
                        "name": "order_confirmation",
                        "language": {"code": "en_US"},
                        "components": [
                          {"type": "body", "parameters": [
                            {"type": "text", "text": "Jessica"},
                            {"type": "text", "text": "SKBUP2-4CPIG9"}
                          ]}
                        ]
                      }
                    }""");
            assertEquals(expected, JSON.readTree(body.get()));
        }
    }

    @Test
    void templateWithoutPlaceholdersOmitsComponents() {
        JsonNode payload = new MetaCloudSender().buildTemplatePayload("+201234567890", WhatsAppTemplate.of("hello_world", "ar"));

        assertEquals("hello_world", payload.path("template").path("name").asText());
        assertEquals("ar", payload.path("template").path("language").path("code").asText());
        assertFalse(payload.path("template").has("components"));
    }

    @Test
    void rejectedTemplateIsAFailedResult() throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange ->
                MockHttpServer.reply(exchange, 404, "{\"error\":{\"code\":132001}}"))) {
            var result = new MetaCloudSender().sendTemplate(mock.baseUrl(), "token", "+201234567890",
                    WhatsAppTemplate.of("missing_template", "ar"));

            assertFalse(result.success());
            assertEquals(404, result.statusCode());
        }
    }

    @ParameterizedTest
    @EnumSource(value = WhatsAppProvider.class, names = "META_CLOUD", mode = EnumSource.Mode.EXCLUDE)
    void providersWithoutTemplatesRefuseInsteadOfSendingSomethingElse(WhatsAppProvider provider) throws Exception {
        AtomicReference<String> request = new AtomicReference<>();
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            request.set(MockHttpServer.readBody(exchange));
            MockHttpServer.reply(exchange, 200, "{}");
        })) {
            SmartIntegrationClient client = new SmartIntegrationClient.Builder()
                    .withWhatsApp(provider, mock.baseUrl(), "token")
                    .build();

            var refusal = assertThrows(UnsupportedOperationException.class,
                    () -> client.sendWhatsAppTemplate("+201234567890", WhatsAppTemplate.of("order_ready", "ar", "A-17")));

            assertTrue(refusal.getMessage().contains("does not support template messages"));
            assertEquals(null, request.get(), "no request may reach the provider");
        }
    }

    @Test
    void clientWithoutWhatsAppRejectsTemplates() {
        SmartIntegrationClient client = new SmartIntegrationClient.Builder().build();

        assertThrows(IllegalStateException.class,
                () -> client.sendWhatsAppTemplate("+201234567890", WhatsAppTemplate.of("order_ready", "ar")));
    }

    @Test
    void templateRequiresNameAndLanguageAndCopiesItsParameters() {
        assertThrows(IllegalArgumentException.class, () -> WhatsAppTemplate.of(" ", "ar"));
        assertThrows(IllegalArgumentException.class, () -> WhatsAppTemplate.of("order_ready", null));
        assertThrows(NullPointerException.class, () -> WhatsAppTemplate.of("order_ready", "ar", "A-17", null));

        List<String> values = Arrays.asList("A-17", "Cairo");
        WhatsAppTemplate template = new WhatsAppTemplate("order_ready", "ar", values);
        values.set(0, "changed");

        assertEquals(List.of("A-17", "Cairo"), template.bodyParameters());
    }
}
