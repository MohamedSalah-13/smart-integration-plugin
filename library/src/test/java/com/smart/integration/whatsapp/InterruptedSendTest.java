package com.smart.integration.whatsapp;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void sendInterruptedAfterTheMessageArrivedIsUnknown(WhatsAppProvider provider) throws Exception {
        var arrived = new CountDownLatch(1);
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            MockHttpServer.readBody(exchange); // No answer, so the sender keeps waiting.
            arrived.countDown();
        })) {
            var result = new CompletableFuture<WhatsAppSender.SendResult>();
            Thread caller = Thread.ofVirtual().start(() -> result.complete(
                    WhatsAppSenderFactory.create(provider).send(mock.baseUrl(), "token", "+201234567890", "hi")));
            assertTrue(arrived.await(10, TimeUnit.SECONDS));

            caller.interrupt();

            assertFalse(result.get(10, TimeUnit.SECONDS).success());
            assertTrue(result.get().outcomeUnknown(), "the provider had the message");
        }
    }
}
