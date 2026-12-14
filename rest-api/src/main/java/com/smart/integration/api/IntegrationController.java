package com.smart.integration.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.whatsapp.WhatsAppSender.SendResult;
import com.smart.integration.whatsapp.WhatsAppTemplate;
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

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1")
class IntegrationController {
    /** International format: a plus sign, then 7 to 15 digits with no leading zero. */
    static final String E164_PHONE = "[+][1-9][0-9]{6,14}";
    static final int MAX_CHAT_MESSAGE_CHARS = 8000;
    /** WhatsApp rejects text bodies longer than this. */
    static final int MAX_WHATSAPP_MESSAGE_CHARS = 4096;
    static final int MAX_TEMPLATE_VALUES = 20;
    static final int MAX_TEMPLATE_VALUE_CHARS = 1024;

    /** Records which application used which operation. Lines never contain message text or full phone numbers. */
    static final Logger AUDIT = LoggerFactory.getLogger("smart.integration.audit");

    /** Sends WhatsApp messages. It also answers chat in the demo profile, which has no applications. */
    private final SmartIntegrationClient client;
    /** Absent in the demo profile. */
    private final Optional<ApplicationChatClients> applicationClients;

    IntegrationController(SmartIntegrationClient client, Optional<ApplicationChatClients> applicationClients) {
        this.client = client;
        this.applicationClients = applicationClients;
    }

    record ChatRequest(@NotBlank @Size(max = 128) String sessionId,
                       @NotBlank @Size(max = MAX_CHAT_MESSAGE_CHARS) String message) {}
    record ChatReply(String reply) {}
    record WhatsAppRequest(@NotNull @Pattern(regexp = E164_PHONE) String phone,
                           @NotBlank @Size(max = MAX_WHATSAPP_MESSAGE_CHARS) String message) {}
    /**
     * Template names and language codes as WhatsApp registers them, such as order_ready and en_US.
     * Values fill the body placeholders in order and are never logged.
     */
    record TemplateRequest(@NotNull @Pattern(regexp = E164_PHONE) String phone,
                           @NotNull @Pattern(regexp = "[a-z0-9_]{1,512}") String template,
                           @NotNull @Pattern(regexp = "[A-Za-z]{2,3}(_[A-Za-z0-9]{2,4})?") String language,
                           @Size(max = MAX_TEMPLATE_VALUES)
                           List<@NotBlank @Size(max = MAX_TEMPLATE_VALUE_CHARS) String> values) {}
    /** messageId is present only when the provider returned an ID for the accepted message. */
    record SendReceipt(boolean accepted, int providerStatusCode,
                       @JsonInclude(JsonInclude.Include.NON_NULL) String messageId) {}

    @RequiresOperation(Operation.CHAT)
    @PostMapping(path = "/ai/chat", consumes = MediaType.APPLICATION_JSON_VALUE)
    ChatReply chat(@Valid @RequestBody ChatRequest request,
                   @RequestAttribute(value = ApplicationAuthentication.APP_ID, required = false) String app)
            throws AIServiceException {
        int chars = request.message().length();
        try {
            String reply = chatClient(app).askAI(request.sessionId(), request.message());
            AUDIT.info("chat app={} chars={} outcome=ok", caller(app), chars);
            return new ChatReply(reply);
        } catch (AIServiceException e) {
            AUDIT.info("chat app={} chars={} outcome=failed", caller(app), chars);
            throw e;
        }
    }

    /**
     * Each application's session IDs live in its own client, so they need no application prefix. Outside the demo
     * profile every request reaching here is authenticated; a missing application ID fails rather than falling
     * back to the shared client.
     */
    private SmartIntegrationClient chatClient(String app) {
        return applicationClients.map(clients -> clients.forApplication(app)).orElse(client);
    }

    @RequiresOperation(Operation.WHATSAPP)
    @PostMapping(path = "/whatsapp/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    SendReceipt send(@Valid @RequestBody WhatsAppRequest request,
                     @RequestAttribute(value = ApplicationAuthentication.APP_ID, required = false) String app) {
        var result = client.sendWhatsAppMessage(request.phone(), request.message());
        AUDIT.info("whatsapp app={} to=***{} chars={} accepted={} providerStatus={}", caller(app),
                lastFourDigits(request.phone()), request.message().length(), result.success(), result.statusCode());
        return receipt(result);
    }

    @RequiresOperation(Operation.WHATSAPP)
    @PostMapping(path = "/whatsapp/templates", consumes = MediaType.APPLICATION_JSON_VALUE)
    SendReceipt sendTemplate(@Valid @RequestBody TemplateRequest request,
                             @RequestAttribute(value = ApplicationAuthentication.APP_ID, required = false) String app) {
        List<String> values = request.values() == null ? List.of() : request.values();
        var result = client.sendWhatsAppTemplate(request.phone(),
                new WhatsAppTemplate(request.template(), request.language(), values));
        AUDIT.info("whatsapp-template app={} to=***{} template={} values={} accepted={} providerStatus={}", caller(app),
                lastFourDigits(request.phone()), request.template(), values.size(), result.success(), result.statusCode());
        return receipt(result);
    }

    private static SendReceipt receipt(SendResult result) {
        if (!result.success()) throw new WhatsAppSendException(result.outcomeUnknown());
        return new SendReceipt(true, result.statusCode(), result.messageId());
    }

    private static String lastFourDigits(String phone) {
        return phone.substring(phone.length() - 4);
    }

    /** Application IDs contain only lowercase letters, digits, '_' and '-', so this label cannot collide. */
    private static String caller(String app) {
        return app == null ? "(demo)" : app;
    }

    @ExceptionHandler(AIServiceException.class)
    ProblemDetail providerFailure() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "Provider request failed.");
    }

    /**
     * Tells the client whether sending the message again is safe. False: it was certainly not sent. True: it may
     * have reached the recipient, so sending it again could deliver it twice.
     */
    @ExceptionHandler(WhatsAppSendException.class)
    ProblemDetail sendFailure(WhatsAppSendException e) {
        ProblemDetail problem = providerFailure();
        problem.setProperty("outcomeUnknown", e.outcomeUnknown);
        return problem;
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail serviceUnavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Service is not configured.");
    }

    /** The configured WhatsApp provider has no template messages. Nothing was sent. */
    @ExceptionHandler(UnsupportedOperationException.class)
    ProblemDetail templatesUnsupported() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_IMPLEMENTED,
                "The configured WhatsApp provider does not support template messages.");
    }

    private static class WhatsAppSendException extends RuntimeException {
        private final boolean outcomeUnknown;

        WhatsAppSendException(boolean outcomeUnknown) {
            this.outcomeUnknown = outcomeUnknown;
        }
    }
}
