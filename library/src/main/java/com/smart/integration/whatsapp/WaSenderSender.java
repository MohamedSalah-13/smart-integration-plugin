package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;

public class WaSenderSender extends AbstractJsonWhatsAppSender {

    public WaSenderSender() {}

    public WaSenderSender(Duration timeout) {
        super(timeout);
    }

    @Override
    protected ObjectNode buildPayload(String phone, String message) {
        ObjectNode payload = JSON.createObjectNode();
        payload.put("to", phone);
        payload.put("text", message);
        return payload;
    }

    @Override
    protected String extractMessageId(JsonNode response) {
        return response.path("data").path("msgId").asText(null);
    }
}
