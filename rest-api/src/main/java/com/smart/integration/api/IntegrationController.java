package com.smart.integration.api;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIServiceException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class IntegrationController {
    /** International format: a plus sign, then 7 to 15 digits with no leading zero. */
    static final String E164_PHONE = "[+][1-9][0-9]{6,14}";
    static final int MAX_CHAT_MESSAGE_CHARS = 8000;
    /** WhatsApp rejects text bodies longer than this. */
    static final int MAX_WHATSAPP_MESSAGE_CHARS = 4096;

    /** Records which application used which operation. Lines never contain message text or full phone numbers. */
    static final Logger AUDIT = LoggerFactory.getLogger("smart.integration.audit");

    private final SmartIntegrationClient client;

    IntegrationController(SmartIntegrationClient client) {
        this.client = client;
    }

    record ChatRequest(@NotBlank @Size(max = 128) String sessionId,
                       @NotBlank @Size(max = MAX_CHAT_MESSAGE_CHARS) String message) {}
    record ChatReply(String reply) {}
    record WhatsAppRequest(@NotNull @Pattern(regexp = E164_PHONE) String phone,
                           @NotBlank @Size(max = MAX_WHATSAPP_MESSAGE_CHARS) String message) {}
    record SendReceipt(boolean accepted, int providerStatusCode) {}

    @PostMapping(path = "/ai/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    ChatReply chat(@Valid @RequestBody ChatRequest request,
                   @RequestAttribute(value = ApplicationAuthentication.APP_ID, required = false) String app)
            throws AIServiceException {
        // Application IDs cannot contain ':'. The demo uses its own in-memory client.
        String session = app == null ? request.sessionId() : app + ":" + request.sessionId();
        int chars = request.message().length();
        try {
            String reply = client.askAI(session, request.message());
            AUDIT.info("chat app={} chars={} outcome=ok", caller(app), chars);
            return new ChatReply(reply);
        } catch (AIServiceException e) {
            AUDIT.info("chat app={} chars={} outcome=failed", caller(app), chars);
            throw e;
        }
    }

    @PostMapping(path = "/whatsapp/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    SendReceipt send(@Valid @RequestBody WhatsAppRequest request,
                     @RequestAttribute(value = ApplicationAuthentication.APP_ID, required = false) String app) {
        var result = client.sendWhatsAppMessage(request.phone(), request.message());
        String phone = request.phone();
        AUDIT.info("whatsapp app={} to=***{} chars={} accepted={} providerStatus={}", caller(app),
                phone.substring(phone.length() - 4), request.message().length(), result.success(), result.statusCode());
        if (!result.success()) throw new WhatsAppSendException();
        return new SendReceipt(true, result.statusCode());
    }

    /** Application IDs contain only lowercase letters, digits, '_' and '-', so this label cannot collide. */
    private static String caller(String app) {
        return app == null ? "(demo)" : app;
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
