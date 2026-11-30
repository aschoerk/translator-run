package com.example.translator.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

import java.io.Serializable;
import java.time.Instant;

/**
 * Makes the OAuth2 handshake visible in the logs.
 *
 * <p>By default Spring Security answers a failed login with a redirect to {@code /login?error},
 * which this app does not serve – the request falls through to the authentication entry point,
 * goes back to Google and ends in a redirect loop with no trace of the real cause. These handlers
 * log the reason (assertion, state, token exchange, ...) and send the browser to a public
 * {@code /login-failed} page instead, so the failure can be read on screen and in the logs.
 */
@Configuration
public class LoginMonitoring {
    /** Session key holding the last {@link LoginFailure} for the {@code /login-failed} page. */
    public static final String FAILURE_SESSION_KEY = "translator.loginFailure";
    /** Public page that renders the failure; also used as the OAuth2 failure URL. */
    public static final String FAILURE_PATH = "/login-failed";
    /** Authorization request base URI, i.e. where "login with Google" starts. */
    public static final String START_PATH = "/oauth2/authorization/google";
    /** Path Google redirects back to (must be registered in the Google Cloud console). */
    public static final String CALLBACK_PATH = "/login/oauth2/code/google";

    private static final Logger log = LoggerFactory.getLogger("translator.login");

    /** Everything a human needs to understand why the login failed. */
    public record LoginFailure(Instant at,
                               String errorCode,
                               String description,
                               String errorUri,
                               String exception,
                               String rootCause,
                               String requestUri,
                               String redirectUri,
                               String remoteAddress) implements Serializable {}

    /** Logs a successful login together with the resulting role. */
    @Bean
    public AuthenticationSuccessHandler oauth2SuccessHandler(Admins admins) {
        SavedRequestAwareAuthenticationSuccessHandler target = new SavedRequestAwareAuthenticationSuccessHandler();
        target.setDefaultTargetUrl("/");
        return (request, response, authentication) -> {
            log.info("Google login OK – user={} admin={} remote={}",
                    Admins.emailOf(authentication.getPrincipal()),
                    admins.isAdmin(authentication),
                    remoteAddress(request));
            // The banner of the previous failure is no longer interesting.
            if (request.getSession(false) != null) {
                request.getSession(false).removeAttribute(FAILURE_SESSION_KEY);
            }
            target.onAuthenticationSuccess(request, response, authentication);
        };
    }

    /** Logs the cause of a failed login and redirects to the public diagnostics page. */
    @Bean
    public AuthenticationFailureHandler oauth2FailureHandler() {
        return (request, response, exception) -> {
            LoginFailure failure = describe(request, exception);
            log.error("Google login FAILED – code={} description={} errorUri={} rootCause={} request={} remote={}",
                    failure.errorCode(), orDash(failure.description()), orDash(failure.errorUri()),
                    failure.rootCause(), failure.requestUri(), failure.remoteAddress());
            // The stack helps when the cause is not obvious, but a login loop would flood the
            // log with it – so it is only printed when the app logger runs at DEBUG.
            log.debug("Login failure details", exception);
            request.getSession(true).setAttribute(FAILURE_SESSION_KEY, failure);
            response.sendRedirect(request.getContextPath() + FAILURE_PATH);
        };
    }

    /** Logs why a request was sent to Google (useful when watching a redirect loop). */
    @Bean
    public AuthenticationEntryPoint googleEntryPoint() {
        LoginUrlAuthenticationEntryPoint target = new LoginUrlAuthenticationEntryPoint(START_PATH);
        return (request, response, exception) -> {
            log.info("No authenticated session – redirecting {} {}{} to Google",
                    request.getMethod(), request.getRequestURI(), query(request));
            target.commence(request, response, exception);
        };
    }

    /** Logs 403s, e.g. an admin page opened by an account that is not in the allow-list. */
    @Bean
    public AccessDeniedHandler accessDeniedHandler(Admins admins) {
        return (request, response, exception) -> {
            Object principal = request.getUserPrincipal();
            String email = Admins.emailOf(principal);
            log.warn("Access DENIED – user={} {} {}{} allowedAdmins={}",
                    email, request.getMethod(), request.getRequestURI(), query(request), admins.emails());
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
        };
    }

    private static LoginFailure describe(HttpServletRequest request, Exception exception) {
        OAuth2Error error = exception instanceof OAuth2AuthenticationException oauth2
                ? oauth2.getError() : null;
        String code = error != null ? error.getErrorCode() : exception.getClass().getSimpleName();
        String description = error != null ? error.getDescription() : exception.getMessage();
        String errorUri = error != null ? error.getUri() : null;

        // Google's own words on the callback URL are the most direct evidence, and Spring loses
        // them when it fails earlier (e.g. on the state parameter).
        String providerError = request.getParameter("error");
        if (providerError != null && !providerError.isBlank()) {
            if (!providerError.equals(code)) {
                description = (description == null || description.isBlank() ? "" : description + " ")
                        + "(spring: " + code + ")";
            }
            code = providerError;
            String providerDescription = request.getParameter("error_description");
            if (providerDescription != null && !providerDescription.isBlank()) {
                description = providerDescription;
            }
            String providerUri = request.getParameter("error_uri");
            if (providerUri != null && !providerUri.isBlank()) {
                errorUri = providerUri;
            }
        }

        return new LoginFailure(
                Instant.now(),
                code,
                description,
                errorUri,
                exception.getClass().getSimpleName(),
                rootCause(exception),
                request.getMethod() + " " + request.getRequestURI() + query(request),
                googleRedirectUri(request),
                remoteAddress(request));
    }

    /**
     * The exact {@code redirect_uri} this request produces. Registering a different value in the
     * Google Cloud console is the most common reason for a failing login
     * ({@code redirect_uri_mismatch}), so it is worth showing.
     */
    public static String googleRedirectUri(HttpServletRequest request) {
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(request.getScheme()) && port == 80)
                || ("https".equals(request.getScheme()) && port == 443);
        return request.getScheme() + "://" + request.getServerName()
                + (defaultPort ? "" : ":" + port)
                + CALLBACK_PATH;
    }

    private static String remoteAddress(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        return forwarded != null && !forwarded.isBlank() ? forwarded : request.getRemoteAddr();
    }

    private static String query(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null || query.isBlank() ? "" : "?" + query;
    }

    private static String orDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }

    /** Innermost cause – usually the one that says what actually went wrong. */
    static String rootCause(Throwable throwable) {
        Throwable cause = throwable;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String message = cause.getMessage();
        String type = cause.getClass().getSimpleName();
        return message == null || message.isBlank() ? type : type + ": " + message.trim();
    }
}
