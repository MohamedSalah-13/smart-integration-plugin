package com.smart.integration.whatsapp;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SenderCloseTest {

    /** close() waits for the send in progress, and a send after close fails instead of reaching the provider. */
    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void closeWaitsForTheSendInProgress_thenLaterSendsFail(WhatsAppProvider provider) throws Exception {
        var arrived = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var requests = new CountDownLatch(2);
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
                MockHttpServer.readBody(exchange);
                requests.countDown();
                arrived.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                MockHttpServer.reply(exchange, 200, "{}");
            });
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            WhatsAppSender sender = WhatsAppSenderFactory.create(provider);

            Future<WhatsAppSender.SendResult> first = threads.submit(
                    () -> sender.send(mock.baseUrl(), "token", "+201234567890", "hi"));
            assertTrue(arrived.await(5, TimeUnit.SECONDS));
            Future<?> closing = threads.submit(sender::close);
            assertThrows(TimeoutException.class, () -> closing.get(300, TimeUnit.MILLISECONDS),
                    "close must wait for the send in progress");

            release.countDown();
            closing.get(5, TimeUnit.SECONDS);
            assertTrue(first.get(5, TimeUnit.SECONDS).success());

            var later = sender.send(mock.baseUrl(), "token", "+201234567890", "again");
            assertFalse(later.success(), later.toString());
            assertFalse(requests.await(300, TimeUnit.MILLISECONDS), "a closed sender must not reach the provider");
            sender.close(); // Closing again does nothing.
        }
    }
}
