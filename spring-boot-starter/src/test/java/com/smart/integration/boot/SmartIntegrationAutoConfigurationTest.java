package com.smart.integration.boot;

import com.smart.integration.SmartIntegrationClient;
import com.smart.integration.ai.AIProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.configurationmetadata.ConfigurationMetadataRepositoryJsonBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SmartIntegrationAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SmartIntegrationAutoConfiguration.class));

    @EnableAutoConfiguration
    static class Application {
    }

    @Test
    void applicationsFindTheAutoConfigurationOnTheClasspath() {
        new ApplicationContextRunner().withUserConfiguration(Application.class)
                .withPropertyValues("smart-integration.ai.provider=local")
                .run(context -> assertThat(context).hasSingleBean(SmartIntegrationClient.class));
    }

    @Test
    void configurationMetadataListsEverySetting() throws Exception {
        var metadata = ConfigurationMetadataRepositoryJsonBuilder.create();
        for (var file : Collections.list(
                getClass().getClassLoader().getResources("META-INF/spring-configuration-metadata.json"))) {
            try (var json = file.openStream()) {
                metadata.withJsonResource(json);
            }
        }
        assertThat(metadata.build().getAllProperties().keySet().stream().filter(name -> name.startsWith("smart-integration.")))
                .containsExactlyInAnyOrder(
                        "smart-integration.ai.provider", "smart-integration.ai.api-key", "smart-integration.ai.endpoint",
                        "smart-integration.ai.timeout", "smart-integration.ai.model", "smart-integration.ai.system-prompt",
                        "smart-integration.ai.max-tokens", "smart-integration.ai.retries",
                        "smart-integration.whatsapp.provider", "smart-integration.whatsapp.endpoint",
                        "smart-integration.whatsapp.token", "smart-integration.whatsapp.timeout");
    }

    @Test
    void localAiRequiresNoKeyAndWhatsAppIsOptional() {
        runner.withPropertyValues("smart-integration.ai.provider=local").run(context -> {
            assertThat(context).hasSingleBean(SmartIntegrationClient.class);
            var client = context.getBean(SmartIntegrationClient.class);
            assertThatThrownBy(() -> client.sendWhatsAppMessage("123", "hello"))
                    .isInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    void retriesSendAMessageAgainAfterARetryableFailure() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            boolean fail = requests.incrementAndGet() % 2 == 1;
            byte[] response = (fail ? "{}" : "{\"message\":{\"content\":\"ok\"}}").getBytes(StandardCharsets.UTF_8);
            if (fail) exchange.getResponseHeaders().add("Retry-After", "0");
            exchange.sendResponseHeaders(fail ? 503 : 200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "smart-integration.ai.endpoint=http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat";
            runner.withPropertyValues("smart-integration.ai.provider=local", endpoint, "smart-integration.ai.retries=1")
                    .run(context -> assertThat(context.getBean(SmartIntegrationClient.class).askAI("hi")).isEqualTo("ok"));
            assertThat(requests.get()).isEqualTo(2);

            runner.withPropertyValues("smart-integration.ai.provider=local", endpoint).run(context ->
                    assertThatThrownBy(() -> context.getBean(SmartIntegrationClient.class).askAI("hi"))
                            .hasMessageContaining("HTTP 503"));
            assertThat(requests.get()).isEqualTo(3);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void closingTheContextClosesTheClient() {
        var client = new AtomicReference<SmartIntegrationClient>();
        runner.withPropertyValues("smart-integration.ai.provider=local")
                .run(context -> client.set(context.getBean(SmartIntegrationClient.class)));

        assertThatThrownBy(() -> client.get().askAI("hi"))
                .isInstanceOf(IllegalStateException.class).hasMessage("SmartIntegrationClient is closed");
    }

    @Test
    void applicationClientTakesPrecedence() {
        var custom = new SmartIntegrationClient.Builder().build();
        runner.withBean(SmartIntegrationClient.class, () -> custom)
                .withPropertyValues("smart-integration.ai.provider=openai").run(context -> {
                    assertThat(context).hasSingleBean(SmartIntegrationClient.class);
                    assertThat(context.getBean(SmartIntegrationClient.class)).isSameAs(custom);
                });
    }

    @Test
    void bindsMaxTokensWithTheOtherAiSettings() {
        runner.withPropertyValues("smart-integration.ai.provider=local", "smart-integration.ai.model=m",
                "smart-integration.ai.timeout=5s", "smart-integration.ai.max-tokens=2048",
                "smart-integration.ai.retries=2").run(context ->
                assertThat(context.getBean(SmartIntegrationProperties.class).ai()).isEqualTo(
                        new SmartIntegrationProperties.Ai(AIProvider.LOCAL, null, null, Duration.ofSeconds(5), "m", null,
                                2048, 2)));
        runner.withPropertyValues("smart-integration.ai.provider=local", "smart-integration.ai.model=m").run(context ->
                assertThat(context.getBean(SmartIntegrationProperties.class).ai()).isEqualTo(
                        new SmartIntegrationProperties.Ai(AIProvider.LOCAL, null, null, null, "m", null)));
    }

    @Test
    void maxTokensReachesTheProviderRequest() throws Exception {
        var body = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"message\":{\"content\":\"ok\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            String endpoint = "smart-integration.ai.endpoint=http://127.0.0.1:" + server.getAddress().getPort() + "/api/chat";
            runner.withPropertyValues("smart-integration.ai.provider=local", endpoint, "smart-integration.ai.max-tokens=321")
                    .run(context -> {
                        assertThat(context.getBean(SmartIntegrationClient.class).askAI("hi")).isEqualTo("ok");
                        assertThat(body.get()).contains("\"options\":{\"num_predict\":321}");
                    });
            runner.withPropertyValues("smart-integration.ai.provider=local", endpoint).run(context -> {
                assertThat(context.getBean(SmartIntegrationClient.class).askAI("hi")).isEqualTo("ok");
                assertThat(body.get()).doesNotContain("options");
            });
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @CsvSource({
            "ai.provider=openai, ai.api-key",
            "ai.endpoint=relative/path, ai.provider",
            "ai.provider=local|ai.endpoint=relative/path, ai.endpoint",
            "ai.provider=local|ai.timeout=0s, ai.timeout",
            "ai.provider=local|ai.max-tokens=0, ai.max-tokens",
            "ai.provider=local|ai.max-tokens=-1, ai.max-tokens",
            "ai.provider=local|ai.retries=-1, ai.retries",
            "ai.provider=local|ai.retries=6, ai.retries",
            "ai.provider=local|ai.max-tokens=many, ai.max-tokens",
            "whatsapp.provider=generic, whatsapp.endpoint",
            "whatsapp.provider=generic|whatsapp.endpoint=https://example.test/send, whatsapp.token",
            "whatsapp.provider=generic|whatsapp.endpoint=https://example.test/send|whatsapp.token=test|whatsapp.timeout=-1s, whatsapp.timeout"
    })
    void rejectsIncompleteOrInvalidConfiguration(String settings, String field) {
        String[] properties = java.util.Arrays.stream(settings.split("\\|"))
                .map(setting -> "smart-integration." + setting).toArray(String[]::new);
        runner.withPropertyValues(properties).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("smart-integration." + field);
        });
    }
}
