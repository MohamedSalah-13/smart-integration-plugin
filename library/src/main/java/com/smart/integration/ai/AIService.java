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
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * خدمة موحّدة للتحدث مع أكثر من مزوّد AI بنفس الواجهة.
 * <p>
 * تدعم أكثر من "جلسة محادثة" (session) في نفس الوقت عن طريق sendMessage(sessionId, message):
 * ده مهم لو الـ plugin ده هيُستخدم من بوت واتساب مثلاً، بحيث كل رقم هاتف له تاريخ محادثة
 * منفصل بدل ما يشتركوا كلهم في نفس الـ history (كان ده باگ في النسخة الأصلية).
 */
public class AIService implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(AIService.class);
    private static final String DEFAULT_SESSION = "__default__";
    private static final int MAX_HISTORY_MESSAGES = 20; // لا يشمل الـ system prompt

    private final ConversationSessions sessions;
    private final ChatProvider provider;
    private final String providerName;
    private final String model;
    private final String systemPrompt;
    private final URI endpoint;
    private final Duration timeout;
    private final AtomicBoolean closed = new AtomicBoolean();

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
        this(provider, apiKey, systemPrompt, model, endpoint, timeout, maxTokens, new ConversationSessions());
    }

    AIService(AIProvider provider, String apiKey, String systemPrompt, String model,
              URI endpoint, Duration timeout, Integer maxTokens, ConversationSessions sessions) {
        if (provider == null) throw new IllegalArgumentException("AIProvider must not be null");
        if (maxTokens != null && maxTokens < 1) throw new IllegalArgumentException("maxTokens must be positive");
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
        this.provider = Objects.requireNonNull(provider, "provider");
        this.providerName = "custom AI provider";
        this.systemPrompt = systemPrompt;
        this.model = model;
        this.endpoint = Objects.requireNonNull(endpoint, "endpoint");
        this.timeout = timeout != null ? timeout : Duration.ofSeconds(60);
        HttpRequest.newBuilder(this.endpoint).timeout(this.timeout);
        this.sessions = new ConversationSessions();
    }

    /** يرسل رسالة ضمن الجلسة الافتراضية (مناسب لتطبيق ذو مستخدم واحد). */
    public String sendMessage(String userMessage) throws AIServiceException {
        return sendMessage(DEFAULT_SESSION, userMessage);
    }

    /**
     * يرسل رسالة ضمن جلسة محددة (مثلاً رقم هاتف واتساب)، بحيث كل جلسة عندها
     * تاريخ محادثة مستقل عن الباقي، ونفس الـ AIService instance ممكن يخدم عدة مستخدمين بأمان.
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

    private String requestReply(List<ChatMessage> messages) throws AIServiceException {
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

    /** يمسح تاريخ الجلسة الافتراضية. */
    public void clearHistory() {
        clearHistory(DEFAULT_SESSION);
    }

    /** يمسح تاريخ جلسة محددة (مثلاً بعد ما مستخدم واتساب معين يطلب "ابدأ من جديد"). */
    public void clearHistory(String sessionId) {
        sessions.clear(sessionId);
    }
}
