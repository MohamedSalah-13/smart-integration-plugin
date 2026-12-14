package com.smart.integration.whatsapp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smart.integration.whatsapp.WhatsAppSender.SendResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A result tells an accepted message from one that was certainly not sent, and from one that may have been sent. */
class SendOutcomeTest {

    private static final String PHONE = "+201234567890";

    /** WaSender documents such bodies for errors, without saying whether any of them comes with HTTP 200. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "WASENDER | {\"success\":false,\"message\":\"Invalid API key\"} | Invalid API key",
            "WASENDER | {\"success\":false,\"message\":\"Validation failed\",\"errors\":{\"to\":[\"The to field is required.\"]}} | The to field is required.",
            "WASENDER | {\"success\":false,\"errors\":[],\"message\":\"Session is not connected\"} | Session is not connected",
            "GENERIC  | {\"success\":false,\"error\":\"no credit\"} | no credit",
            "GENERIC  | {\"success\":\"false\",\"error\":{\"code\":7}} | {\"code\":7}",
            "GENERIC  | {\"success\":false} | no reason given",
            "ULTRAMSG | {\"sent\":\"false\",\"message\":\"instance stopped\"} | instance stopped",
            "ULTRAMSG | {\"sent\":false} | no reason given"})
    void failureFlagInA200AnswerIsARejection(WhatsAppProvider provider, String body, String reason) throws Exception {
        SendResult result = sendTo(provider, 200, body);

        assertNotSent(result, body);
        assertEquals(200, result.statusCode());
        assertTrue(result.errorMessage().contains(reason), result.errorMessage());
        assertNull(result.messageId());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "WASENDER | {\"success\":null}",
            "WASENDER | {\"data\":{\"success\":false}}",
            "GENERIC  | {\"success\":\"queued\"}",
            "GENERIC  | {\"error\":\"not a failure flag\"}",
            "GENERIC  | accepted",
            "ULTRAMSG | {\"sent\":\"queued\"}",
            "ULTRAMSG | {}"})
    void answerWithoutARecognizedFlagStaysAccepted(WhatsAppProvider provider, String body) throws Exception {
        SendResult result = sendTo(provider, 200, body);

        assertTrue(result.success(), result.errorMessage());
        assertFalse(result.outcomeUnknown());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"error\":\"invalid token\"} | UltraMsg error: invalid token",
            "{\"error\":{\"code\":401,\"message\":\"invalid token\"}} | UltraMsg error: {\"code\":401,\"message\":\"invalid token\"}",
            "{\"error\":[{\"to\":\"is required\"},{\"body\":\"is too long\"}]} | UltraMsg error: [{\"to\":\"is required\"},{\"body\":\"is too long\"}]"})
    void ultraMsgErrorKeepsItsReasonInEveryForm(String body, String expected) throws Exception {
        SendResult result = sendTo(WhatsAppProvider.ULTRAMSG, 200, body);

        assertNotSent(result, body);
        assertEquals(expected, result.errorMessage());
    }

    /** These answers do not say what happened to the message, so a failure must not look safe to repeat. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "<html>temporary page</html>",
            "{\"sent\":\"true\",\"id\":7,\"error\":[\"webhook failed\"]}"})
    void unclearUltraMsgAnswerIsUnknown(String body) throws Exception {
        assertUnknown(sendTo(WhatsAppProvider.ULTRAMSG, 200, body), body);
    }

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void onlyA4xxStatusIsARejection(WhatsAppProvider provider) throws Exception {
        for (int status : new int[] {400, 401, 422, 429}) {
            assertNotSent(sendTo(provider, status, "{}"), "HTTP " + status);
        }
        for (int status : new int[] {302, 500, 502, 503, 504}) {
            SendResult result = sendTo(provider, status, "{\"success\":false}");
            assertUnknown(result, "HTTP " + status);
            assertEquals(status, result.statusCode());
        }
    }

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void requestThatTimesOutAfterItArrivedIsUnknown(WhatsAppProvider provider) throws Exception {
        var arrived = new CountDownLatch(1);
        var testOver = new CountDownLatch(1);
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            if (MockHttpServer.readBody(exchange).contains("hi")) arrived.countDown();
            await(testOver);
        })) {
            SendResult result = send(provider, mock.baseUrl());
            testOver.countDown();

            assertTrue(result.errorMessage().startsWith("HttpTimeoutException"), result.errorMessage());
            assertEquals(0, arrived.getCount(), "the provider had the whole message");
            assertUnknown(result, "timeout");
            assertEquals(-1, result.statusCode());
        }
    }

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void connectionLostBeforeTheAnswerIsUnknown(WhatsAppProvider provider) throws Exception {
        try (MockHttpServer mock = MockHttpServer.start(exchange -> {
            MockHttpServer.readBody(exchange);
            exchange.close(); // Closes the connection without an answer.
        })) {
            SendResult result = send(provider, mock.baseUrl());

            assertTrue(result.errorMessage().startsWith("IOException"), result.errorMessage());
            assertUnknown(result, "connection lost");
        }
    }

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void refusedConnectionIsCertainlyNotSent(WhatsAppProvider provider) throws Exception {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            freePort = socket.getLocalPort();
        }
        SendResult result = send(provider, "http://127.0.0.1:" + freePort + "/");

        assertTrue(result.errorMessage().startsWith("ConnectException"), result.errorMessage());
        assertNotSent(result, "refused connection");
        assertEquals(-1, result.statusCode());
    }

    /** The timeout here ends the send before there is a connection to carry the message. */
    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void timeoutWhileConnectingIsCertainlyNotSent(WhatsAppProvider provider) throws Exception {
        try (TlsServer server = new TlsServer(null)) {
            SendResult result = send(provider, server.url());

            assertTrue(result.errorMessage().startsWith("HttpConnectTimeoutException"), result.errorMessage());
            assertNotSent(result, "connect timeout");
        }
    }

