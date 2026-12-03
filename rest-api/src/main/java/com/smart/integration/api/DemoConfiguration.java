package com.smart.integration.api;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.ChatMessage;
import com.smart.integration.ai.ChatRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.net.URI;

@Configuration(proxyBeanMethods = false)
@Profile("demo")
class DemoConfiguration {
    @Bean
    SmartIntegrationClient demoClient() {
        return new SmartIntegrationClient.Builder()
                .withAIProvider(DemoConfiguration::reply)
                // The custom-provider API requires a URI. The demo never opens a connection.
                .withAIEndpoint(URI.create("http://localhost"))
                .build();
    }

    private static String reply(ChatRequest request) {
        var messages = request.messages().stream()
                .filter(message -> "user".equals(message.role()))
                .map(ChatMessage::content)
                .toList();
        var reply = "رد تجريبي محلي. رسالتك: " + messages.getLast();
        if (messages.size() > 1) {
            reply += "\nرسالتك السابقة: " + messages.get(messages.size() - 2);
        }
        return reply;
    }
}
