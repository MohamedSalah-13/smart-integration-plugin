package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smart.integration.internal.TimedHttp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * The base for senders that POST a JSON payload with a Bearer token: Meta Cloud, WaSenderAPI, the generic gateway,
 * and your own. A subclass builds the payload and may read the provider's message ID. UltraMsg sends a form with
 * the token in it instead, so it does not extend this class.
 */
public abstract class AbstractJsonWhatsAppSender implements WhatsAppSender {

    private static final Logger log = LoggerFactory.getLogger(AbstractJsonWhatsAppSender.class);

    protected static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final Duration timeout;

    protected AbstractJsonWhatsAppSender() {
        this(Duration.ofSeconds(15));
    }

    protected AbstractJsonWhatsAppSender(Duration timeout) {
        if (!timeout.isPositive()) throw new IllegalArgumentException("timeout must be positive");
        this.timeout = timeout;
    }

    protected abstract ObjectNode buildPayload(String phone, String message);

    /**
     * Returns the provider's ID for an accepted message from its JSON response, or null when there is none.
     * Called only for accepted sends whose response body is JSON.
     */
    protected String extractMessageId(JsonNode response) {
        return null;
    }

    @Override
    public SendResult send(String apiUrl, String apiToken, String phone, String message) {
        return post(apiUrl, apiToken, buildPayload(phone, message));
    }

    /** Posts a JSON payload with Bearer authentication and the configured request timeout. */
    protected final SendResult post(String apiUrl, String apiToken, ObjectNode payload) {
        log.debug("Sending WhatsApp message via {}", getClass().getSimpleName());
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(apiUrl))
                    .timeout(timeout)
                    .header("Authorization", "Bearer " + apiToken)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                    .build();
            HttpResponse<String> response = TimedHttp.send(client, request);
            SendResult result = mapResponse(response);
            if (!result.success()) {
                log.warn("WhatsApp send via {} failed with HTTP {}", getClass().getSimpleName(), response.statusCode());
            } else if (result.messageId() == null) {
                result = SendResult.ok(result.statusCode(), messageIdFrom(response.body()));
            }
            return result;
        } catch (Exception e) {
            // Keep the caller's interrupt, so a shutting-down executor still sees it.
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("WhatsApp send via {} failed: {}", getClass().getSimpleName(), e.getClass().getSimpleName());
            // The JDK's message for a bad URL or header repeats the URL or the token, so it is not passed on.
            String detail = e instanceof IllegalArgumentException ? "invalid API URL or token" : e.getMessage();
            return SendResult.error(e.getClass().getSimpleName() + ": " + detail);
        }
    }

    /** Closes the HTTP client, waiting for sends in progress. A subclass that holds more resources calls this too. */
    @Override
    public void close() {
        client.close();
    }

    /** An accepted send stays accepted when the response body is not JSON or carries no ID. */
    private String messageIdFrom(String responseBody) {
        try {
            String id = extractMessageId(JSON.readTree(responseBody));
            return id == null || id.isBlank() ? null : id;
        } catch (Exception unreadable) {
            return null;
        }
    }
}
