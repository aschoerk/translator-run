package com.example.translator.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Logs every request once it has been handled.
 *
 * <p>Runs outside the security filter chain (highest precedence) so the final status is known:
 * a {@code 302} to {@code /oauth2/authorization/google} for anonymous visitors, {@code 403} for
 * non-admins, {@code 502} for provider failures. Failures are logged at WARN/ERROR so they show
 * up with the default log level; successful requests only at DEBUG
 * ({@code LOG_LEVEL_APP=DEBUG}).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger("translator.request");

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.startsWith("/css/") || uri.startsWith("/js/") || uri.equals("/favicon.ico");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long millis = (System.nanoTime() - start) / 1_000_000;
            int status = response.getStatus();
            if (status >= 500) {
                log.error("{} {}{} -> {} ({} ms)", request.getMethod(), request.getRequestURI(),
                        query(request), status, millis);
            } else if (status >= 400) {
                log.warn("{} {}{} -> {} ({} ms)", request.getMethod(), request.getRequestURI(),
                        query(request), status, millis);
            } else {
                log.debug("{} {}{} -> {} ({} ms)", request.getMethod(), request.getRequestURI(),
                        query(request), status, millis);
            }
        }
    }

    private static String query(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null || query.isBlank() ? "" : "?" + query;
    }
}
