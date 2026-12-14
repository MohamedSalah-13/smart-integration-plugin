package com.smart.integration.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/** Sends raw HTTP/1.1 where the framing matters, so each test controls Content-Length and chunking exactly. */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "integration.api.keys.orders=orders-size-key",
        "integration.api.max-request-bytes=" + RequestSizeHttpTest.LIMIT})
class RequestSizeHttpTest {
    static final int LIMIT = 1000;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger chats = new AtomicInteger();
    private static final AtomicReference<String> lastMessage = new AtomicReference<>();
    private static HttpServer gateway;
    @Autowired TestRestTemplate http;
    @LocalServerPort int port;

    @DynamicPropertySource
    static void provider(DynamicPropertyRegistry properties) throws IOException {
        gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/chat", exchange -> {
            chats.incrementAndGet();
            var messages = JSON.readTree(exchange.getRequestBody()).path("messages");
            lastMessage.set(messages.get(messages.size() - 1).path("content").asText());
            byte[] body = "{\"message\":{\"content\":\"ok\"}}".getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        gateway.start();
        properties.add("smart-integration.ai.endpoint", () -> "http://127.0.0.1:" + gateway.getAddress().getPort() + "/chat");
    }

    @AfterAll
    static void stopGateway() {
        if (gateway != null) gateway.stop(0);
    }

    @Test
    void declaredLengthOverTheLimitIsRefusedWithoutReadingTheBody() throws IOException {
        int before = chats.get();
        // Declares one byte too many and sends none of them, so the answer cannot wait for the body.
        var response = exchange(head("Content-Length: " + (LIMIT + 1)));

        assertTooLarge(response);
        assertThat(chats.get()).isEqualTo(before);
    }

    @Test
    void chunkedBodyOverTheLimitIsRefusedWhileTheClientIsStillSending() throws IOException {
        int before = chats.get();
        byte[] body = chatBody(LIMIT + 1, "");
        // Two chunks one byte past the limit, and no final chunk: the client has not finished sending.
        var response = exchange(head("Transfer-Encoding: chunked"),
                chunk(Arrays.copyOfRange(body, 0, 600)), chunk(Arrays.copyOfRange(body, 600, body.length)));

        assertTooLarge(response);
        assertThat(chats.get()).isEqualTo(before);
    }

    @Test
    void percentEncodedPathIsLimitedLikeThePlainOne() throws IOException {
        String encoded = "/%61pi/v1/ai/chat";
        byte[] end = "0\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        int before = chats.get();

        var tooLarge = exchange(head(encoded, "Transfer-Encoding: chunked"), chunk(chatBody(LIMIT + 1, "")), end);
        assertThat(tooLarge.status()).isEqualTo(413);
        assertThat(chats.get()).isEqualTo(before);

        // The same path reaches the chat route, so the refusal above came from the limit, not from routing.
        var accepted = exchange(head(encoded, "Transfer-Encoding: chunked"), chunk(chatBody(LIMIT, "")), end);
        assertThat(accepted.status()).isEqualTo(200);
        assertThat(chats.get()).isEqualTo(before + 1);
    }

    @Test
    void chunkedBodyAtTheLimitReachesTheHandlerIntact() throws Exception {
        byte[] body = chatBody(LIMIT, "طلبك جاهز ");
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/ai/chat"))
                .header("Content-Type", "application/json")
                .header("X-API-Key", "orders-size-key")
                // An unknown length makes the client stream the body in chunks.
                .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body)))
                .build();
        try (var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(response.body()).path("reply").asText()).isEqualTo("ok");
        }
        assertThat(lastMessage.get()).isEqualTo(JSON.readTree(body).path("message").asText()).startsWith("طلبك جاهز a");
    }

    @Test
    void declaredLengthAtTheLimitIsAcceptedAndOneByteMoreIsNot() throws IOException {
        var atLimit = http.postForEntity("/api/v1/ai/chat", json(chatBody(LIMIT, "")), String.class);
        assertThat(atLimit.getStatusCode()).isEqualTo(HttpStatus.OK);

        var overLimit = http.postForEntity("/api/v1/ai/chat", json(chatBody(LIMIT + 1, "")), String.class);
        assertThat(overLimit.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(overLimit.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(JSON.readTree(overLimit.getBody())).isEqualTo(problem());
    }

    /** A chat request of exactly the given size in UTF-8, padded with 'a' after the message prefix. */
    private static byte[] chatBody(int bytes, String messagePrefix) {
        String template = "{\"sessionId\":\"size\",\"message\":\"" + messagePrefix + "%s\"}";
        int padding = bytes - template.formatted("").getBytes(StandardCharsets.UTF_8).length;
        byte[] body = template.formatted("a".repeat(padding)).getBytes(StandardCharsets.UTF_8);
        assertThat(body).hasSize(bytes);
        return body;
    }

    private static HttpEntity<String> json(byte[] body) {
        var headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key", "orders-size-key");
        return new HttpEntity<>(new String(body, StandardCharsets.UTF_8), headers);
    }

    private static JsonNode problem() throws IOException {
        return JSON.readTree("""
                {"type": "about:blank", "title": "Payload Too Large", "status": 413,
                 "detail": "The request body exceeds %d bytes.", "instance": "/api/v1/ai/chat"}""".formatted(LIMIT));
    }

    private static void assertTooLarge(RawResponse response) throws IOException {
        assertThat(response.status()).isEqualTo(413);
        assertThat(response.headers().get("content-type")).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(JSON.readTree(response.body())).isEqualTo(problem());
    }

    private static String head(String framing) {
        return head("/api/v1/ai/chat", framing);
    }

    private static String head(String path, String framing) {
        return "POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Type: application/json\r\n"
                + "X-API-Key: orders-size-key\r\n" + framing + "\r\n\r\n";
    }

    private static byte[] chunk(byte[] data) {
        var out = new ByteArrayOutputStream();
        out.writeBytes((Integer.toHexString(data.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(data);
        out.writeBytes("\r\n".getBytes(StandardCharsets.US_ASCII));
        return out.toByteArray();
    }

    /** Writes the request and reads the response without closing the request body first. */
    private RawResponse exchange(String head, byte[]... bodyParts) throws IOException {
        try (var socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            var out = socket.getOutputStream();
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            for (byte[] part : bodyParts) out.write(part);
            out.flush();
            return RawResponse.read(socket.getInputStream());
        }
    }

    private record RawResponse(int status, Map<String, String> headers, String body) {
        static RawResponse read(InputStream in) throws IOException {
            var head = new ByteArrayOutputStream();
            while (!head.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
                int next = in.read();
                if (next == -1) throw new EOFException("Connection closed before the response headers ended");
                head.write(next);
            }
            String[] lines = head.toString(StandardCharsets.US_ASCII).split("\r\n");
            var headers = new HashMap<String, String>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                headers.put(lines[i].substring(0, colon).trim().toLowerCase(), lines[i].substring(colon + 1).trim());
            }
            int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            return new RawResponse(Integer.parseInt(lines[0].split(" ")[1]), headers,
                    new String(in.readNBytes(length), StandardCharsets.UTF_8));
        }
    }
}
