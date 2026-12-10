package com.smart.integration.ai;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AIServiceCloseTest {

    @Test
    void closeWaitsForTheReplyInProgress_thenRejectsMessages() throws Exception {
        var arrived = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
                MockHttpServer.readBody(exchange);
                arrived.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                MockHttpServer.reply(exchange, 200, "{\"message\":{\"content\":\"ok\"}}");
            });
             ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            var service = new AIService(AIProvider.LOCAL, null, null, "m", mock.endpoint(), null);

            Future<String> reply = threads.submit(() -> service.sendMessage("customer", "hi"));
            assertTrue(arrived.await(5, TimeUnit.SECONDS));
            Future<?> closing = threads.submit(service::close);
            assertThrows(TimeoutException.class, () -> closing.get(300, TimeUnit.MILLISECONDS),
                    "close must wait for the reply in progress");

            release.countDown();
            closing.get(5, TimeUnit.SECONDS);
            assertEquals("ok", reply.get(5, TimeUnit.SECONDS));

            var failure = assertThrows(IllegalStateException.class, () -> service.sendMessage("customer", "again"));
            assertEquals("AIService is closed", failure.getMessage());
            service.close(); // Closing again does nothing.
        }
    }

    @Test
    void aCustomProviderBelongsToTheApplicationAndStaysOpen() throws Exception {
        var closed = new AtomicBoolean();
        class ClosableProvider implements ChatProvider, AutoCloseable {
            @Override
            public String reply(ChatRequest request) {
                return "ok";
            }

            @Override
            public void close() {
                closed.set(true);
            }
        }
        var service = new AIService(new ClosableProvider(), null, "m", URI.create("http://127.0.0.1:9/"), null);
        assertEquals("ok", service.sendMessage("hi"));

        service.close();

        assertFalse(closed.get());
        assertThrows(IllegalStateException.class, () -> service.sendMessage("hi"));
    }
}
