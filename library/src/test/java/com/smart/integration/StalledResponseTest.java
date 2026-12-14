package com.smart.integration;

import com.smart.integration.ai.AIProvider;
import com.smart.integration.ai.AIServiceException;
import com.smart.integration.whatsapp.WhatsAppProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A provider that sends its response headers and part of the body, then goes silent. The configured timeouts must
 * still end the call. Without them these calls never return, so the tests wait far longer than the timeout.
 */
class StalledResponseTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    private static final long NEVER_SECONDS = 20;

    @Test
    void aiReplyThatStopsMidBodyFailsLikeATimeoutAndLeavesHistoryUntouched() throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
             StallingServer server = new StallingServer(false)) {
            SmartIntegrationClient client = client(server, WhatsAppProvider.GENERIC);

            AIServiceException failure = aiFailure(threads.submit(() -> client.askAI("customer", "first")));

            assertEquals(AIServiceException.NO_STATUS, failure.statusCode());
            assertTrue(failure.isRetryable());
            assertInstanceOf(HttpTimeoutException.class, failure.getCause());
            assertTrue(server.cancelled.await(NEVER_SECONDS, TimeUnit.SECONDS), "the request must be cancelled");

            // The session is free again, and the failed question is not resent as history.
            assertEquals("ok", soon(threads.submit(() -> client.askAI("customer", "second"))));
            assertTrue(server.requests.getLast().contains("second"), server.requests.getLast());
            assertFalse(server.requests.getLast().contains("first"), server.requests.getLast());
        }
    }

    /** Providers reached over TLS usually speak HTTP/2, where the JDK reads the body through different code. */
    @Test
    void http2ReplyThatStopsMidBodyTimesOutAndLetsCloseReturn() throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
             StallingServer server = new StallingServer(true)) {
            SmartIntegrationClient client = client(server, WhatsAppProvider.GENERIC);

            AIServiceException failure = aiFailure(threads.submit(() -> client.askAI("customer", "hi")));

            assertInstanceOf(HttpTimeoutException.class, failure.getCause());
            assertTrue(server.cancelled.await(NEVER_SECONDS, TimeUnit.SECONDS), "the stream must be reset");
            soon(threads.submit(client::close));
        }
    }

    @ParameterizedTest
    @EnumSource(value = WhatsAppProvider.class, names = {"GENERIC", "ULTRAMSG"})
    void whatsAppResponseThatStopsMidBodyIsAFailedSend(WhatsAppProvider provider) throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
             StallingServer server = new StallingServer(false)) {
            SmartIntegrationClient client = client(server, provider);

            var result = soon(threads.submit(() -> client.sendWhatsAppMessage("+201234567890", "hi")));

            assertFalse(result.success());
            assertEquals(-1, result.statusCode());
            assertTrue(result.errorMessage().startsWith("HttpTimeoutException: "), result.errorMessage());
            assertTrue(result.outcomeUnknown(), "the provider had started to answer, so it had the message");
            assertTrue(server.cancelled.await(NEVER_SECONDS, TimeUnit.SECONDS), "the request must be cancelled");
        }
    }

    /** close() waits for requests in progress, so a stalled one must end for an application to stop. */
    @ParameterizedTest
    @ValueSource(strings = {"AI", "GENERIC", "ULTRAMSG"})
    void closeReturnsWhenTheStalledRequestTimesOut(String service) throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
             StallingServer server = new StallingServer(false)) {
            boolean ai = service.equals("AI");
            SmartIntegrationClient client = client(server, ai ? WhatsAppProvider.GENERIC : WhatsAppProvider.valueOf(service));
            Callable<?> call = ai ? () -> client.askAI("customer", "hi")
                    : () -> client.sendWhatsAppMessage("+201234567890", "hi");

            threads.submit(call);
            assertTrue(server.stalled.await(NEVER_SECONDS, TimeUnit.SECONDS));

            soon(threads.submit(client::close));
        }
    }

    private static SmartIntegrationClient client(StallingServer server, WhatsAppProvider provider) {
        return new SmartIntegrationClient.Builder()
                .withAI(AIProvider.LOCAL, null)
                .withAIEndpoint(URI.create(server.url()))
                .withAITimeout(TIMEOUT)
                .withWhatsApp(provider, server.url(), "token")
                .withWhatsAppTimeout(TIMEOUT)
                .build();
    }

    private static <T> T soon(Future<T> call) throws Exception {
        return call.get(NEVER_SECONDS, TimeUnit.SECONDS);
    }

    private static AIServiceException aiFailure(Future<String> call) {
        return assertInstanceOf(AIServiceException.class,
                assertThrows(ExecutionException.class, () -> soon(call)).getCause());
    }

    /** Answers its first request with headers and part of a body, then stays silent. Later requests get a whole reply. */
    private static final class StallingServer implements AutoCloseable {
        private static final String REPLY = "{\"message\":{\"content\":\"ok\"}}";
        private static final int RST_STREAM = 3;

        /** Counted down once the partial response is on its way. */
        final CountDownLatch stalled = new CountDownLatch(1);
        /** Counted down when the client gives up: it closes the HTTP/1.1 connection or resets the HTTP/2 stream. */
        final CountDownLatch cancelled = new CountDownLatch(1);
        final List<String> requests = new CopyOnWriteArrayList<>();

        private final List<Socket> connections = new CopyOnWriteArrayList<>();
        private final ServerSocket listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final boolean http2;

        StallingServer(boolean http2) throws IOException {
            this.http2 = http2;
            Thread.ofVirtual().start(() -> {
                try {
                    while (true) {
                        Socket connection = listener.accept();
                        connections.add(connection);
                        Thread.ofVirtual().start(() -> serve(connection));
                    }
                } catch (IOException closed) {
                    // The test is over.
                }
            });
        }

        String url() {
            return "http://127.0.0.1:" + listener.getLocalPort() + "/";
        }

        private void serve(Socket connection) {
            try (connection) {
                var in = new DataInputStream(connection.getInputStream());
                OutputStream out = connection.getOutputStream();
                requests.add(readRequest(in));
                if (requests.size() > 1) {
                    out.write(("HTTP/1.1 200 OK\r\nContent-Length: " + REPLY.length() + "\r\n\r\n" + REPLY).getBytes(ISO_8859_1));
                    out.flush();
                    return;
                }
                if (http2) {
                    out.write("HTTP/1.1 101 Switching Protocols\r\nConnection: Upgrade\r\nUpgrade: h2c\r\n\r\n".getBytes(ISO_8859_1));
                    out.write(HexFormat.of().parseHex("000000" + "04" + "00" + "00000000"                // SETTINGS
                            + "000001" + "01" + "04" + "00000001" + "88"                                 // HEADERS, :status 200
                            + "000005" + "00" + "00" + "00000001" + "7b226d6573"));                      // DATA, not the last
                } else {
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n{\"mes".getBytes(ISO_8859_1));
                }
                out.flush();
                stalled.countDown();
                awaitCancel(in);
                cancelled.countDown();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** Reads a request with its body. The client sends a Content-Length, also when it asks for HTTP/2. */
        private static String readRequest(DataInputStream in) throws IOException {
            var head = new ByteArrayOutputStream();
            while (!head.toString(ISO_8859_1).endsWith("\r\n\r\n")) head.write(in.readUnsignedByte());
            String headers = head.toString(ISO_8859_1);
            int length = headers.lines().filter(line -> line.toLowerCase().startsWith("content-length:"))
                    .mapToInt(line -> Integer.parseInt(line.substring(line.indexOf(':') + 1).strip())).findFirst().orElse(0);
            return headers + new String(in.readNBytes(length), ISO_8859_1);
        }

        private void awaitCancel(DataInputStream in) throws IOException {
            if (!http2) {
                try {
                    while (in.read() != -1) ;
                } catch (IOException reset) {
                    // The client closed the connection with our bytes unread.
                }
                return;
            }
            in.skipNBytes("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".length());
            int type;
            do {
                int length = in.readUnsignedByte() << 16 | in.readUnsignedShort();
                type = in.readUnsignedByte();
                in.skipNBytes(1 + 4 + length); // Flags, stream, payload.
            } while (type != RST_STREAM);
        }

        @Override
        public void close() throws IOException {
            listener.close();
            for (Socket connection : connections) connection.close();
        }
    }
}
