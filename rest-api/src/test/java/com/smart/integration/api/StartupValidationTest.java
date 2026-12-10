package com.smart.integration.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
