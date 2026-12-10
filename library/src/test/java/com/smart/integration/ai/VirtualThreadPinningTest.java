package com.smart.integration.ai;

import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingStream;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VirtualThreadPinningTest {

    /**
     * A virtual thread waiting for a slow reply must not stay pinned to its carrier thread. Java 21 pins a virtual
     * thread that blocks while holding a monitor, and records jdk.VirtualThreadPinned when it does.
     */
    @Test
    void waitingForAReplyDoesNotPinTheVirtualThread() throws Exception {
        List<RecordedEvent> pinned = new CopyOnWriteArrayList<>();
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
                MockHttpServer.readBody(exchange);
                sleep(Duration.ofMillis(300));
                MockHttpServer.reply(exchange, 200, "{\"message\":{\"content\":\"ok\"}}");
            });
             var events = new RecordingStream()) {
            events.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ZERO).withStackTrace();
            events.onEvent("jdk.VirtualThreadPinned", pinned::add);
            events.startAsync();

            var service = new AIService(AIProvider.LOCAL, null, null, "m", mock.endpoint(), null);
            var reply = new AtomicReference<String>();
            var failure = new AtomicReference<Throwable>();
            Thread caller = Thread.ofVirtual().unstarted(() -> {
                try {
                    reply.set(service.sendMessage("customer", "hi"));
                } catch (Throwable e) {
                    failure.set(e);
                }
            });
            caller.start();
            caller.join();
            events.stop(); // Delivers the events recorded so far.

            assertEquals(null, failure.get());
            assertEquals("ok", reply.get());
            // Only the caller counts: the mock server's own handler threads may be pinned inside the JDK.
            List<String> callerPinnedIn = pinned.stream()
                    .filter(event -> event.getThread() != null && event.getThread().getJavaThreadId() == caller.threadId())
                    .map(VirtualThreadPinningTest::frames)
                    .toList();
            assertTrue(callerPinnedIn.isEmpty(), "pinned while waiting:\n" + String.join("\n---\n", callerPinnedIn));
        }
    }

    private static String frames(RecordedEvent event) {
        if (event.getStackTrace() == null) return "";
        StringBuilder stack = new StringBuilder();
        for (RecordedFrame frame : event.getStackTrace().getFrames()) {
            stack.append(frame.getMethod().getType().getName()).append('.').append(frame.getMethod().getName()).append('\n');
        }
        return stack.toString();
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
