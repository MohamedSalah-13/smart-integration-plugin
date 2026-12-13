package com.smart.integration.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** WhatsApp is not configured here, so a request that passes authentication and the limit returns 503. */
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "integration.api.requests-per-minute=2",
        "integration.api.keys.orders=orders-limit-key",
        "integration.api.keys.support=support-limit-key",
        "integration.api.keys.reports=reports-limit-key",
        "integration.api.permissions.reports=chat"})
@ExtendWith(OutputCaptureExtension.class)
class RateLimitHttpTest {
    @Autowired TestRestTemplate http;

    @Test
    void eachApplicationHasItsOwnAllowanceAndUnknownKeysDoNotSpendIt(CapturedOutput output) {
        for (int i = 0; i < 5; i++) {
            assertThat(send("unknown-limit-key").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(send("orders-limit-key").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(send("orders-limit-key").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        for (int i = 0; i < 2; i++) {
            var limited = send("orders-limit-key");
            assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(Integer.parseInt(limited.getHeaders().getFirst("Retry-After"))).isBetween(1, 60);
        }
        assertThat(send("support-limit-key").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(output.getOut()).containsOnlyOnce("rate-limited app=orders")
                .doesNotContain("rate-limited app=support", "limit-key");
    }

    @Test
    void refusedOperationsCountAgainstTheAllowance(CapturedOutput output) {
        assertThat(send("reports-limit-key").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(send("reports-limit-key").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(send("reports-limit-key").getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        assertThat(output.getOut().split("forbidden app=reports operation=whatsapp", -1)).hasSize(2 + 1);
        assertThat(output.getOut()).containsOnlyOnce("rate-limited app=reports");
    }

    private ResponseEntity<String> send(String key) {
        var headers = new HttpHeaders();
        headers.set("X-API-Key", key);
        var body = Map.of("phone", "+201000000000", "message", "hello");
        return http.postForEntity("/api/v1/whatsapp/messages", new HttpEntity<>(body, headers), String.class);
    }
}
