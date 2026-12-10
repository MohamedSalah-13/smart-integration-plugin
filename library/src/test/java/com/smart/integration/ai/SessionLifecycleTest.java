package com.smart.integration.ai;

import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SessionLifecycleTest {
    private final AtomicLong now = new AtomicLong();
    private final Duration idleTimeout = Duration.ofMinutes(30);

    private AIService service(MockHttpServer mock, int capacity) {
        var sessions = new ConversationSessions(capacity, idleTimeout, now::get);
        return new AIService(AIProvider.OPENAI, "key", null, null, mock.endpoint(), null, null, sessions);
    }

    // The mock replies with the number of messages it saw, including the current question.
    private static void replyWithCount(HttpExchange exchange) throws IOException {
        int count = JsonParser.parseString(MockHttpServer.readBody(exchange)).getAsJsonObject()
                .getAsJsonArray("messages").size();
        MockHttpServer.reply(exchange, 200, "{\"choices\":[{\"message\":{\"content\":\"" + count + "\"}}]}");
    }

    private static void waitForRelease(CountDownLatch resume) throws IOException {
        try {
            if (!resume.await(5, TimeUnit.SECONDS)) throw new IOException("test request timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    @Test
    void expiresInactiveSessionsAndRefreshesTimeoutAfterUse() throws Exception {
        try (var mock = MockHttpServer.start(SessionLifecycleTest::replyWithCount)) {
            var service = service(mock, 2);
            assertEquals("1", service.sendMessage("A", "hello"));
            assertEquals("1", service.sendMessage("B", "hello"));
            now.set(idleTimeout.toNanos() - 1);
            assertEquals("3", service.sendMessage("B", "refresh"));
            now.incrementAndGet();
            assertEquals("1", service.sendMessage("A", "expired"));
            assertEquals("5", service.sendMessage("B", "still here"));
        }
    }

    @Test
    void evictsLeastRecentlyUsedIdleSessionAndClearsOnlySelectedHistory() throws Exception {
        try (var mock = MockHttpServer.start(SessionLifecycleTest::replyWithCount)) {
            var service = service(mock, 2);
            assertEquals("1", service.sendMessage("A", "first"));
            assertEquals("1", service.sendMessage("B", "first"));
            assertEquals("3", service.sendMessage("A", "refresh"));
            assertEquals("1", service.sendMessage("C", "evict B"));
            service.clearHistory("C");
            assertEquals("5", service.sendMessage("A", "still here"));
            assertEquals("1", service.sendMessage("B", "fresh"));
        }
    }

    @Test
    void slowSessionDoesNotBlockOtherSessions() throws Exception {
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        try (var mock = MockHttpServer.start(exchange -> {
            String body = MockHttpServer.readBody(exchange);
            if (body.contains("slow-question")) {
                entered.countDown();
                waitForRelease(resume);
            }
            MockHttpServer.reply(exchange, 200, "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
        }); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var service = service(mock, 2);
            var slow = pool.submit(() -> service.sendMessage("A", "slow-question"));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var fast = pool.submit(() -> service.sendMessage("B", "fast-question"));
                assertEquals("ok", fast.get(3, TimeUnit.SECONDS));
                assertFalse(slow.isDone());
            } finally {
                resume.countDown();
            }
            assertEquals("ok", slow.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void activeSessionsSurviveExpiryAndClearWaitsForInFlightSend() throws Exception {
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        try (var mock = MockHttpServer.start(exchange -> {
            if (entered.getCount() > 0) {
                entered.countDown();
                waitForRelease(resume);
            }
            replyWithCount(exchange);
        }); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var service = service(mock, 1);
            var sending = pool.submit(() -> service.sendMessage("A", "hold"));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                now.set(idleTimeout.toNanos());
                assertThrows(AIServiceException.class, () -> service.sendMessage("B", "full"));
                var startedClear = new CountDownLatch(1);
                var clearing = pool.submit(() -> {
                    startedClear.countDown();
                    service.clearHistory("A");
                });
                assertTrue(startedClear.await(5, TimeUnit.SECONDS));
                assertThrows(TimeoutException.class, () -> clearing.get(100, TimeUnit.MILLISECONDS));
                resume.countDown();
                assertEquals("1", sending.get(5, TimeUnit.SECONDS));
                clearing.get(5, TimeUnit.SECONDS);
                assertEquals("1", service.sendMessage("A", "after clear"));
            } finally {
                resume.countDown();
            }
        }
    }
}
