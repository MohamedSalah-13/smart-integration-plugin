package com.smart.integration.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smart.integration.ai.AIProvider;
import com.smart.integration.boot.SmartIntegrationAutoConfiguration;
import com.smart.integration.boot.SmartIntegrationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.core.env.StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;

class StartupValidationTest {
    private static final String KEY = "orders-startup-secret";

    @Test
    void acceptsPermissionsAsCommaSeparatedOrIndexedLists() {
        assertThatCode(() -> new ApplicationAuthentication(keys()
                .withProperty("integration.api.permissions.orders", "chat, whatsapp")
                .withProperty("integration.api.permissions.support[0]", "whatsapp")))
                .doesNotThrowAnyException();
    }

    @Test
    void unknownOperationNamesTheSettingAndTheValidOperations() {
        for (String operations : new String[]{"chat,send", "Chat", "chat,,whatsapp", KEY}) {
            assertThatThrownBy(() -> new ApplicationAuthentication(keys()
                    .withProperty("integration.api.permissions.orders", operations)))
                    .as(operations)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("integration.api.permissions.orders lists an unknown operation. Valid operations: chat, whatsapp");
        }
    }

    @Test
    void permissionsForAnApplicationWithoutAKeyAreRefused() {
        assertThatThrownBy(() -> new ApplicationAuthentication(keys()
                .withProperty("integration.api.permissions.billing", "chat")))
                .hasMessage("integration.api.permissions.billing is set, but integration.api.keys has no key for that application");
    }

    @Test
    void emptyPermissionListIsRefusedInsteadOfPermittingEverything() {
        // An empty YAML list (orders: []) reaches Spring as an empty value, like this one.
        assertThatThrownBy(() -> new ApplicationAuthentication(keys()
                .withProperty("integration.api.permissions.orders", "")))
                .hasMessage("integration.api.permissions.orders lists no operations. "
                        + "List at least one of chat, whatsapp, or remove the setting to permit them all")
                .hasMessageNotContaining(KEY);
    }

    @Test
    void invalidPermissionsFailApplicationStartup() {
        assertThatThrownBy(() -> start("integration.api.keys.orders=" + KEY, "integration.api.permissions.orders=send"))
                .rootCause()
                .hasMessageStartingWith("integration.api.permissions.orders lists an unknown operation")
                .hasMessageNotContaining(KEY);
    }

    @Test
    void maxRequestBytesMustBePositive() {
        for (String value : new String[]{"0", "-1"}) {
            var environment = new MockEnvironment().withProperty("integration.api.max-request-bytes", value);
            assertThatThrownBy(() -> new RequestSizeLimit().requestSizeFilter(environment, new ObjectMapper()))
                    .as(value)
                    .hasMessage("integration.api.max-request-bytes must be at least 1");
        }
        assertThatThrownBy(() -> start("integration.api.max-request-bytes=0"))
                .rootCause()
                .hasMessage("integration.api.max-request-bytes must be at least 1");
    }

    /** Spring ignores a misspelled variable, so the launcher and the README may use only names that bind. */
    @Test
    void documentedAiEnvironmentVariablesReachTheStarter() throws IOException {
        Map<String, Object> variables = Map.of(
                "SMART_INTEGRATION_AI_PROVIDER", "openai",
                "SMART_INTEGRATION_AI_API_KEY", KEY,
                "SMART_INTEGRATION_AI_MODEL", "some-model",
                "SMART_INTEGRATION_AI_MAX_TOKENS", "321",
                "SMART_INTEGRATION_AI_RETRIES", "2",
                "SMART_INTEGRATION_AI_SYSTEM_PROMPT", "Reply in Arabic.");
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(SmartIntegrationAutoConfiguration.class))
                .withInitializer(context -> context.getEnvironment().getPropertySources().replace(
                        SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new SystemEnvironmentPropertySource(SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables)))
                .run(context -> assertThat(context.getBean(SmartIntegrationProperties.class).ai()).isEqualTo(
                        new SmartIntegrationProperties.Ai(AIProvider.OPENAI, KEY, null, null, "some-model",
                                "Reply in Arabic.", 321, 2)));

        for (String file : new String[]{"run-cloud.ps1", "README.md"}) {
            // Maven runs the tests in the module folder, which holds both files.
            var names = Pattern.compile("SMART_?INTEGRATION_[A-Z_]+").matcher(Files.readString(Path.of(file))).results()
                    .map(MatchResult::group).toList();
            assertThat(names).as(file).isNotEmpty().isSubsetOf(variables.keySet());
        }
    }

    private static MockEnvironment keys() {
        return new MockEnvironment()
                .withProperty("integration.api.keys.orders", KEY)
                .withProperty("integration.api.keys.support", "support-startup-secret");
    }

    private static void start(String... properties) {
        new SpringApplicationBuilder(IntegrationApiApplication.class)
                .properties("server.port=0")
                .properties(properties)
                .run()
                .close();
    }
}
