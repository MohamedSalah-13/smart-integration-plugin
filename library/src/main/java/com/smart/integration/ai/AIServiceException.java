package com.smart.integration.ai;

import java.io.IOException;
import java.time.Duration;
import java.util.Optional;

/**
 * Thrown when a chat request does not produce a reply: the provider returned an error status,
 * the response had no reply text, or the request failed before a complete response arrived.
 * <p>
 * Use {@link #statusCode()} to tell failures apart, such as 401 for a rejected key or 429 for a rate limit,
 * and {@link #isRetryable()} to decide whether sending the same message again later can succeed.
 */
public class AIServiceException extends Exception {

    /** The {@link #statusCode()} of a failure without a complete HTTP response, such as a timeout. */
    public static final int NO_STATUS = -1;

    private final int statusCode;
    private final boolean retryable;
    private final Duration retryAfter;

    /** A failure without an HTTP status that retrying will not fix. */
    public AIServiceException(String message) {
        this(message, NO_STATUS, false, null);
    }

    /** A failure without an HTTP status. It is retryable when the cause is an I/O error, including timeouts. */
    public AIServiceException(String message, Throwable cause) {
        this(message, NO_STATUS, cause instanceof IOException, cause);
    }

    /** A failure reported by the provider. Status 408, 429, and 5xx responses are retryable. */
    public AIServiceException(String message, int statusCode) {
        this(message, statusCode, null);
    }

    /** A failure reported by the provider, with the wait it asked for in a Retry-After header, or null. */
    AIServiceException(String message, int statusCode, Duration retryAfter) {
        this(message, statusCode, statusCode == 408 || statusCode == 429 || statusCode >= 500, null, retryAfter);
    }

    AIServiceException(String message, int statusCode, boolean retryable, Throwable cause) {
        this(message, statusCode, retryable, cause, null);
    }

    private AIServiceException(String message, int statusCode, boolean retryable, Throwable cause, Duration retryAfter) {
        super(message, cause);
        this.statusCode = statusCode;
        this.retryable = retryable;
        this.retryAfter = retryAfter;
    }

    /** The provider's HTTP status, or {@link #NO_STATUS} when no complete response arrived. */
    public int statusCode() {
        return statusCode;
    }

    /**
     * Whether the same message may succeed if sent again later. True for rate limits, provider outages,
     * timeouts, network failures, and when every session slot is busy. False for rejected credentials,
     * rejected requests, and responses without reply text.
     */
    public boolean isRetryable() {
        return retryable;
    }

    /**
     * How long the provider asked callers to wait before trying again, when a built-in provider's error response
     * carried a {@code retry-after-ms} or {@code retry-after} header in milliseconds or seconds. Empty otherwise,
     * including for a Retry-After given as a date.
     */
    public Optional<Duration> retryAfter() {
        return Optional.ofNullable(retryAfter);
    }
}
