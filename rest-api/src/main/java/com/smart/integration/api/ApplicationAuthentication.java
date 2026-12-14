package com.smart.integration.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

@Configuration(proxyBeanMethods = false)
@Profile("!demo")
class ApplicationAuthentication implements WebMvcConfigurer, HandlerInterceptor {
    static final String APP_ID = "smart.integration.authenticatedApp";
    private final Map<String, String> applications = new HashMap<>();
    /** Applications without an entry may use every operation. */
    private final Map<String, Set<Operation>> permissions = new HashMap<>();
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
            // Spring leaves ${NAME} as it is when nothing sets NAME. That text would then work as the key.
            if (key.contains("${")) {
                throw new IllegalArgumentException("integration.api.keys." + app
                        + " contains \"${\". Set the variable it refers to, or use a key without \"${\"");
            }
            if (applications.putIfAbsent(fingerprint(key), app) != null) {
                throw new IllegalArgumentException("Each application requires a unique API key");
            }
        });
        binder.bind("integration.api.permissions", Bindable.mapOf(String.class, String[].class))
                .orElse(Map.of())
                .forEach((app, operations) -> permissions.put(app, permitted(app, operations, keys.keySet())));
    }

    /** Messages name the setting but never echo its values, so a key pasted there by mistake is not logged. */
    private static Set<Operation> permitted(String app, String[] names, Set<String> applicationsWithKeys) {
        String property = "integration.api.permissions." + app;
        if (!applicationsWithKeys.contains(app)) {
            throw new IllegalArgumentException(property + " is set, but integration.api.keys has no key for that application");
        }
        if (names.length == 0) {
            throw new IllegalArgumentException(property + " lists no operations. List at least one of "
                    + Operation.configNames() + ", or remove the setting to permit them all");
        }
        var operations = EnumSet.noneOf(Operation.class);
        for (String name : names) {
            operations.add(Operation.fromConfigName(name).orElseThrow(() -> new IllegalArgumentException(
                    property + " lists an unknown operation. Valid operations: " + Operation.configNames())));
        }
        return operations;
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

    /** Runs after the route is resolved and before its request body is read. */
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
        // Checked after the allowance so refused requests count too: each one writes an audit line,
        // and a client retrying an operation it lacks must not be able to flood the log.
        var required = handler instanceof HandlerMethod method ? method.getMethodAnnotation(RequiresOperation.class) : null;
        var granted = permissions.get(app);
        if (required != null && granted != null && !granted.contains(required.value())) {
            String operation = required.value().configName();
            IntegrationController.AUDIT.warn("forbidden app={} operation={}", app, operation);
            throw new ErrorResponseException(HttpStatus.FORBIDDEN, ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                    "This application is not permitted to use the " + operation + " operation."), null);
        }
        request.setAttribute(APP_ID, app);
        return true;
    }
}
