package com.smart.integration;

import com.smart.integration.ai.AIProvider;
import com.smart.integration.ai.AIService;
import com.smart.integration.ai.ChatProvider;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.whatsapp.WhatsAppProvider;
import com.smart.integration.whatsapp.WhatsAppSender;
import com.smart.integration.whatsapp.WhatsAppSenderFactory;
import com.smart.integration.whatsapp.WhatsAppTemplate;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Sends WhatsApp messages and asks an AI provider, configured once with {@link Builder}. One client is safe to share
 * between threads. Close it when the application stops; Spring Boot closes the starter's client for you.
 */
public class SmartIntegrationClient implements AutoCloseable {

    private final String waApiUrl;
    private final String waApiToken;
    private final WhatsAppSender waSender;

    private final AIService aiService;
    private final AtomicBoolean closed = new AtomicBoolean();

    private SmartIntegrationClient(Builder builder) {
        this.waApiUrl = builder.waApiUrl;
        this.waApiToken = builder.waApiToken;
        this.waSender = builder.createWhatsAppSender();
        this.aiService = builder.createAIService();
    }

    /**
     * Sends a text message. Failures, including HTTP errors and timeouts, come back as a failed {@link
     * WhatsAppSender.SendResult} rather than an exception. The client sends the message once. Before you send a
     * failed message again, check {@link WhatsAppSender.SendResult#outcomeUnknown()}: when it is true, the customer
     * may already have the message.
     *
     * @throws IllegalStateException if WhatsApp is not configured or the client is closed
     */
    public WhatsAppSender.SendResult sendWhatsAppMessage(String phone, String message) {
        requireOpen();
        if (waSender == null) {
            throw new IllegalStateException("WhatsApp service is not configured properly.");
        }
        return waSender.send(waApiUrl, waApiToken, phone, message);
    }

    /**
     * Sends a message from a template the provider has already approved. Use this with META_CLOUD for
     * notifications to customers who have not written in the last 24 hours. Failures are reported as in
     * {@link #sendWhatsAppMessage}.
     *
     * @throws UnsupportedOperationException when the configured provider has no template messages
     */
    public WhatsAppSender.SendResult sendWhatsAppTemplate(String phone, WhatsAppTemplate template) {
        requireOpen();
        if (waSender == null) {
            throw new IllegalStateException("WhatsApp service is not configured properly.");
        }
        return waSender.sendTemplate(waApiUrl, waApiToken, phone, Objects.requireNonNull(template, "template"));
    }

    /**
     * Asks the AI in one shared session, for an application with a single user.
     *
     * @return the assistant's reply
     * @throws AIServiceException    if no reply arrives; see {@link AIServiceException#isRetryable()}
     * @throws IllegalStateException if AI is not configured or the client is closed
     */
    public String askAI(String message) throws AIServiceException {
        requireAiConfigured();
        return aiService.sendMessage(message);
    }

    /**
     * Asks the AI in the session {@code sessionId}, such as a customer's phone number, so each user of a multi-user
     * bot has a separate history.
     *
     * @return the assistant's reply
     * @throws AIServiceException    if no reply arrives; see {@link AIServiceException#isRetryable()}
     * @throws IllegalStateException if AI is not configured or the client is closed
     */
    public String askAI(String sessionId, String message) throws AIServiceException {
        requireAiConfigured();
        return aiService.sendMessage(sessionId, message);
    }

    /** Clears the shared session's history. Does nothing when AI is not configured. */
    public void clearAIChat() {
        if (aiService != null) {
            aiService.clearHistory();
        }
    }

    /** Clears one session's history so its next question starts a new conversation. */
    public void clearAIChat(String sessionId) {
        if (aiService != null) {
            aiService.clearHistory(sessionId);
        }
    }

    /**
     * Closes the HTTP clients this client created: the built-in AI provider's and the WhatsApp sender's, including
     * a sender made by the factory given to {@link Builder#withWhatsAppSender}. Waits for requests in progress to
     * finish. A custom {@link ChatProvider} belongs to the application and stays open. After this, {@code askAI}
     * and the send methods throw {@link IllegalStateException}. Closing again does nothing. Spring Boot closes the
     * starter's client when the application context closes.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        try {
            if (aiService != null) aiService.close();
        } finally {
            if (waSender != null) waSender.close();
        }
    }

    private void requireOpen() {
        if (closed.get()) throw new IllegalStateException("SmartIntegrationClient is closed");
    }

    private void requireAiConfigured() {
        requireOpen();
        if (aiService == null) {
            throw new IllegalStateException("AI service is not configured.");
        }
    }

    /** Configures a {@link SmartIntegrationClient}. Set up AI, WhatsApp, or both, then call {@link #build()}. */
    public static class Builder {
        /** Sent before each conversation unless {@link #withSystemPrompt(String)} replaces it. */
        public static final String DEFAULT_SYSTEM_PROMPT = "You are a helpful assistant. Keep replies short.";

