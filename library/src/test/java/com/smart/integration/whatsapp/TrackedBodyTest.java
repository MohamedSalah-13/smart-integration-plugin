package com.smart.integration.whatsapp;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** "Certainly not sent" stays true even if the HTTP client asks for the body after the send has failed. */
class TrackedBodyTest {

    @Test
    void withdrawnBodyIsNeverSent() {
        TrackedBody body = new TrackedBody("hello");

        assertTrue(body.withdraw());
        assertThrows(CompletionException.class, () -> read(body));
    }

    @Test
    void bodyThatStartedCannotBeWithdrawn() {
        TrackedBody body = new TrackedBody("hello");

        assertEquals("hello", read(body));
        assertFalse(body.withdraw());
        assertEquals("hello", read(body), "the HTTP client may send a started body again on a new connection");
    }

    private static String read(TrackedBody body) {
        BodySubscriber<String> text = BodySubscribers.ofString(StandardCharsets.UTF_8);
        body.subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                text.onSubscribe(subscription);
            }

            @Override
            public void onNext(ByteBuffer item) {
                text.onNext(List.of(item));
            }

            @Override
            public void onError(Throwable failure) {
                text.onError(failure);
            }

            @Override
            public void onComplete() {
                text.onComplete();
            }
        });
        return text.getBody().toCompletableFuture().join();
    }
}
