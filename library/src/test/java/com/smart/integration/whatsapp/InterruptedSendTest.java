package com.smart.integration.whatsapp;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InterruptedSendTest {

    /** An interrupted send fails like any other, and the caller's thread stays interrupted. */
    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void interruptedSendFailsAndKeepsTheInterrupt(WhatsAppProvider provider) throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, 200, "{}"))) {
            WhatsAppSender sender = WhatsAppSenderFactory.create(provider);
            boolean stillInterrupted;
            WhatsAppSender.SendResult result;
            Thread.currentThread().interrupt();
            try {
                result = sender.send(mock.baseUrl(), "token", "+201234567890", "hi");
            } finally {
                stillInterrupted = Thread.interrupted(); // Also clears the flag for the next test.
            }

            assertTrue(stillInterrupted, "the sender must restore the interrupt it caught");
            assertFalse(result.success());
            assertEquals(-1, result.statusCode());
            assertTrue(result.errorMessage().startsWith("InterruptedException"), result.errorMessage());
        }
    }
}
