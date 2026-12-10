package com.smart.integration.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Chats with a built-in or custom AI provider through one interface, keeping a separate conversation history for
 * each session.
 * <p>
 * {@link #sendMessage(String, String)} takes a session ID, such as a customer's phone number, so one service can
 * serve many users at once without mixing their histories. Messages in one session are answered one at a time.
 * {@link com.smart.integration.SmartIntegrationClient} creates one for you; use this class directly only without
 * the client.
 *
 * @see com.smart.integration.SmartIntegrationClient
 */
public class AIService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AIService.class);
    private static final String DEFAULT_SESSION = "__default__";
    private static final int MAX_HISTORY_MESSAGES = 20; // The system prompt is not counted.
    /** The most retries {@code retries} may ask for. */
    public static final int MAX_RETRIES = 5;
    private static final long FIRST_BACKOFF_MILLIS = 1000;
    private static final long MAX_BACKOFF_MILLIS = 8000;
    /** A provider that asks for a longer wait gets no retry, so the caller is not held for minutes. */
    static final Duration MAX_RETRY_AFTER = Duration.ofSeconds(30);

    private final ConversationSessions sessions;
    private final ChatProvider provider;
    private final String providerName;
    private final String model;
    private final String systemPrompt;
    private final URI endpoint;
    private final Duration timeout;
    private final int retries;
    private final AtomicBoolean closed = new AtomicBoolean();
    /** Waits between attempts. Tests replace it so they do not sleep. */
    Pause pause = Thread::sleep;

    @FunctionalInterface
    interface Pause {
        void sleep(Duration duration) throws InterruptedException;
    }

    public AIService(AIProvider provider, String apiKey, String systemPrompt) {
        this(provider, apiKey, systemPrompt, null);
    }

    public AIService(AIProvider provider, String apiKey, String systemPrompt, String model) {
        this(provider, apiKey, systemPrompt, model, null, null);
    }

    public AIService(AIProvider provider, String apiKey, String systemPrompt, String model,
                     URI endpoint, Duration timeout) {
        this(provider, apiKey, systemPrompt, model, endpoint, timeout, null);
    }

    /**
     * Creates a service for a built-in provider with a limit on the tokens one reply may generate.
     *
     * @param maxTokens the most tokens one reply may generate, including a reasoning model's reasoning tokens,
     *                  or null for the provider's default. OpenAI, Groq, and Anthropic then receive 1000,
     *                  and Gemini and Ollama apply their own limit.
     * @throws IllegalArgumentException if {@code maxTokens} is less than 1, or {@code apiKey} is blank for a
     *                                  provider other than {@link AIProvider#LOCAL}
     */
    public AIService(AIProvider provider, String apiKey, String systemPrompt, String model,
                     URI endpoint, Duration timeout, Integer maxTokens) {
        this(provider, apiKey, systemPrompt, model, endpoint, timeout, maxTokens, 0);
    }

    /**
     * Creates a service for a built-in provider that sends a message again after a retryable failure.
     *
     * @param maxTokens the most tokens one reply may generate, or null for the provider's default
     * @param retries   how many more times to send a message after a failure that {@link AIServiceException#isRetryable()}
     *                  marks retryable, from 0 to {@link #MAX_RETRIES}. 0 sends each message once.
     * @throws IllegalArgumentException if {@code maxTokens} is less than 1, {@code retries} is out of range, or
     *                                  {@code apiKey} is blank for a provider other than {@link AIProvider#LOCAL}
     */
    public AIService(AIProvider provider, String apiKey, String systemPrompt, String model,
                     URI endpoint, Duration timeout, Integer maxTokens, int retries) {
        this(provider, apiKey, systemPrompt, model, endpoint, timeout, maxTokens, retries, new ConversationSessions());
    }

    AIService(AIProvider provider, String apiKey, String systemPrompt, String model,
              URI endpoint, Duration timeout, Integer maxTokens, ConversationSessions sessions) {
        this(provider, apiKey, systemPrompt, model, endpoint, timeout, maxTokens, 0, sessions);
    }

    AIService(AIProvider provider, String apiKey, String systemPrompt, String model,
              URI endpoint, Duration timeout, Integer maxTokens, int retries, ConversationSessions sessions) {
        if (provider == null) throw new IllegalArgumentException("AIProvider must not be null");
        if (maxTokens != null && maxTokens < 1) throw new IllegalArgumentException("maxTokens must be positive");
        this.retries = checkedRetries(retries);
        if (provider != AIProvider.LOCAL && (apiKey == null || apiKey.isBlank())) {
            throw new IllegalArgumentException("API Key is missing for provider: " + provider.name());
        }
        this.provider = new BuiltInChatProvider(provider, apiKey, maxTokens);
        this.providerName = provider.name();
        this.systemPrompt = systemPrompt;
        this.model = model == null || model.isBlank() ? provider.getDefaultModel() : model;
        this.endpoint = endpoint != null ? endpoint : URI.create(provider.buildApiUrl(this.model));
        this.timeout = timeout != null ? timeout : Duration.ofSeconds(provider == AIProvider.LOCAL ? 120 : 60);
        HttpRequest.newBuilder(this.endpoint).timeout(this.timeout);
        this.sessions = sessions;
    }

    public AIService(ChatProvider provider, String systemPrompt, String model, URI endpoint, Duration timeout) {
        this(provider, systemPrompt, model, endpoint, timeout, 0);
    }

    /**
     * Creates a service for an application's provider that sends a message again after a retryable failure.
     * The provider's own {@link AIServiceException} decides whether a failure is retryable; any other
     * {@link java.io.IOException}, including a timeout, is.
     *
     * @param retries how many more times to send a message after a retryable failure, from 0 to {@link #MAX_RETRIES}
     * @throws IllegalArgumentException if {@code retries} is out of range
     */
    public AIService(ChatProvider provider, String systemPrompt, String model, URI endpoint, Duration timeout,
                     int retries) {
        this.retries = checkedRetries(retries);
        this.provider = Objects.requireNonNull(provider, "provider");
        this.providerName = "custom AI provider";
        this.systemPrompt = systemPrompt;
        this.model = model;
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.timeout = timeout != null ? timeout : Duration.ofSeconds(60);
        HttpRequest.newBuilder(this.endpoint).timeout(this.timeout);
        this.sessions = new ConversationSessions();
    }

    /**
     * Sends a message in the default session, for an application with a single user.
     *
     * @return the assistant's reply
     * @throws AIServiceException if no reply arrives; see {@link AIServiceException#isRetryable()}
     */
    public String sendMessage(String userMessage) throws AIServiceException {
        return sendMessage(DEFAULT_SESSION, userMessage);
    }

    /**
     * Sends a message in the session {@code sessionId}, such as a customer's phone number. Each session has its own
     * history, and one service can serve many sessions at once. A failed message leaves the history unchanged.
     *
     * @return the assistant's reply
     * @throws AIServiceException if no reply arrives; see {@link AIServiceException#isRetryable()}
     */
    public String sendMessage(String sessionId, String userMessage) throws AIServiceException {
        if (closed.get()) throw new IllegalStateException("AIService is closed");
        var session = sessions.acquire(sessionId);
        try {
            session.lock.lock();
            try {
                List<ChatMessage> request = new ArrayList<>();
                if (systemPrompt != null && !systemPrompt.isBlank()) {
                    request.add(new ChatMessage("system", systemPrompt));
                }
                request.addAll(session.history);
                ChatMessage question = new ChatMessage("user", userMessage);
                request.add(question);

                String response = requestReply(request);
                session.history.add(question);
                session.history.add(new ChatMessage("assistant", response));
                if (session.history.size() > MAX_HISTORY_MESSAGES) {
                    session.history.subList(0, 2).clear();
                }
                return response;
            } finally {
                session.lock.unlock();
            }
        } finally {
            sessions.release(sessionId, session);
        }
    }

    private static int checkedRetries(int retries) {
        if (retries < 0 || retries > MAX_RETRIES) {
            throw new IllegalArgumentException("retries must be between 0 and " + MAX_RETRIES);
        }
        return retries;
    }

    /** Sends the same request again after a retryable failure. The caller holds the session, so history waits. */
    private String requestReply(List<ChatMessage> messages) throws AIServiceException {
        for (int retry = 1; ; retry++) {
            try {
                return requestOnce(messages);
            } catch (AIServiceException failure) {
                Duration wait = retryDelay(failure, retry);
                if (wait == null) throw failure;
                log.info("Retrying AI request to {} in {} ms after {} (retry {} of {})",
                        providerName, wait.toMillis(), describe(failure), retry, retries);
                try {
                    pause.sleep(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw failure;
                }
                if (closed.get()) throw failure; // Closed during the wait: the HTTP client is gone.
            }
        }
    }

    /**
     * Returns the wait before retry number {@code retry}, or null to give up. Uses the provider's Retry-After
     * when it sent one, and otherwise waits 0.5 to 1 seconds, then 1 to 2, doubling up to 4 to 8 seconds.
     */
    private Duration retryDelay(AIServiceException failure, int retry) {
        if (retry > retries || !failure.isRetryable() || closed.get() || Thread.currentThread().isInterrupted()) {
            return null;
        }
        var asked = failure.retryAfter();
        if (asked.isPresent()) return asked.get().compareTo(MAX_RETRY_AFTER) <= 0 ? asked.get() : null;
        long backoff = Math.min(MAX_BACKOFF_MILLIS, FIRST_BACKOFF_MILLIS << Math.min(retry - 1, 10));
        return Duration.ofMillis(backoff / 2 + ThreadLocalRandom.current().nextLong(backoff / 2 + 1));
    }

    /** Names a failure for the log without its message, which may carry provider details. */
    private static String describe(AIServiceException failure) {
        if (failure.statusCode() != AIServiceException.NO_STATUS) return "HTTP " + failure.statusCode();
        return failure.getCause() == null ? "a failure" : failure.getCause().getClass().getSimpleName();
    }

    private String requestOnce(List<ChatMessage> messages) throws AIServiceException {
        log.debug("Sending AI request to {}", providerName);
        try {
            String response = provider.reply(new ChatRequest(endpoint, timeout, model, messages));
            return Objects.requireNonNull(response, "Chat provider returned null");
        } catch (AIServiceException e) {
            throw e;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            UUID requestId = UUID.randomUUID();
            log.warn("AI request to {} failed (requestId={}, type={})", providerName, requestId, e.getClass().getSimpleName());
            throw new AIServiceException("Failed to get a response from " + providerName + " (requestId=" + requestId + ")", e);
        }
    }

    /**
     * Closes the HTTP client of a built-in provider, waiting for requests in progress to finish. A custom
     * {@link ChatProvider} belongs to the application and stays open. Later messages throw
     * {@link IllegalStateException}. Closing again does nothing.
     */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true) && provider instanceof BuiltInChatProvider builtIn) {
            builtIn.close();
        }
    }

    /** Clears the default session's history. */
    public void clearHistory() {
        clearHistory(DEFAULT_SESSION);
    }

    /** Clears one session's history, for example when a customer asks to start over. Waits for a reply in progress. */
    public void clearHistory(String sessionId) {
        sessions.clear(sessionId);
    }
}
