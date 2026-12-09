package com.smart.integration.whatsapp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MessageIdTest {

    /** Response bodies follow each provider's documented success response. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "META_CLOUD | {\"messaging_product\":\"whatsapp\",\"contacts\":[{\"input\":\"+201234567890\",\"wa_id\":\"201234567890\"}],\"messages\":[{\"id\":\"wamid.HBgLMTY0\"}]} | wamid.HBgLMTY0",
            "WASENDER   | {\"success\":true,\"data\":{\"msgId\":100000,\"jid\":\"+201234567890\",\"status\":\"in_progress\"}} | 100000",
            "ULTRAMSG   | {\"sent\":\"true\",\"message\":\"ok\",\"id\":4521} | 4521"})
    void acceptedSendReturnsTheProvidersMessageId(WhatsAppProvider provider, String responseBody, String expectedId)
            throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, 200, responseBody))) {
            var result = WhatsAppSenderFactory.create(provider).send(mock.baseUrl(), "token", "+201234567890", "hi");

            assertTrue(result.success());
            assertEquals(expectedId, result.messageId());
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "META_CLOUD | {\"messages\":[]}",
            "META_CLOUD | accepted",
            "META_CLOUD | ''",
            "WASENDER   | {\"success\":true,\"data\":{\"msgId\":null}}",
            "ULTRAMSG   | {\"sent\":\"true\"}",
            "GENERIC    | {\"id\":\"not-a-documented-field\"}"})
    void acceptedSendWithoutARecognizedIdStaysAccepted(WhatsAppProvider provider, String responseBody) throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, 200, responseBody))) {
            var result = WhatsAppSenderFactory.create(provider).send(mock.baseUrl(), "token", "+201234567890", "hi");

            // UltraMsg has always rejected a 2xx body that is not JSON. That case is covered in UltraMsgSenderTest.
            assertTrue(result.success());
            assertNull(result.messageId());
        }
    }

    @Test
    void failedSendHasNoMessageId() throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange ->
                MockHttpServer.reply(exchange, 400, "{\"messages\":[{\"id\":\"wamid.ignored\"}]}"))) {
            var result = new MetaCloudSender().send(mock.baseUrl(), "token", "+201234567890", "hi");

            assertFalse(result.success());
            assertNull(result.messageId());
        }
    }

    @Test
    void customSenderSuppliesItsOwnMessageId() throws Exception {
        var sender = new GenericSender() {
            @Override
            protected String extractMessageId(com.fasterxml.jackson.databind.JsonNode response) {
                return response.path("reference").asText(null);
            }
        };
        try (MockHttpServer mock = MockHttpServer.start(exchange ->
                MockHttpServer.reply(exchange, 202, "{\"reference\":\"gw-77\"}"))) {
            var result = sender.send(mock.baseUrl(), "token", "+201234567890", "hi");

            assertEquals(202, result.statusCode());
            assertEquals("gw-77", result.messageId());
        }
    }

    @Test
    void resultsBuiltTheOldWayHaveNoMessageId() {
        var result = new WhatsAppSender.SendResult(true, 200, null);

        assertNull(result.messageId());
        assertEquals(WhatsAppSender.SendResult.ok(200), result);
    }
}
