package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smart.integration.internal.TimedHttp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Sends through UltraMsg, which takes a form-encoded body with the token as a form field and no Authorization
 * header. That is why it does not extend {@link AbstractJsonWhatsAppSender}.
 */
public class UltraMsgSender implements WhatsAppSender {

    private static final Logger log = LoggerFactory.getLogger(UltraMsgSender.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private final Duration timeout;

    public UltraMsgSender() {
        this(Duration.ofSeconds(20));
    }

    public UltraMsgSender(Duration timeout) {
        if (!timeout.isPositive()) throw new IllegalArgumentException("timeout must be positive");
        this.timeout = timeout;
    }

    /** Closes the HTTP client, waiting for sends in progress. */
    @Override
    public void close() {
        client.close();
    }

    @Override
    public SendResult send(String apiUrl, String apiToken, String phone, String message) {
        String form = "token=" + URLEncoder.encode(apiToken, StandardCharsets.UTF_8)
                + "&to=" + URLEncoder.encode(phone, StandardCharsets.UTF_8)
                + "&body=" + URLEncoder.encode(message, StandardCharsets.UTF_8);

        log.debug("Sending WhatsApp message via UltraMsg");
        TrackedBody requestBody = new TrackedBody(form);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(apiUrl))
                    .timeout(timeout)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(requestBody)
                    .build();
            HttpResponse<String> response = TimedHttp.send(client, request);
            int code = response.statusCode();
            String body = response.body() == null ? "" : response.body();

            if (code >= 200 && code < 300) {
                try {
                    JsonNode root = JSON.readTree(body);
                    // UltraMsg's API reference shows no responses. Its blog shows {"sent":"true","message":"ok","id":1}
                    // for an accepted message, where "sent" is text.
                    if (root.has("error") || !root.path("sent").asBoolean(true)) {
                        log.warn("UltraMsg reported a send failure (HTTP {})", code);
                        // An error next to "sent":"true" does not say which of the two is right.
                        return new SendResult(false, code,
                                "UltraMsg error: " + AbstractJsonWhatsAppSender.failureReason(root), null,
                                root.path("sent").asBoolean(false));
                    }
                    String id = root.path("id").asText(null);
                    return SendResult.ok(code, id == null || id.isBlank() ? null : id);
                } catch (Exception parseEx) {
                    log.warn("UltraMsg returned an unexpected response body");
                    return new SendResult(false, code, "Unexpected response: " + body, null, true);
                }
            }
            log.warn("UltraMsg send failed with HTTP {}", code);
            return SendResult.fail(code, "HTTP " + code + " → " + body);
        } catch (Exception e) {
            // Keep the caller's interrupt, so a shutting-down executor still sees it.
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("UltraMsg send failed: {}", e.getClass().getSimpleName());
            // The JDK's message for a bad URL repeats it, and UltraMsg URLs carry the instance ID.
            String detail = e instanceof IllegalArgumentException ? "invalid API URL" : e.getMessage();
            return new SendResult(false, -1, e.getClass().getSimpleName() + ": " + detail, null,
                    !requestBody.withdraw());
        }
    }
}
