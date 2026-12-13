package com.smart.integration.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.boot.SmartIntegrationProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.type;

/** The clients that answer chat follow the smart-integration.ai settings, as the starter's own client does. */
class ApplicationChatClientsTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private record Request(String authorization, JsonNode body) {}

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    /** How many requests the gateway refuses with HTTP 503 before it answers. */
    private volatile int failures;
    /** The gateway answers once this opens. */
    private volatile CountDownLatch answer = new CountDownLatch(0);
    private HttpServer gateway;

    @BeforeEach
    void startGateway() throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/chat", exchange -> {
            try (exchange) {
                requests.add(new Request(exchange.getRequestHeaders().getFirst("Authorization"),
                        JSON.readTree(exchange.getRequestBody())));
                boolean fail = requests.size() <= failures;
                answer.await(20, TimeUnit.SECONDS);
                if (fail) exchange.getResponseHeaders().add("Retry-After", "0");
                // Carries the reply where both OpenAI and Ollama put it.
                byte[] body = (fail ? "{}" : "{\"message\":{\"content\":\"ok\"},\"choices\":[{\"message\":{\"content\":\"ok\"}}]}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(fail ? 503 : 200, body.length);
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        gateway.start();
    }

    @AfterEach
    void stopGateway() {
        answer.countDown();
        gateway.stop(0);
    }

    @Test
    void everyApplicationsRequestsCarryTheConfiguredSettings() throws Exception {
        failures = 2;
        try (var service = start("provider=openai", "api-key=settings-test-key", "model=settings-model",
                "system-prompt=Settings prompt.", "max-tokens=321", "retries=2")) {
            var clients = service.getBean(ApplicationChatClients.class);

            assertThat(clients.forApplication("orders").askAI("s", "hi")).isEqualTo("ok");
            assertThat(requests).as("the message and two retries").hasSize(3);
            assertThat(clients.forApplication("support").askAI("s", "hi")).isEqualTo("ok");

            assertThat(requests).hasSize(4).allSatisfy(request -> {
                assertThat(request.authorization()).isEqualTo("Bearer settings-test-key");
                assertThat(request.body().path("model").asText()).isEqualTo("settings-model");
                assertThat(request.body().at("/messages/0/content").asText()).isEqualTo("Settings prompt.");
                assertThat(request.body().path("max_completion_tokens").asInt()).isEqualTo(321);
            });
        }
    }

    @Test
    void theConfiguredTimeoutEndsASlowRequest() {
        answer = new CountDownLatch(1);
        try (var service = start("timeout=300ms")) {
            var client = service.getBean(ApplicationChatClients.class).forApplication("orders");

            assertThatThrownBy(() -> client.askAI("s", "hi"))
                    .asInstanceOf(type(AIServiceException.class))
                    .extracting(AIServiceException::statusCode).isEqualTo(AIServiceException.NO_STATUS);
            answer.countDown();
        }
    }

    @Test
    void withoutTheSettingsAMessageIsSentOnceWithTheProvidersOwnLimit() {
        failures = 1;
        try (var service = start()) {
            var client = service.getBean(ApplicationChatClients.class).forApplication("orders");

            assertThatThrownBy(() -> client.askAI("s", "hi"))
                    .asInstanceOf(type(AIServiceException.class))
                    .extracting(AIServiceException::statusCode).isEqualTo(503);
            assertThat(requests).singleElement()
                    .satisfies(request -> assertThat(request.body().has("options")).isFalse());
        }
    }

    /** A setting the starter gains is ignored for chat until ApplicationChatClients copies it. */
    @Test
    void theTestsAboveCoverEveryAiSettingOfTheStarter() {
        assertThat(Arrays.stream(SmartIntegrationProperties.Ai.class.getRecordComponents()).map(RecordComponent::getName))
                .as("AI settings of the starter. Copy a new one in ApplicationChatClients.create(), test it above, "
                        + "then list it here")
                .containsExactlyInAnyOrder("provider", "apiKey", "endpoint", "timeout", "model", "systemPrompt",
                        "maxTokens", "retries");
    }

    /** Starts the service with these smart-integration.ai settings, as arguments so they override application.yml. */
    private ConfigurableApplicationContext start(String... aiSettings) {
        var arguments = Stream.concat(
                Stream.of("--server.port=0", "--integration.api.keys.orders=orders-clients-key",
                        "--integration.api.keys.support=support-clients-key",
                        "--smart-integration.ai.endpoint=http://127.0.0.1:" + gateway.getAddress().getPort() + "/chat"),
                Arrays.stream(aiSettings).map(setting -> "--smart-integration.ai." + setting));
        return new SpringApplicationBuilder(IntegrationApiApplication.class).run(arguments.toArray(String[]::new));
    }
}
