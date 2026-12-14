package com.smart.integration.ai;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;

/** Immutable snapshot including the current question. A custom provider may supply its own default model when model is null. */
public record ChatRequest(URI endpoint, Duration timeout, String model, List<ChatMessage> messages) {
    public ChatRequest {
        messages = List.copyOf(messages);
    }

    /**
     * Starts an HTTP request with the consumer's full service URI and timeout. Before Java 26, the JDK applies that
     * timeout only until the response headers arrive, so a custom provider has to limit how long it reads the body.
     */
    public HttpRequest.Builder newHttpRequest() {
        return HttpRequest.newBuilder(endpoint).timeout(timeout);
    }
}
