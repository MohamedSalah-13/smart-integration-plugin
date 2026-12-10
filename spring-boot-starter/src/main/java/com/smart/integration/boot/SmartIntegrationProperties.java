package com.smart.integration.boot;

import com.smart.integration.ai.AIProvider;
import com.smart.integration.whatsapp.WhatsAppProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.net.URI;
import java.time.Duration;

/** Settings for the automatically configured integration client. */
@ConfigurationProperties("smart-integration")
public record SmartIntegrationProperties(Ai ai, WhatsApp whatsapp) {
    /**
     * AI provider settings.
     *
     * @param provider     the built-in AI provider
     * @param apiKey       the provider's API key, not needed for {@code local}
     * @param endpoint     the full request URI, replacing the provider's default
     * @param timeout      the deadline for one chat request
     * @param model        the model, replacing the provider's default
     * @param systemPrompt the instructions sent before each conversation
     * @param maxTokens    the most tokens one reply may generate, including reasoning tokens. Without it, openai,
     *                     groq, and anthropic receive 1000, and google-gemini and local apply their own limit.
     * @param retries      how many more times to send a message after a retryable failure, from 0 to 5.
     *                     Without it, each message is sent once.
     */
    public record Ai(AIProvider provider, String apiKey, URI endpoint, Duration timeout,
                     String model, String systemPrompt, Integer maxTokens, Integer retries) {
        // Spring binds through this constructor. The one below keeps 1.3.0's six-argument constructor calls working.
        @ConstructorBinding
        public Ai {
        }

        public Ai(AIProvider provider, String apiKey, URI endpoint, Duration timeout,
                  String model, String systemPrompt) {
            this(provider, apiKey, endpoint, timeout, model, systemPrompt, null, null);
        }

        @Override
        public String toString() {
            return "Ai[provider=" + provider + "]";
        }
    }

    public record WhatsApp(WhatsAppProvider provider, URI endpoint, String token, Duration timeout) {
        @Override
        public String toString() {
            return "WhatsApp[provider=" + provider + "]";
        }
    }
}