        private String waApiUrl;
        private String waApiToken;
        private WhatsAppProvider waProvider;
        private Function<Duration, WhatsAppSender> waFactory;
        private Duration waTimeout;

        private AIProvider aiProvider;
        private ChatProvider customAI;
        private URI aiEndpoint;
        private Duration aiTimeout;
        private String aiApiKey;
        private String aiModel;
        private Integer aiMaxTokens;
        private int aiRetries;
        private String aiSystemPrompt = DEFAULT_SYSTEM_PROMPT;

        /**
         * Sends WhatsApp messages through a built-in provider. A null provider turns WhatsApp off.
         *
         * @param apiUrl   the provider's full send URL, such as UltraMsg's {@code .../instanceXXXX/messages/chat}
         * @param apiToken the provider's token
         * @return this builder
         * @throws IllegalArgumentException if a provider is given without a token, or with a URL that is not an
         *                                  absolute http or https URL
         */
        public Builder withWhatsApp(WhatsAppProvider provider, String apiUrl, String apiToken) {
            if (provider != null && (apiUrl == null || apiUrl.isBlank() || apiToken == null || apiToken.isBlank())) {
                throw new IllegalArgumentException(
                        "apiUrl and apiToken are required when a WhatsApp provider is configured.");
            }
            if (provider != null) requireHttpUrl(apiUrl);
            this.waFactory = null;
            this.waProvider = provider;
            this.waApiUrl = apiUrl;
            this.waApiToken = apiToken;
            return this;
        }

        /**
         * Sends WhatsApp messages through the application's own sender. The factory is called once, in
         * {@link #build()}, with the configured request timeout, and the client closes the sender it returns.
         *
         * @return this builder
         * @throws IllegalArgumentException if {@code apiUrl} is not an absolute http or https URL
         */
        public Builder withWhatsAppSender(Function<Duration, WhatsAppSender> factory, String apiUrl, String apiToken) {
            Objects.requireNonNull(factory, "factory");
            requireHttpUrl(apiUrl);
            this.waFactory = factory;
            this.waProvider = null;
            this.waApiUrl = apiUrl;
            this.waApiToken = apiToken;
            return this;
        }

        /** Rejects a URL the senders could never call, so the mistake shows at startup instead of on each send. */
        private static void requireHttpUrl(String apiUrl) {
            try {
                HttpRequest.newBuilder(URI.create(apiUrl));
            } catch (IllegalArgumentException e) {
                // The JDK's message repeats the URL, which can carry a token.
                throw new IllegalArgumentException("apiUrl must be an absolute http or https URL");
            }
        }

        /**
         * Sets the deadline for one WhatsApp request. The default is 20 seconds for UltraMsg and 15 for the others.
         *
         * @return this builder
         * @throws IllegalArgumentException if {@code timeout} is null, zero or negative
         */
        public Builder withWhatsAppTimeout(Duration timeout) {
            this.waTimeout = positiveTimeout(timeout);
            return this;
        }

        private WhatsAppSender createWhatsAppSender() {
            if (waFactory != null) {
                Duration timeout = waTimeout != null ? waTimeout : Duration.ofSeconds(15);
                return Objects.requireNonNull(waFactory.apply(timeout), "WhatsApp sender factory returned null");
            }
            if (waProvider == null) return null;
            return waTimeout == null ? WhatsAppSenderFactory.create(waProvider)
                    : WhatsAppSenderFactory.create(waProvider, waTimeout);
        }

        /**
         * Asks a built-in AI provider. {@link #build()} rejects a missing key for every provider except
         * {@link AIProvider#LOCAL}, which runs Ollama without one.
         *
         * @return this builder
         */
        public Builder withAI(AIProvider provider, String apiKey) {
            this.customAI = null;
            this.aiProvider = provider;
            this.aiApiKey = apiKey;
            return this;
        }

        /** Registers an external provider. Set its full URI using withAIEndpoint. */
        public Builder withAIProvider(ChatProvider provider) {
            this.customAI = Objects.requireNonNull(provider, "provider");
            this.aiProvider = null;
            this.aiApiKey = null;
            return this;
        }

