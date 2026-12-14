package com.smart.integration.ai;

import com.smart.integration.whatsapp.GenericSender;
import com.smart.integration.whatsapp.UltraMsgSender;
import com.smart.integration.whatsapp.WhatsAppProvider;
import com.smart.integration.whatsapp.WhatsAppSender.SendResult;
import com.smart.integration.whatsapp.WhatsAppSenderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LogPrivacyTest {
    @Test
    @ResourceLock(Resources.SYSTEM_ERR)
    void debugAndWarningLogsExcludeUserAndProviderData() throws Exception {
        String session = "+201234567890";
        String token = "private-test-token";
        String message = "private-test-question";
        String model = "private-test-model";
        String providerDetail = "private-provider-detail";
        var bytes = new ByteArrayOutputStream();
        var original = System.err;
        try (var capture = new PrintStream(bytes, true, StandardCharsets.UTF_8);
             var mock = MockHttpServer.start(exchange -> {
                 int status = exchange.getRequestURI().getPath().equals("/ultra") ? 200 : 429;
                 MockHttpServer.reply(exchange, status, "{\"error\":\"" + providerDetail + "\"}");
             })) {
            System.setErr(capture);
            var ai = new AIService(AIProvider.GOOGLE_GEMINI, token, "system", model, mock.endpoint(), null);
            var failure = assertThrows(AIServiceException.class, () -> ai.sendMessage(session, message));
            assertTrue(failure.getMessage().contains("429"));
            assertFalse(failure.getMessage().contains(providerDetail));
            ai.clearHistory(session);
            assertFalse(new GenericSender().send(mock.endpoint().toString(), token, session, message).success());
            assertFalse(new UltraMsgSender().send(mock.endpoint().resolve("ultra").toString(), token, session, message).success());
        } finally {
            System.setErr(original);
        }
        String logs = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(logs.contains("DEBUG"));
        assertTrue(logs.contains("GOOGLE_GEMINI"));
        assertTrue(logs.contains("429"));
        assertTrue(logs.contains("GenericSender"));
        assertTrue(logs.contains("UltraMsg"));
        for (String privateValue : new String[]{session, token, message, model, providerDetail}) {
            assertFalse(logs.contains(privateValue), "Private data appeared in library logs");
        }
    }

    /** A provider that reports a failure in a 200 answer, or never answers, after it read the whole request. */
    @Test
    @ResourceLock(Resources.SYSTEM_ERR)
    void failedWhatsAppSendsKeepTheRequestOutOfLogsAndErrorText() throws Exception {
        String phone = "+201234567890";
        String token = "private-test-token";
        String message = "private-test-message";
        String reason = "private-provider-detail";
        String echo = "\"data\":{\"jid\":\"" + phone + "\",\"token\":\"" + token + "\"},\"message\":{\"text\":\"" + message + "\"}";
        List<SendResult> results = new ArrayList<>();
        var bytes = new ByteArrayOutputStream();
        var original = System.err;
        try (var capture = new PrintStream(bytes, true, StandardCharsets.UTF_8);
             var mock = MockHttpServer.start(exchange -> {
                 switch (exchange.getRequestURI().getPath()) {
                     case "/flag" -> MockHttpServer.reply(exchange, 200,
                             "{\"success\":false,\"sent\":\"false\",\"error\":[\"" + reason + "\"]," + echo + "}");
                     case "/flag-only" -> MockHttpServer.reply(exchange, 200, "{\"success\":false,\"sent\":false," + echo + "}");
                     default -> exchange.getRequestBody().readAllBytes(); // No answer, so the send times out.
                 }
             })) {
            System.setErr(capture);
            for (WhatsAppProvider provider : WhatsAppProvider.values()) {
                try (var sender = WhatsAppSenderFactory.create(provider, Duration.ofSeconds(1))) {
                    for (String path : new String[] {"flag", "flag-only", "silent"}) {
                        results.add(sender.send(mock.endpoint().resolve(path).toString(), token, phone, message));
                    }
                }
            }
        } finally {
            System.setErr(original);
        }
        String logs = bytes.toString(StandardCharsets.UTF_8);
        assertFalse(logs.contains(reason), "The provider's text appeared in library logs");
        assertTrue(results.getFirst().errorMessage().contains(reason));
        for (String privateValue : new String[] {phone, token, message}) {
            assertFalse(logs.contains(privateValue), "Private data appeared in library logs");
            for (SendResult result : results) {
                assertFalse(result.success());
                assertFalse(result.errorMessage().contains(privateValue), result.errorMessage());
            }
        }
    }
}
