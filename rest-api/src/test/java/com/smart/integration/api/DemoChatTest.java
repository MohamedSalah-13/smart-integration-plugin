package com.smart.integration.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("demo")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DemoChatTest {
    @Autowired TestRestTemplate http;

    @Test
    void servesArabicChatPage() {
        var page = http.getForEntity("/demo", String.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("lang=\"ar\"", "dir=\"rtl\"", "محادثة جديدة", "/api/v1/ai/chat");
    }

    @Test
    void recallsOnlyThePreviousMessageFromTheSameSession() {
        assertThat(chat("order", "مرحبا")).isEqualTo("رد تجريبي محلي. رسالتك: مرحبا");
        assertThat(chat("another", "Hello")).isEqualTo("رد تجريبي محلي. رسالتك: Hello");
        assertThat(chat("order", "متابعة")).isEqualTo("رد تجريبي محلي. رسالتك: متابعة\nرسالتك السابقة: مرحبا");
    }

    private String chat(String session, String message) {
        var response = http.postForEntity("/api/v1/ai/chat", Map.of("sessionId", session, "message", message),
                IntegrationController.ChatReply.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().reply();
    }
}
