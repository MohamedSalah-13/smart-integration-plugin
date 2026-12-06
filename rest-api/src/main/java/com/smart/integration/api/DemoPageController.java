package com.smart.integration.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Profile("demo")
@RestController
class DemoPageController {
    @GetMapping(value = "/demo", produces = "text/html;charset=UTF-8")
    ClassPathResource page() {
        return new ClassPathResource("demo/chat.html");
    }

    record OrderNotice(@NotBlank @Size(max = 64) String orderId,
                       @NotNull @Pattern(regexp = IntegrationController.E164_PHONE) String phone) {}
    record WhatsAppPreview(String phone, String message, boolean simulated) {}

    @PostMapping("/demo/whatsapp/preview")
    WhatsAppPreview preview(@Valid @RequestBody OrderNotice order) {
        String message = "طلبك رقم " + order.orderId().strip() + " جاهز للاستلام.";
        return new WhatsAppPreview(order.phone(), message, true);
    }
}
