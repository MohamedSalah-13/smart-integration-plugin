package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;

public class MetaCloudSender extends AbstractJsonWhatsAppSender {

    public MetaCloudSender() {}

    public MetaCloudSender(Duration timeout) {
        super(timeout);
    }

    @Override
    protected ObjectNode buildPayload(String phone, String message) {
        ObjectNode payload = JSON.createObjectNode();
        payload.put("messaging_product", "whatsapp");
        payload.put("to", phone);
        payload.put("type", "text");
        ObjectNode text = payload.putObject("text");
        text.put("preview_url", false);
        text.put("body", message);
        return payload;
    }

    /**
     * Sends an approved template. Meta accepts free-form text only within 24 hours of the customer's
     * last message, so business-initiated notifications need a template.
     */
    @Override
    public SendResult sendTemplate(String apiUrl, String apiToken, String phone, WhatsAppTemplate template) {
        return post(apiUrl, apiToken, buildTemplatePayload(phone, template));
    }

    ObjectNode buildTemplatePayload(String phone, WhatsAppTemplate template) {
        ObjectNode payload = JSON.createObjectNode();
        payload.put("messaging_product", "whatsapp");
        payload.put("recipient_type", "individual");
        payload.put("to", phone);
        payload.put("type", "template");
        ObjectNode body = payload.putObject("template");
        body.put("name", template.name());
        body.putObject("language").put("code", template.languageCode());
        if (!template.bodyParameters().isEmpty()) {
            ArrayNode parameters = body.putArray("components").addObject().put("type", "body").putArray("parameters");
            for (String value : template.bodyParameters()) {
                parameters.addObject().put("type", "text").put("text", value);
            }
        }
        return payload;
    }

    @Override
    protected String extractMessageId(JsonNode response) {
        return response.path("messages").path(0).path("id").asText(null);
    }
}
