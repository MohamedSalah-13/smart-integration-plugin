package com.smart.integration.api;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIServiceException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class IntegrationController {
    private final SmartIntegrationClient client;

    IntegrationController(SmartIntegrationClient client) {
        this.client = client;
    }

    record ChatRequest(@NotBlank @Size(max = 128) String sessionId, @NotBlank String message) {}
    record ChatReply(String reply) {}
    record WhatsAppRequest(@NotBlank String phone, @NotBlank String message) {}
    record SendReceipt(boolean accepted, int providerStatusCode) {}

    @PostMapping(path = "/ai/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    ChatReply chat(@Valid @RequestBody ChatRequest request,
                   @RequestAttribute(value = ApplicationAuthentication.APP_ID, required = false) String app)
            throws AIServiceException {
        // Application IDs cannot contain ':'. The demo uses its own in-memory client.
        String session = app == null ? request.sessionId() : app + ":" + request.sessionId();
        return new ChatReply(client.askAI(session, request.message()));
    }

    @PostMapping(path = "/whatsapp/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    SendReceipt send(@Valid @RequestBody WhatsAppRequest request) {
        var result = client.sendWhatsAppMessage(request.phone(), request.message());
        if (!result.success()) throw new WhatsAppSendException();
        return new SendReceipt(true, result.statusCode());
    }

    @ExceptionHandler({AIServiceException.class, WhatsAppSendException.class})
    ProblemDetail providerFailure() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Provider request failed.");
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail serviceUnavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Service is not configured.");
    }

    private static class WhatsAppSendException extends RuntimeException {}
}
