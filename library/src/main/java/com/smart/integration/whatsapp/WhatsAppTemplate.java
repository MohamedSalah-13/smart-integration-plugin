package com.smart.integration.whatsapp;

import java.util.List;

/**
 * A message template the WhatsApp provider has already approved, with the values for its body placeholders.
 * Values fill {{1}}, {{2}}, and so on in the order given. Leave {@code bodyParameters} empty for a template
 * without placeholders.
 *
 * @param name           the template name as registered with the provider, such as {@code order_ready}
 * @param languageCode   the registered language of the template, such as {@code ar} or {@code en_US}
 * @param bodyParameters text values for the body placeholders, in placeholder order
 */
public record WhatsAppTemplate(String name, String languageCode, List<String> bodyParameters) {
    public WhatsAppTemplate {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("template name is required");
        if (languageCode == null || languageCode.isBlank()) {
            throw new IllegalArgumentException("template languageCode is required");
        }
        bodyParameters = List.copyOf(bodyParameters);
    }

    public static WhatsAppTemplate of(String name, String languageCode, String... bodyParameters) {
        return new WhatsAppTemplate(name, languageCode, List.of(bodyParameters));
    }
}
