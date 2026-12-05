package com.smart.integration.api;

import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("demo")
@RestController
class DemoPageController {
    @GetMapping(value = "/demo", produces = "text/html;charset=UTF-8")
    ClassPathResource page() {
        return new ClassPathResource("demo/chat.html");
    }
}
