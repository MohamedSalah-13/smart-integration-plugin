package com.smart.integration.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "integration.api.keys.orders=test-default-key")
class DefaultConfigurationTest {
    @Autowired TestRestTemplate http;

    @Test
    void demoPageIsUnavailableWithoutDemoProfile() {
        for (String path : new String[]{"/demo", "/demo/chat.html"}) {
            assertThat(http.getForEntity(path, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void whatsappPreviewIsUnavailableWithoutDemoProfile() {
        var response = http.postForEntity("/demo/whatsapp/preview",
                Map.of("orderId", "A-17", "phone", "+201000000000"), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void whatsappWithoutAConfiguredProviderReturnsUnavailable() {
        var headers = new org.springframework.http.HttpHeaders();
        headers.set("X-API-Key", "test-default-key");
        var response = http.postForEntity("/api/v1/whatsapp/messages",
                new org.springframework.http.HttpEntity<>(Map.of("phone", "+201000000000", "message", "hello"), headers), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).contains("Service is not configured");
    }
}
