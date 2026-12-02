package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Duration;

public class GenericSender extends AbstractJsonWhatsAppSender {

    public GenericSender() {}

    public GenericSender(Duration timeout) {
        super(timeout);
    }

    @Override
    protected ObjectNode buildPayload(String phone, String message) {
        ObjectNode payload = JSON.createObjectNode();
        payload.put("phone", phone);
        payload.put("message", message);
        return payload;
    }
}
