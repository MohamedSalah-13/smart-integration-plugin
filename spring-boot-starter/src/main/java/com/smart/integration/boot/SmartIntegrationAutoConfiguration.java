package com.smart.integration.boot;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIProvider;
import com.smart.integration.ai.AIService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

import java.net.URI;

/** Creates the integration client from application configuration. */
@AutoConfiguration
@ConditionalOnMissingBean(SmartIntegrationClient.class)
@EnableConfigurationProperties(SmartIntegrationProperties.class)
public class SmartIntegrationAutoConfiguration {
    @Bean
    SmartIntegrationClient smartIntegrationClient(SmartIntegrationProperties properties) {
        var builder = new SmartIntegrationClient.Builder();
        var ai = properties.ai();
        if (ai != null) {
            require(ai.provider() != null, "ai.provider");
            require(ai.provider() == AIProvider.LOCAL || StringUtils.hasText(ai.apiKey()), "ai.api-key");
            builder.withAI(ai.provider(), ai.apiKey()).withAIModel(ai.model());
            if (ai.endpoint() != null) {
                require(isHttpEndpoint(ai.endpoint()), "ai.endpoint");
                builder.withAIEndpoint(ai.endpoint());
            }
            if (ai.timeout() != null) {
                require(ai.timeout().isPositive(), "ai.timeout");
                builder.withAITimeout(ai.timeout());
            }
            if (ai.maxTokens() != null) {
                require(ai.maxTokens() > 0, "ai.max-tokens");
                builder.withAIMaxTokens(ai.maxTokens());
            }
            if (ai.retries() != null) {
                require(ai.retries() >= 0 && ai.retries() <= AIService.MAX_RETRIES, "ai.retries");
                builder.withAIRetries(ai.retries());
            }
            if (ai.systemPrompt() != null) builder.withSystemPrompt(ai.systemPrompt());
        }

        var whatsapp = properties.whatsapp();
        if (whatsapp != null) {
            require(whatsapp.provider() != null, "whatsapp.provider");
            require(isHttpEndpoint(whatsapp.endpoint()), "whatsapp.endpoint");
            require(StringUtils.hasText(whatsapp.token()), "whatsapp.token");
            builder.withWhatsApp(whatsapp.provider(), whatsapp.endpoint().toString(), whatsapp.token());
            if (whatsapp.timeout() != null) {
                require(whatsapp.timeout().isPositive(), "whatsapp.timeout");
                builder.withWhatsAppTimeout(whatsapp.timeout());
            }
        }
        return builder.build();
    }

    private static boolean isHttpEndpoint(URI uri) {
        return uri != null && uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
    }

    private static void require(boolean valid, String property) {
        if (!valid) throw new IllegalArgumentException("Missing or invalid property smart-integration." + property);
    }
}
