package com.smart.integration.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@ActiveProfiles("demo")
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DemoChatTest {
    @Autowired TestRestTemplate http;
    @Autowired Optional<ApplicationChatClients> applicationClients;

    @Test
    void servesArabicChatPage() {
        var page = http.getForEntity("/demo", String.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getBody()).contains("lang=\"ar\"", "dir=\"rtl\"", "محادثة جديدة", "/api/v1/ai/chat");
        assertThat(page.getBody()).contains("معاينة إشعار الاستلام", "/demo/whatsapp/preview")
                .doesNotContain("/api/v1/whatsapp/messages");
    }

    @Test
    void previewsOrderNoticeWithoutAWhatsAppAccount() {
        var response = http.postForEntity("/demo/whatsapp/preview",
                Map.of("orderId", " A-17 ", "phone", "+201000000000"), DemoPageController.WhatsAppPreview.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(new DemoPageController.WhatsAppPreview(
                "+201000000000", "طلبك رقم A-17 جاهز للاستلام.", true));
    }

    @Test
    void rejectsInvalidPreviewData() {
        for (var invalid : java.util.List.of(Map.of("orderId", " ", "phone", "+201000000000"),
                Map.of("orderId", "A-17", "phone", "invalid"))) {
            assertThat(http.postForEntity("/demo/whatsapp/preview", invalid, String.class).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void recallsOnlyThePreviousMessageFromTheSameSession() {
        assertThat(chat("order", "مرحبا")).isEqualTo("رد تجريبي محلي. رسالتك: مرحبا");
        assertThat(chat("another", "Hello")).isEqualTo("رد تجريبي محلي. رسالتك: Hello");
        assertThat(chat("order", "متابعة")).isEqualTo("رد تجريبي محلي. رسالتك: متابعة\nرسالتك السابقة: مرحبا");
    }

    @Test
    void demoUsesItsOwnClientAndTheBodyLimit() {
        assertThat(applicationClients).isEmpty();

        var oversized = http.postForEntity("/api/v1/ai/chat", Map.of("sessionId", "large",
                "message", "a".repeat(RequestSizeLimit.DEFAULT_MAX_REQUEST_BYTES)), String.class);
        assertThat(oversized.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);
        assertThat(chat("large", "Hello")).isEqualTo("رد تجريبي محلي. رسالتك: Hello");
    }

    private String chat(String session, String message) {
        var response = http.postForEntity("/api/v1/ai/chat", Map.of("sessionId", session, "message", message),
                IntegrationController.ChatReply.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody().reply();
    }
}
