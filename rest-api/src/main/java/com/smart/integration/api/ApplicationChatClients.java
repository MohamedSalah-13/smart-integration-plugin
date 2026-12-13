package com.smart.integration.api;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.boot.SmartIntegrationProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gives each application its own AI client and so its own conversation storage: one application can neither
 * read another's sessions nor push them out of the client's session limit. Only applications with a configured
 * key authenticate, so integration.api.keys bounds the number of clients.
 * <p>
 * The clients are not closed when the service stops. The process ends anyway, and SmartIntegrationClient.close()
 * waits without a limit for a provider that went silent in the middle of a reply, which would hold up the exit.
 */
@Component
@Profile("!demo")
class ApplicationChatClients {
    private final SmartIntegrationProperties.Ai ai;
    private final Map<String, SmartIntegrationClient> clients = new ConcurrentHashMap<>();

    ApplicationChatClients(SmartIntegrationProperties properties) {
        this.ai = properties.ai();
    }

    /** Created on the application's first chat request and reused after that. */
    SmartIntegrationClient forApplication(String app) {
        return clients.computeIfAbsent(app, id -> create());
    }

    /**
     * Uses the smart-integration.ai settings exactly as the starter does for its own client, which has already
     * validated them at startup. Without AI settings the client answers chat like the starter's: not configured.
     */
    private SmartIntegrationClient create() {
        var builder = new SmartIntegrationClient.Builder();
        if (ai != null) {
            builder.withAI(ai.provider(), ai.apiKey()).withAIModel(ai.model());
            if (ai.endpoint() != null) builder.withAIEndpoint(ai.endpoint());
            if (ai.timeout() != null) builder.withAITimeout(ai.timeout());
            if (ai.systemPrompt() != null) builder.withSystemPrompt(ai.systemPrompt());
            if (ai.maxTokens() != null) builder.withAIMaxTokens(ai.maxTokens());
            if (ai.retries() != null) builder.withAIRetries(ai.retries());
        }
        return builder.build();
    }
}
