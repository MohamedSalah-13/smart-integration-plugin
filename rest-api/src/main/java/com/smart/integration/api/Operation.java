package com.smart.integration.api;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;

/** What integration.api.permissions can grant an application. */
enum Operation {
    /** POST /api/v1/ai/chat */
    CHAT,
    /** POST /api/v1/whatsapp/messages and /api/v1/whatsapp/templates */
    WHATSAPP;

    /** The name used in integration.api.permissions and in audit lines. */
    String configName() {
        return name().toLowerCase(Locale.ROOT);
    }

    static Optional<Operation> fromConfigName(String name) {
        return Arrays.stream(values()).filter(operation -> operation.configName().equals(name)).findFirst();
    }

    static String configNames() {
        return Arrays.stream(values()).map(Operation::configName).collect(Collectors.joining(", "));
    }
}
