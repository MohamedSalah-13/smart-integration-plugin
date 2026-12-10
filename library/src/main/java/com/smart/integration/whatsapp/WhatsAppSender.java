package com.smart.integration.whatsapp;

import java.net.http.HttpResponse;

public interface WhatsAppSender extends AutoCloseable {

    /**
     * The outcome of one send request. {@code messageId} is the provider's ID for an accepted message,
     * for matching later delivery reports. It is null when the send failed or the provider returned no ID.
     */
    record SendResult(boolean success, int statusCode, String errorMessage, String messageId) {
        /** Creates a result without a message ID. */
        public SendResult(boolean success, int statusCode, String errorMessage) {
            this(success, statusCode, errorMessage, null);
        }

        public static SendResult ok(int code) { return new SendResult(true, code, null, null); }
        public static SendResult ok(int code, String messageId) { return new SendResult(true, code, null, messageId); }
        public static SendResult fail(int code, String msg) { return new SendResult(false, code, msg, null); }
        public static SendResult error(String msg) { return new SendResult(false, -1, msg, null); }
    }

    SendResult send(String apiUrl, String apiToken, String phone, String message);

    /**
     * Sends a message from a template the provider has already approved. Providers without templates
     * keep this default.
     *
     * @throws UnsupportedOperationException when the provider has no template messages
     */
    default SendResult sendTemplate(String apiUrl, String apiToken, String phone, WhatsAppTemplate template) {
        throw new UnsupportedOperationException(getClass().getSimpleName() + " does not support template messages");
    }

    /**
     * Releases the sender's resources. The built-in senders close their HTTP client, waiting for sends in
     * progress to finish. {@code SmartIntegrationClient.close()} closes the sender it created, including one
     * made by the factory given to {@code withWhatsAppSender}. This default does nothing.
     */
    @Override
    default void close() {
    }

    default SendResult mapResponse(HttpResponse<String> response) {
        int code = response.statusCode();
        if (code >= 200 && code < 300) return SendResult.ok(code);
        return SendResult.fail(code, "HTTP " + code + ": " + response.body());
    }
}
