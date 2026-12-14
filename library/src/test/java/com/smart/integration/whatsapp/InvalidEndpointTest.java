package com.smart.integration.whatsapp;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Senders used without the Builder report a bad URL or token as a failed send, like any other failure. */
class InvalidEndpointTest {

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void aUrlNoSenderCanCallIsAFailedSend(WhatsAppProvider provider) {
        WhatsAppSender sender = WhatsAppSenderFactory.create(provider);
        for (String apiUrl : new String[] {"https://bad host/send?token=SECRET", "ftp://example.com/send", "send"}) {
            WhatsAppSender.SendResult result = sender.send(apiUrl, "token", "+201234567890", "hi");

            assertFalse(result.success(), apiUrl);
            assertFalse(result.outcomeUnknown(), "nothing was sent to " + apiUrl);
            assertEquals(-1, result.statusCode(), apiUrl);
            assertTrue(result.errorMessage().startsWith("IllegalArgumentException: invalid API URL"), result.errorMessage());
            assertFalse(result.errorMessage().contains("SECRET"), result.errorMessage());
        }
    }

    @ParameterizedTest
    @EnumSource(value = WhatsAppProvider.class, names = "ULTRAMSG", mode = EnumSource.Mode.EXCLUDE)
    void aTokenThatCannotBeAHeaderIsAFailedSendThatDoesNotRepeatIt(WhatsAppProvider provider) {
        WhatsAppSender.SendResult result = WhatsAppSenderFactory.create(provider)
                .send("https://example.test/send", "SECRET\nX", "+201234567890", "hi");

        assertFalse(result.success());
        assertFalse(result.outcomeUnknown());
        assertEquals("IllegalArgumentException: invalid API URL or token", result.errorMessage());
    }
}
