package com.smart.integration.whatsapp;

import java.net.http.HttpResponse;

public interface WhatsAppSender extends AutoCloseable {

    /**
     * The outcome of one send request, which is one of three:
     * <ul>
     * <li><b>Accepted</b>: {@code success} is true. The provider took the message and delivers it later, so sending
     * it again duplicates it.</li>
     * <li><b>Not sent</b>: {@code success} and {@code outcomeUnknown} are both false. The provider rejected the
     * message, or the request never reached it. Sending it again cannot duplicate it, but fails again until the
     * cause is gone.</li>
     * <li><b>Unknown</b>: {@code outcomeUnknown} is true. The provider may have taken the message before the request
     * failed, for example when the timeout expired while it was answering. Sending it again can duplicate it, so
     * check the provider's message log or delivery reports first.</li>
     * </ul>
     *
     * @param success        whether the provider accepted the message
     * @param statusCode     the provider's HTTP status, or -1 when no complete response arrived
     * @param errorMessage   why the send failed, or null when it succeeded. It can hold text from the provider.
     * @param messageId      the provider's ID for an accepted message, for matching later delivery reports. It is
     *                       null when the send failed or the provider returned no ID.
     * @param outcomeUnknown whether a failed send may still have reached the customer
     */
    record SendResult(boolean success, int statusCode, String errorMessage, String messageId, boolean outcomeUnknown) {
        /** @throws IllegalArgumentException if the result is both a success and unknown */
        public SendResult {
            if (success && outcomeUnknown) throw new IllegalArgumentException("an accepted send has a known outcome");
        }

        /**
         * Creates a result whose {@code outcomeUnknown} follows from its status. A failure with a 2xx or 4xx status is
         * the provider's answer that it did not take the message. After any other failure, such as a 5xx status or
         * -1, the outcome is unknown. Use the five-argument constructor when you know better.
         */
        public SendResult(boolean success, int statusCode, String errorMessage, String messageId) {
            this(success, statusCode, errorMessage, messageId,
                    !success && statusCode / 100 != 2 && statusCode / 100 != 4);
        }

        /** Creates a result without a message ID. Its {@code outcomeUnknown} follows from its status. */
        public SendResult(boolean success, int statusCode, String errorMessage) {
            this(success, statusCode, errorMessage, null);
        }

        public static SendResult ok(int code) { return new SendResult(true, code, null, null); }
        public static SendResult ok(int code, String messageId) { return new SendResult(true, code, null, messageId); }

        /** A failure the provider answered with. After a 5xx status, {@code outcomeUnknown} is true. */
        public static SendResult fail(int code, String msg) { return new SendResult(false, code, msg, null); }

        /** A failure without a response. {@code outcomeUnknown} is true, because the request may have arrived. */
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
