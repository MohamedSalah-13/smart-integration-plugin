package com.smart.integration.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Caps /api/ request bodies at integration.api.max-request-bytes before anything parses them, in every profile.
 * A larger declared Content-Length is refused without reading the body. A body of unknown length (chunked) is
 * read up to the limit only, then refused or handed on from memory.
 */
@Configuration(proxyBeanMethods = false)
class RequestSizeLimit {
    /**
     * The largest valid request is a template send: 20 values of 1,024 UTF-16 chars, each at most 6 bytes when a
     * client escapes it as \\uXXXX (a surrogate pair is two chars and 12 bytes), is 122,880 bytes. The 512-char
     * name, phone, language and JSON syntax bring it to about 123.5 KB. 128 KiB leaves room for formatting.
     */
    static final int DEFAULT_MAX_REQUEST_BYTES = 128 * 1024;

    @Bean
    FilterRegistrationBean<BodySizeFilter> requestSizeFilter(Environment environment, ObjectMapper json) {
        int maxBytes = Binder.get(environment).bind("integration.api.max-request-bytes", Integer.class)
                .orElse(DEFAULT_MAX_REQUEST_BYTES);
        if (maxBytes < 1) {
            throw new IllegalArgumentException("integration.api.max-request-bytes must be at least 1");
        }
        var registration = new FilterRegistrationBean<>(new BodySizeFilter(maxBytes, json));
        registration.addUrlPatterns("/api/*");
        // Ahead of filters that may read a body themselves, such as Spring's FormContentFilter.
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }

    static final class BodySizeFilter extends OncePerRequestFilter {
        private final int maxBytes;
        private final ObjectMapper json;

        BodySizeFilter(int maxBytes, ObjectMapper json) {
            this.maxBytes = maxBytes;
            this.json = json;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            long declared = request.getContentLengthLong();
            if (declared > maxBytes) {
                reject(request, response);
            } else if (declared >= 0) {
                // The container never reads past the declared length.
                chain.doFilter(request, response);
            } else {
                var in = request.getInputStream();
                byte[] body = in.readNBytes(maxBytes);
                if (in.read() == -1) {
                    chain.doFilter(new BufferedBody(request, body), response);
                } else {
                    reject(request, response);
                }
            }
        }

        private void reject(HttpServletRequest request, HttpServletResponse response) throws IOException {
            var problem = ProblemDetail.forStatusAndDetail(HttpStatus.PAYLOAD_TOO_LARGE,
                    "The request body exceeds " + maxBytes + " bytes.");
            problem.setInstance(URI.create(request.getRequestURI()));
            byte[] bytes = json.writeValueAsBytes(problem);
            response.setStatus(problem.getStatus());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.setContentLength(bytes.length);
            response.getOutputStream().write(bytes);
            // Answer now: the client may still be sending the rest of the body.
            response.flushBuffer();
        }
    }

    /** Hands on a body the filter has already read in full. */
    private static final class BufferedBody extends HttpServletRequestWrapper {
        private final ServletInputStream body;

        BufferedBody(HttpServletRequest request, byte[] bytes) {
            super(request);
            var in = new ByteArrayInputStream(bytes);
            body = new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return in.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("The request body has already been read");
                }
            };
        }

        @Override
        public ServletInputStream getInputStream() {
            return body;
        }

        @Override
        public BufferedReader getReader() throws UnsupportedEncodingException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(body,
                    encoding != null ? encoding : StandardCharsets.ISO_8859_1.name()));
        }
    }
}