    @ParameterizedTest
    @EnumSource(WhatsAppProvider.class)
    void failedTlsHandshakeIsCertainlyNotSent(WhatsAppProvider provider) throws Exception {
        byte[] handshakeFailure = {21, 3, 3, 0, 2, 2, 40};
        try (TlsServer server = new TlsServer(handshakeFailure)) {
            SendResult result = send(provider, server.url());

            assertTrue(result.errorMessage().startsWith("SSLHandshakeException"), result.errorMessage());
            assertNotSent(result, "TLS failure");
        }
    }

    /** A gateway written for 1.4.0 that only builds its payload. */
    @Test
    void customSenderGetsTheSameOutcomes() throws Exception {
        assertNotSent(sendTo(new CustomSender(), 200, "{\"success\":false}"), "failure flag");
        assertNotSent(sendTo(new CustomSender(), 400, "{}"), "HTTP 400");
        assertUnknown(sendTo(new CustomSender(), 500, "{}"), "HTTP 500");
        assertTrue(sendTo(new CustomSender(), 202, "{}").success());
    }

    @Test
    void customSenderKeepsItsOwnReadingOfTheResponse() throws Exception {
        var sender = new CustomSender() {
            @Override
            public SendResult mapResponse(HttpResponse<String> response) {
                return response.body().contains("queued") ? SendResult.ok(200) : SendResult.fail(200, "full");
            }
        };

        assertTrue(sendTo(sender, 200, "{\"success\":false,\"state\":\"queued\"}").success());
        assertNotSent(sendTo(sender, 200, "{}"), "the sender's own failure");
    }

    /** The message had arrived, whatever type the exception has. */
    @Test
    void customSenderThatCannotReadTheResponseIsUnknown() throws Exception {
        var sender = new CustomSender() {
            @Override
            public SendResult mapResponse(HttpResponse<String> response) {
                return SendResult.ok(Integer.parseInt(response.body()));
            }
        };

        assertUnknown(sendTo(sender, 200, "not a number"), "unreadable response");
    }

    @Test
    void resultsBuiltTheOldWayFollowTheirStatus() {
        assertFalse(SendResult.ok(200, "id").outcomeUnknown());
        assertNotSent(SendResult.fail(200, "the sender read a failure"), "HTTP 200");
        assertNotSent(new SendResult(false, 404, "not found"), "HTTP 404");
        assertUnknown(SendResult.fail(503, "down"), "HTTP 503");
        assertUnknown(SendResult.error("no answer"), "no status");
        assertUnknown(new SendResult(false, -1, "no answer", null), "no status");
        assertEquals(new SendResult(false, -1, "no answer"), SendResult.error("no answer"));
        assertThrows(IllegalArgumentException.class, () -> new SendResult(true, 200, null, "id", true));
    }

    private static void assertNotSent(SendResult result, String what) {
        assertFalse(result.success(), what);
        assertFalse(result.outcomeUnknown(), () -> what + " is certainly not sent: " + result);
    }

    private static void assertUnknown(SendResult result, String what) {
        assertFalse(result.success(), what);
        assertTrue(result.outcomeUnknown(), () -> what + " may have been sent: " + result);
    }

    private static SendResult send(WhatsAppProvider provider, String url) {
        return WhatsAppSenderFactory.create(provider, Duration.ofSeconds(1)).send(url, "token", PHONE, "hi");
    }

    private static SendResult sendTo(WhatsAppProvider provider, int status, String body) throws IOException {
        return sendTo(WhatsAppSenderFactory.create(provider), status, body);
    }

    private static SendResult sendTo(WhatsAppSender sender, int status, String body) throws IOException {
        try (MockHttpServer mock = MockHttpServer.start(exchange -> MockHttpServer.reply(exchange, status, body))) {
            return sender.send(mock.baseUrl(), "token", PHONE, "hi");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static class CustomSender extends AbstractJsonWhatsAppSender {
        @Override
        protected ObjectNode buildPayload(String phone, String message) {
            return JSON.createObjectNode().put("recipient", phone).put("notification", message);
        }
    }

    /** Accepts TLS connections and answers the handshake with the given bytes, or not at all. */
    private static final class TlsServer implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Socket> connections = new CopyOnWriteArrayList<>();

        TlsServer(byte[] answer) throws IOException {
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        Socket connection = listener.accept();
                        connections.add(connection);
                        if (answer == null) continue;
                        connection.getInputStream().read(); // Wait for the client to start the handshake.
                        connection.getOutputStream().write(answer);
                        connection.getOutputStream().flush();
                    }
                } catch (IOException closed) {
                    // The test is over.
                }
            });
        }

        String url() {
            return "https://127.0.0.1:" + listener.getLocalPort() + "/";
        }

        @Override
        public void close() throws IOException {
            listener.close();
            for (Socket connection : connections) connection.close();
        }
    }
}
