package com.smart.integration.boot;

import com.smart.integration.SmartIntegrationClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SmartIntegrationAutoConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SmartIntegrationAutoConfiguration.class));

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
    void applicationClientTakesPrecedence() {
        var custom = new SmartIntegrationClient.Builder().build();
        runner.withBean(SmartIntegrationClient.class, () -> custom)
                .withPropertyValues("smart-integration.ai.provider=openai").run(context -> {
                    assertThat(context).hasSingleBean(SmartIntegrationClient.class);
                    assertThat(context.getBean(SmartIntegrationClient.class)).isSameAs(custom);
                });
    }

    @ParameterizedTest
    @CsvSource({
            "ai.provider=openai, ai.api-key",
            "ai.endpoint=relative/path, ai.provider",
            "ai.provider=local|ai.endpoint=relative/path, ai.endpoint",
            "ai.provider=local|ai.timeout=0s, ai.timeout",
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
