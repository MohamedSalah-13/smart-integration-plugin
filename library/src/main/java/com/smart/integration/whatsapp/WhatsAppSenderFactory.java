package com.smart.integration.whatsapp;

import java.time.Duration;

public final class WhatsAppSenderFactory {

    private WhatsAppSenderFactory() {}

    public static WhatsAppSender create(WhatsAppProvider provider) {
        return create(provider, Duration.ofSeconds(provider == WhatsAppProvider.ULTRAMSG ? 20 : 15));
    }

    public static WhatsAppSender create(WhatsAppProvider provider, Duration timeout) {
        if (provider == null) return new GenericSender(timeout);
        return switch (provider) {
            case ULTRAMSG  -> new UltraMsgSender(timeout);
            case META_CLOUD -> new MetaCloudSender(timeout);
            case WASENDER  -> new WaSenderSender(timeout);
            case GENERIC   -> new GenericSender(timeout);
        };
    }
}