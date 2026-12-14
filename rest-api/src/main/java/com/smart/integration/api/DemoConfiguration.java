package com.smart.integration.api;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.ChatMessage;
import com.smart.integration.ai.ChatRequest;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;

@Configuration(proxyBeanMethods = false)
@Profile("demo")
class DemoConfiguration {
    @Bean
    @ConditionalOnProperty(name = "demo.open-browser", havingValue = "true")
    ApplicationListener<ApplicationReadyEvent> openDemoPage(ServletWebServerApplicationContext context) {
        return event -> {
            URI page = URI.create("http://127.0.0.1:" + context.getWebServer().getPort() + "/demo");
            var log = LoggerFactory.getLogger(DemoConfiguration.class);
            log.info("Demo URL: {}", page);
            try {
                Desktop.getDesktop().browse(page);
            } catch (IOException | UnsupportedOperationException | SecurityException ex) {
                log.warn("Open the demo URL manually in your browser.");
            }
        };
    }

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
