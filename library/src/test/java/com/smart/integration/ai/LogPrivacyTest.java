package com.smart.integration.ai;

import com.smart.integration.whatsapp.GenericSender;
import com.smart.integration.whatsapp.UltraMsgSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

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
}
