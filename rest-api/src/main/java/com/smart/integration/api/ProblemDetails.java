package com.smart.integration.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponse;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.util.List;

/**
 * Keeps error bodies as clients of this API have always received them. Spring Framework 7 leaves out type and
 * instance unless the application sets them, and calls status 413 "Content Too Large".
 */
@Configuration(proxyBeanMethods = false)
class ProblemDetails implements WebMvcConfigurer, ErrorResponse.Interceptor {
    private static final URI BLANK_TYPE = URI.create("about:blank");

    static void complete(ProblemDetail problem, String path) {
        if (problem.getType() == null) problem.setType(BLANK_TYPE);
        if (problem.getInstance() == null) problem.setInstance(URI.create(path));
        if (problem.getStatus() == HttpStatus.CONTENT_TOO_LARGE.value()) problem.setTitle("Payload Too Large");
    }

    @Override
    public void addErrorResponseInterceptors(List<ErrorResponse.Interceptor> interceptors) {
        interceptors.add(this);
    }

    @Override
    public void handleError(ProblemDetail problem, ErrorResponse response, HttpRequest request) {
        complete(problem, request.getURI().getRawPath());
    }

    /** Spring MVC calls the variant above, which knows the request path. */
    @Override
    public void handleError(ProblemDetail problem, ErrorResponse response) {
    }
}
