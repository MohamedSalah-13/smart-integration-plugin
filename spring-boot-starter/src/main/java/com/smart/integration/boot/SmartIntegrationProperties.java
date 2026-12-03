package com.smart.integration.boot;

import com.smart.integration.ai.AIProvider;
import com.smart.integration.whatsapp.WhatsAppProvider;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.time.Duration;

/** Settings for the automatically configured integration client. */
@ConfigurationProperties("smart-integration")
public record SmartIntegrationProperties(Ai ai, WhatsApp whatsapp) {
    public record Ai(AIProvider provider, String apiKey, URI endpoint, Duration timeout,
                     String model, String systemPrompt) {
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
