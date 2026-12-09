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
import java.util.function.Function;

public class SmartIntegrationClient {

    private final String waApiUrl;
    private final String waApiToken;
    private final WhatsAppSender waSender;

    private final AIService aiService;

    private SmartIntegrationClient(Builder builder) {
        this.waApiUrl = builder.waApiUrl;
        this.waApiToken = builder.waApiToken;
        this.waSender = builder.createWhatsAppSender();
        this.aiService = builder.createAIService();
    }

    // ==========================================
    // واجهة الواتساب
    // ==========================================
    public WhatsAppSender.SendResult sendWhatsAppMessage(String phone, String message) {
        if (waSender == null) {
            throw new IllegalStateException("WhatsApp service is not configured properly.");
        }
        return waSender.send(waApiUrl, waApiToken, phone, message);
    }

    /**
     * Sends a message from a template the provider has already approved. Use this with META_CLOUD for
     * notifications to customers who have not written in the last 24 hours.
     *
     * @throws UnsupportedOperationException when the configured provider has no template messages
     */
    public WhatsAppSender.SendResult sendWhatsAppTemplate(String phone, WhatsAppTemplate template) {
        if (waSender == null) {
            throw new IllegalStateException("WhatsApp service is not configured properly.");
        }
        return waSender.sendTemplate(waApiUrl, waApiToken, phone, Objects.requireNonNull(template, "template"));
    }

    // ==========================================
    // واجهة الذكاء الاصطناعي
    // ==========================================

    /** يستخدم جلسة محادثة واحدة مشتركة - مناسب لتطبيق ذو مستخدم واحد فقط. */
    public String askAI(String message) throws AIServiceException {
        requireAiConfigured();
        return aiService.sendMessage(message);
    }

    /**
     * يستخدم جلسة محادثة مستقلة لكل sessionId (مثلاً رقم هاتف واتساب)، بحيث
     * لو الـ plugin ده بيخدم أكتر من مستخدم في نفس الوقت (بوت واتساب مثلاً)،
     * كل مستخدم يكون ليه تاريخ محادثة منفصل تمامًا عن الباقي.
     */
    public String askAI(String sessionId, String message) throws AIServiceException {
        requireAiConfigured();
        return aiService.sendMessage(sessionId, message);
    }

    public void clearAIChat() {
        if (aiService != null) {
            aiService.clearHistory();
        }
    }

    public void clearAIChat(String sessionId) {
        if (aiService != null) {
            aiService.clearHistory(sessionId);
        }
    }

    private void requireAiConfigured() {
        if (aiService == null) {
            throw new IllegalStateException("AI service is not configured.");
        }
    }

    // ==========================================
    // نمط البناء (Builder)
    // ==========================================
    public static class Builder {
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
        private String aiSystemPrompt = "أنت مساعد ذكي. أجب باختصار."; // قيمة افتراضية

        public Builder withWhatsApp(WhatsAppProvider provider, String apiUrl, String apiToken) {
            if (provider != null && (apiUrl == null || apiUrl.isBlank() || apiToken == null || apiToken.isBlank())) {
                throw new IllegalArgumentException(
                        "apiUrl and apiToken are required when a WhatsApp provider is configured.");
            }
            this.waFactory = null;
            this.waProvider = provider;
            this.waApiUrl = apiUrl;
            this.waApiToken = apiToken;
            return this;
        }

        /** Creates the application's sender once per client with its configured request timeout. */
        public Builder withWhatsAppSender(Function<Duration, WhatsAppSender> factory, String apiUrl, String apiToken) {
            Objects.requireNonNull(factory, "factory");
            HttpRequest.newBuilder(URI.create(apiUrl));
            this.waFactory = factory;
            this.waProvider = null;
            this.waApiUrl = apiUrl;
            this.waApiToken = apiToken;
            return this;
        }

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

        public Builder withAIEndpoint(URI endpoint) {
            HttpRequest.newBuilder(endpoint);
            this.aiEndpoint = endpoint;
            return this;
        }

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
                return new AIService(customAI, aiSystemPrompt, aiModel, aiEndpoint, aiTimeout);
            }
            return aiProvider == null ? null
                    : new AIService(aiProvider, aiApiKey, aiSystemPrompt, aiModel, aiEndpoint, aiTimeout);
        }

        /** اختياري: يحدد موديل مختلف عن الافتراضي الخاص بالـ provider (موصى به). */
        public Builder withAIModel(String model) {
            this.aiModel = model;
            return this;
        }

        public Builder withSystemPrompt(String prompt) {
            this.aiSystemPrompt = prompt;
            return this;
        }

        public SmartIntegrationClient build() {
            return new SmartIntegrationClient(this);
        }
    }
}
