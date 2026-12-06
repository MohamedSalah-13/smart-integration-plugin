package com.smart.integration.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@Profile("!demo")
class ApplicationAuthentication implements WebMvcConfigurer, HandlerInterceptor {
    static final String APP_ID = "smart.integration.authenticatedApp";
    private final Map<String, String> applications = new HashMap<>();
    private final RequestRateLimiter limiter;

    ApplicationAuthentication(Environment environment) {
        var binder = Binder.get(environment);
        int requestsPerMinute = binder.bind("integration.api.requests-per-minute", Integer.class).orElse(60);
        if (requestsPerMinute < 1) {
            throw new IllegalArgumentException("integration.api.requests-per-minute must be at least 1");
        }
        limiter = new RequestRateLimiter(requestsPerMinute, System::nanoTime);
        var keys = binder.bind("integration.api.keys", Bindable.mapOf(String.class, String.class))
                .orElse(Map.of());
        keys.forEach((app, key) -> {
            if (!app.matches("[a-z0-9_-]+") || key.isBlank() || !key.equals(key.strip())) {
                throw new IllegalArgumentException("Invalid application ID or API key configuration");
            }
            if (applications.putIfAbsent(fingerprint(key), app) != null) {
                throw new IllegalArgumentException("Each application requires a unique API key");
            }
        });
    }

    private static String fingerprint(String key) {
        try {
            var sha = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha.digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        var headers = request.getHeaders("X-API-Key");
        String app = headers.hasMoreElements() ? applications.get(fingerprint(headers.nextElement())) : null;
        if (app == null || headers.hasMoreElements()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return false;
        }
        // Only authenticated requests count, so unknown keys cannot exhaust an application's allowance.
        var decision = limiter.request(app);
        if (!decision.allowed()) {
            if (decision.firstRejectionInWindow()) {
                IntegrationController.AUDIT.warn("rate-limited app={} retryAfterSeconds={}", app, decision.retryAfterSeconds());
            }
            response.setStatus(429);
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            return false;
        }
        request.setAttribute(APP_ID, app);
        return true;
    }
}
