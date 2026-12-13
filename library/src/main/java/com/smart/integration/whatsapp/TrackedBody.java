package com.smart.integration.whatsapp;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.util.concurrent.Flow;

/**
 * A request body that knows whether the HTTP client started to send it. The client asks for the body only once it has
 * a connection, so a request that failed before that never reached the provider. This holds for every kind of failure,
 * so no list of exception types has to be kept.
 */
final class TrackedBody implements HttpRequest.BodyPublisher {

    private final HttpRequest.BodyPublisher body;
    private boolean started;
    private boolean withdrawn;

    TrackedBody(String body) {
        this.body = HttpRequest.BodyPublishers.ofString(body);
    }

    /**
     * Stops a body that has not started, so it cannot be sent later by an exchange that is still being cancelled.
     *
     * @return true if none of the body was sent and none will be, or false if the provider may have received it
     */
    synchronized boolean withdraw() {
        withdrawn = !started;
        return withdrawn;
    }

    private synchronized boolean start() {
        started = !withdrawn;
        return started;
    }

    @Override
    public long contentLength() {
        return body.contentLength();
    }

    @Override
    public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
        if (start()) {
            body.subscribe(subscriber);
            return;
        }
        subscriber.onSubscribe(new Flow.Subscription() {
            @Override
            public void request(long n) {
            }

            @Override
            public void cancel() {
            }
        });
        subscriber.onError(new IOException("request cancelled before it was sent"));
    }
}
