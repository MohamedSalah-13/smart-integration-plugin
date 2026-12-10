package com.smart.integration.ai;

import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AIRetryTest {
    private static final String OK = "{\"message\":{\"content\":\"ok\"}}";

    private final List<Duration> waits = new CopyOnWriteArrayList<>();
    private final List<String> bodies = new CopyOnWriteArrayList<>();

    /** Fails the first {@code failures} requests with {@code status}, then answers. */
    private MockHttpServer provider(int failures, int status, Map<String, String> headers) throws IOException {
        var count = new AtomicInteger();
        return MockHttpServer.start(exchange -> {
            bodies.add(MockHttpServer.readBody(exchange));
            if (count.incrementAndGet() <= failures) {
                headers.forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
                MockHttpServer.reply(exchange, status, "{\"error\":\"busy\"}");
            } else {
                MockHttpServer.reply(exchange, 200, OK);
            }
        });
    }

    private AIService service(URI endpoint, int retries) {
        var service = new AIService(AIProvider.LOCAL, null, null, "m", endpoint, null, null, retries);
        service.pause = waits::add;
        return service;
    }

    @ParameterizedTest
    @ValueSource(ints = {408, 429, 500, 503})
    void aRetryableStatusIsSentAgainWithTheSameMessages(int status) throws Exception {
        try (MockHttpServer mock = provider(2, status, Map.of())) {
            var service = service(mock.endpoint(), 2);

            assertEquals("ok", service.sendMessage("customer", "hi"));

            assertEquals(3, bodies.size());
            assertEquals(bodies.get(0), bodies.get(2), "a retry sends the same messages");
            assertEquals(2, waits.size());
            assertEquals("ok", service.sendMessage("customer", "again"));
            assertEquals(1, bodies.get(3).split("\"content\":\"hi\"", -1).length - 1, "the question is in history once");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404})
    void aFailureRetryingCannotFixIsNotRetried(int status) throws Exception {
        try (MockHttpServer mock = provider(1, status, Map.of())) {
            var failure = assertThrows(AIServiceException.class, () -> service(mock.endpoint(), 3).sendMessage("hi"));

            assertEquals(status, failure.statusCode());
            assertEquals(1, bodies.size());
            assertTrue(waits.isEmpty());
        }
    }

    @Test
    void aReplyWithoutTextIsNotRetried() throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            bodies.add(MockHttpServer.readBody(exchange));
            MockHttpServer.reply(exchange, 200, "{\"message\":{\"content\":\"\"}}");
        })) {
            assertThrows(AIServiceException.class, () -> service(mock.endpoint(), 3).sendMessage("hi"));
            assertEquals(1, bodies.size());
        }
    }

    @Test
    void afterTheLastRetryTheLastFailureIsThrownAndHistoryIsUnchanged() throws Exception {
        try (MockHttpServer mock = provider(Integer.MAX_VALUE, 503, Map.of())) {
            var service = service(mock.endpoint(), 2);

            var failure = assertThrows(AIServiceException.class, () -> service.sendMessage("customer", "hi"));

            assertEquals(503, failure.statusCode());
            assertEquals(3, bodies.size());
            assertThrows(AIServiceException.class, () -> service.sendMessage("customer", "next"));
            assertFalse(bodies.get(3).contains("\"hi\""), "a failed message is not kept in history");
        }
    }

    @Test
    void withoutRetriesEachMessageIsSentOnce() throws Exception {
        try (MockHttpServer mock = provider(1, 503, Map.of())) {
            var service = new AIService(AIProvider.LOCAL, null, null, "m", mock.endpoint(), null);
            service.pause = waits::add;

            assertThrows(AIServiceException.class, () -> service.sendMessage("hi"));
            assertEquals(1, bodies.size());
        }
    }

    @Test
    void waitsGrowWithJitterWhenTheProviderGivesNoRetryAfter() throws Exception {
        try (MockHttpServer mock = provider(5, 500, Map.of())) {
            assertEquals("ok", service(mock.endpoint(), 5).sendMessage("hi"));

            long[][] ranges = {{500, 1000}, {1000, 2000}, {2000, 4000}, {4000, 8000}, {4000, 8000}};
            assertEquals(ranges.length, waits.size());
            for (int i = 0; i < ranges.length; i++) {
                long millis = waits.get(i).toMillis();
                assertTrue(millis >= ranges[i][0] && millis <= ranges[i][1], "retry " + (i + 1) + " waited " + millis);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"retry-after, 2, 2000", "Retry-After, 30, 30000", "retry-after-ms, 1500, 1500", "retry-after, 0, 0"})
    void theProvidersRetryAfterIsHonored(String header, String value, long expectedMillis) throws Exception {
        try (MockHttpServer mock = provider(1, 429, Map.of(header, value))) {
            assertEquals("ok", service(mock.endpoint(), 1).sendMessage("hi"));
            assertEquals(List.of(Duration.ofMillis(expectedMillis)), waits);
        }
    }

    @Test
    void aProviderThatAsksForMoreThan30SecondsIsNotRetried() throws Exception {
        try (MockHttpServer mock = provider(1, 429, Map.of("Retry-After", "31"))) {
            var failure = assertThrows(AIServiceException.class, () -> service(mock.endpoint(), 3).sendMessage("hi"));

            assertEquals(Duration.ofSeconds(31), failure.retryAfter().orElseThrow());
            assertEquals(1, bodies.size());
            assertTrue(waits.isEmpty());
        }
    }

    @Test
    void aTimeoutIsRetried() throws Exception {
        var count = new AtomicInteger();
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            MockHttpServer.readBody(exchange);
            if (count.incrementAndGet() == 1) pause(exchange, Duration.ofSeconds(2));
            MockHttpServer.reply(exchange, 200, OK);
        })) {
            var service = new AIService(AIProvider.LOCAL, null, null, "m", mock.endpoint(), Duration.ofMillis(300), null, 1);
            service.pause = waits::add;

            assertEquals("ok", service.sendMessage("hi"));
            assertEquals(2, count.get());
        }
    }

    @Test
    void anInterruptDuringTheWaitStopsRetryingAndKeepsTheInterrupt() throws Exception {
        try (MockHttpServer mock = provider(Integer.MAX_VALUE, 503, Map.of())) {
            var service = service(mock.endpoint(), 3);
            service.pause = wait -> {
                throw new InterruptedException();
            };
            boolean interrupted;
            AIServiceException failure;
            try {
                failure = assertThrows(AIServiceException.class, () -> service.sendMessage("hi"));
            } finally {
                interrupted = Thread.interrupted();
            }

            assertTrue(interrupted);
            assertEquals(503, failure.statusCode());
            assertEquals(1, bodies.size());
        }
    }

    @Test
    void closingTheServiceDuringTheWaitStopsRetrying() throws Exception {
        try (MockHttpServer mock = provider(Integer.MAX_VALUE, 503, Map.of())) {
            var service = service(mock.endpoint(), 3);
            service.pause = wait -> service.close();

            var failure = assertThrows(AIServiceException.class, () -> service.sendMessage("hi"));

            assertEquals(503, failure.statusCode());
            assertEquals(1, bodies.size());
        }
    }

    @Test
    void anApplicationsProviderIsRetriedOnAnIOException() throws Exception {
        var calls = new AtomicInteger();
        ChatProvider flaky = request -> {
            if (calls.incrementAndGet() == 1) throw new IOException("connection reset");
            return "ok";
        };
        var service = new AIService(flaky, null, "m", URI.create("http://127.0.0.1:9/"), null, 1);
        service.pause = waits::add;

        assertEquals("ok", service.sendMessage("hi"));
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, AIService.MAX_RETRIES + 1})
    void retriesOutOfRangeAreRejected(int retries) {
        URI endpoint = URI.create("http://127.0.0.1:9/");
        assertThrows(IllegalArgumentException.class,
                () -> new AIService(AIProvider.LOCAL, null, null, "m", endpoint, null, null, retries));
        assertThrows(IllegalArgumentException.class,
                () -> new AIService(request -> "ok", null, "m", endpoint, null, retries));
    }

    @Test
    void retryAfterReadsMillisecondsSecondsAndIgnoresDates() {
        assertEquals(Duration.ofMillis(1500), BuiltInChatProvider.retryAfter(headers("retry-after-ms", "1500")));
        assertEquals(Duration.ofSeconds(3), BuiltInChatProvider.retryAfter(headers("retry-after", " 3 ")));
        assertNull(BuiltInChatProvider.retryAfter(headers("retry-after", "Wed, 21 Oct 2026 07:28:00 GMT")));
        assertNull(BuiltInChatProvider.retryAfter(headers("retry-after", "-1")));
        assertNull(BuiltInChatProvider.retryAfter(headers("x-other", "1")));
    }

    private static HttpHeaders headers(String name, String value) {
        return HttpHeaders.of(Map.of(name, List.of(value)), (n, v) -> true);
    }

    private static void pause(HttpExchange exchange, Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
