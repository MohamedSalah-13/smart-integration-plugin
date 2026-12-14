package com.smart.integration.internal;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeoutException;

import static java.util.concurrent.TimeUnit.NANOSECONDS;

/**
 * Sends requests whose timeout covers the whole exchange. Before Java 26 the JDK stops a request's timer when the
 * response headers arrive, so a provider that then goes silent would hold the caller without a limit, and
 * {@link HttpClient#close()} with it.
 * <p>
 * Not part of the public API: the library's own providers and senders share it, and it may change in any release.
 */
public final class TimedHttp {

    private TimedHttp() {
    }

    /**
     * Sends a request like {@link HttpClient#send}, and also applies its timeout to the response body. When the time
     * runs out mid-body, the exchange is cancelled and this throws {@link HttpTimeoutException}, as the JDK does
     * while it waits for the headers.
     *
     * @param request a request with a timeout
     */
    public static HttpResponse<String> send(HttpClient client, HttpRequest request)
            throws IOException, InterruptedException {
        long timeout = NANOSECONDS.convert(request.timeout().orElseThrow());
        long start = System.nanoTime();
        return client.send(request, headers -> new TimedBody(
                HttpResponse.BodyHandlers.ofString().apply(headers), timeout - (System.nanoTime() - start)));
    }

    /** Collects a text body until the time is up, then fails and cancels the rest of the exchange. */
    private static final class TimedBody implements HttpResponse.BodySubscriber<String> {
        private final HttpResponse.BodySubscriber<String> text;
        private final CompletableFuture<Flow.Subscription> subscription = new CompletableFuture<>();
        private final CompletableFuture<String> body = new CompletableFuture<>();

        TimedBody(HttpResponse.BodySubscriber<String> text, long nanosLeft) {
            this.text = text;
            text.getBody().toCompletableFuture().orTimeout(nanosLeft, NANOSECONDS).whenComplete((value, failure) -> {
                if (failure == null) {
                    body.complete(value);
                } else if (failure instanceof TimeoutException) {
                    body.completeExceptionally(new HttpTimeoutException("request timed out before the response was complete"));
                    // Closes the HTTP/1.1 connection or resets the HTTP/2 stream, so nothing keeps waiting for the rest.
                    subscription.thenAccept(Flow.Subscription::cancel);
                } else {
                    body.completeExceptionally(failure);
                }
            });
        }

        @Override
        public CompletionStage<String> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription.complete(subscription);
            text.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> item) {
            text.onNext(item);
        }

        @Override
        public void onError(Throwable failure) {
            text.onError(failure);
        }

        @Override
        public void onComplete() {
            text.onComplete();
        }
    }
}