        /**
         * Sends AI requests to this full URI instead of the provider's default, for example a proxy or an
         * OpenAI-compatible server. Required with {@link #withAIProvider(ChatProvider)}.
         *
         * @return this builder
         * @throws IllegalArgumentException if {@code endpoint} is not an absolute http or https URI
         */
        public Builder withAIEndpoint(URI endpoint) {
            HttpRequest.newBuilder(endpoint);
            this.aiEndpoint = endpoint;
            return this;
        }

        /**
         * Sets the deadline for one AI request. The default is 120 seconds for {@link AIProvider#LOCAL} and 60 for
         * the others. With {@link #withAIRetries(int)}, each attempt gets the full timeout.
         *
         * @return this builder
         * @throws IllegalArgumentException if {@code timeout} is null, zero or negative
         */
        public Builder withAITimeout(Duration timeout) {
            this.aiTimeout = positiveTimeout(timeout);
            return this;
        }

        private static Duration positiveTimeout(Duration timeout) {
            if (timeout == null || !timeout.isPositive()) throw new IllegalArgumentException("timeout must be positive");
            return timeout;
        }

        private AIService createAIService() {
            if (customAI != null) {
                if (aiEndpoint == null) throw new IllegalStateException("A custom AI provider requires withAIEndpoint");
                if (aiMaxTokens != null) {
                    throw new IllegalStateException(
                            "withAIMaxTokens applies only to built-in AI providers; set the limit in your ChatProvider");
                }
                return new AIService(customAI, aiSystemPrompt, aiModel, aiEndpoint, aiTimeout, aiRetries);
            }
            return aiProvider == null ? null
                    : new AIService(aiProvider, aiApiKey, aiSystemPrompt, aiModel, aiEndpoint, aiTimeout, aiMaxTokens,
                    aiRetries);
        }

        /** Sets the model instead of the provider's default. Recommended, because providers retire models. */
        public Builder withAIModel(String model) {
            this.aiModel = model;
            return this;
        }

        /**
         * Limits the tokens one reply may generate, including a reasoning model's reasoning tokens. OpenAI and Groq
         * receive it as {@code max_completion_tokens}, Anthropic as {@code max_tokens}, Gemini as
         * {@code generationConfig.maxOutputTokens}, and Ollama as {@code options.num_predict}. Without this setting,
         * OpenAI, Groq, and Anthropic receive 1000, and Gemini and Ollama apply their own limit.
         * <p>
         * Reasoning models need a much higher limit. A reply that reaches the limit before any text fails with
         * {@link AIServiceException}. A custom {@link ChatProvider} sets its own limit, so {@link #build()} rejects
         * this setting together with {@link #withAIProvider(ChatProvider)}.
         *
         * @param maxTokens the most tokens one reply may generate
         * @return this builder
         * @throws IllegalArgumentException if {@code maxTokens} is less than 1
         */
        public Builder withAIMaxTokens(int maxTokens) {
            if (maxTokens < 1) throw new IllegalArgumentException("maxTokens must be positive");
            this.aiMaxTokens = maxTokens;
            return this;
        }

        /**
         * Sends a message again after a failure that {@link AIServiceException#isRetryable()} marks retryable: HTTP
         * 408, 429 and 5xx, timeouts, and network failures. It waits the provider's Retry-After when the response
         * has one, and otherwise a random wait of up to 1, 2, 4 and then 8 seconds. A provider that asks for more
         * than 30 seconds gets no retry. The message's session waits for the retries, and its history changes only
         * when a reply arrives. Each attempt has the full {@link #withAITimeout(Duration)}. Without this setting, each
         * message is sent once.
         *
         * @param retries how many more times to send a message, from 0 to {@link AIService#MAX_RETRIES}
         * @return this builder
         * @throws IllegalArgumentException if {@code retries} is out of range
         */
        public Builder withAIRetries(int retries) {
            if (retries < 0 || retries > AIService.MAX_RETRIES) {
                throw new IllegalArgumentException("retries must be between 0 and " + AIService.MAX_RETRIES);
            }
            this.aiRetries = retries;
            return this;
        }

        /**
         * Sets the instructions sent before each conversation, in place of {@link #DEFAULT_SYSTEM_PROMPT}.
         * A null or blank prompt sends none.
         *
         * @param prompt the instructions for the model
         * @return this builder
         */
        public Builder withSystemPrompt(String prompt) {
            this.aiSystemPrompt = prompt;
            return this;
        }

        /**
         * Creates the client.
         *
         * @throws IllegalArgumentException if a built-in AI provider other than LOCAL has no API key
         * @throws IllegalStateException    if a custom AI provider has no endpoint, or is combined with
         *                                  {@link #withAIMaxTokens(int)}
         */
        public SmartIntegrationClient build() {
            return new SmartIntegrationClient(this);
        }
    }
}
