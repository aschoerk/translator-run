package com.example.translator.config;

import com.example.translator.config.LoginMonitoring.LoginFailure;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The login handlers are the whole reason a failed Google login no longer ends in a redirect
 * loop, so every branch of the failure report is pinned down here — provider wording winning
 * over Spring's wording, the fallback for non-OAuth2 errors, the redirect_uri shown on the page.
 */
class LoginMonitoringTest {

    private final LoginMonitoring monitoring = new LoginMonitoring();
    private final Admins admins = new Admins("admin@example.com");

    // --- success ----------------------------------------------------------------------------

    @Test
    @DisplayName("a successful login redirects home and clears a previous failure banner")
    void successClearsTheStoredFailure() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.getSession(true).setAttribute(LoginMonitoring.FAILURE_SESSION_KEY, "stale");
        request.addHeader("X-Forwarded-For", "203.0.113.7");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2SuccessHandler(admins)
                .onAuthenticationSuccess(request, response, authentication("admin@example.com"));

        assertThat(response.getRedirectedUrl()).isEqualTo("/");
        assertThat(request.getSession().getAttribute(LoginMonitoring.FAILURE_SESSION_KEY)).isNull();
    }

    @Test
    @DisplayName("a successful login without a session does not create one")
    void successWithoutSession() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2SuccessHandler(admins)
                .onAuthenticationSuccess(request, response, authentication("user@example.com"));

        assertThat(response.getRedirectedUrl()).isEqualTo("/");
        assertThat(request.getSession(false)).isNull();
    }

    // --- failure ----------------------------------------------------------------------------

    @Test
    @DisplayName("Spring's OAuth2 error is stored and the browser is sent to /login-failed")
    void failureStoresTheSpringError() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.setServerName("local-translator.cloud");
        request.setServerPort(8080);
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error(
                        "invalid_state_parameter", "state mismatch", "https://errors.example/state")));

        assertThat(response.getRedirectedUrl()).isEqualTo("/login-failed");
        LoginFailure failure = failureOf(request);
        assertThat(failure.errorCode()).isEqualTo("invalid_state_parameter");
        assertThat(failure.description()).isEqualTo("state mismatch");
        assertThat(failure.errorUri()).isEqualTo("https://errors.example/state");
        assertThat(failure.exception()).isEqualTo("OAuth2AuthenticationException");
        assertThat(failure.requestUri()).isEqualTo("GET /login/oauth2/code/google");
        assertThat(failure.redirectUri()).isEqualTo("http://local-translator.cloud:8080/login/oauth2/code/google");
        assertThat(failure.at()).isNotNull();
    }

    @Test
    @DisplayName("Google's raw error parameters win over the summary Spring produced")
    void failurePrefersTheProvidersOwnWords() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.setQueryString("error=access_denied&error_description=User+said+no&error_uri=https%3A%2F%2Fg.example");
        request.addParameter("error", "access_denied");
        request.addParameter("error_description", "User said no");
        request.addParameter("error_uri", "https://g.example");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_request", "spring wording", null)));

        LoginFailure failure = failureOf(request);
        assertThat(failure.errorCode()).isEqualTo("access_denied");
        assertThat(failure.description()).isEqualTo("User said no");
        assertThat(failure.errorUri()).isEqualTo("https://g.example");
        assertThat(failure.requestUri()).contains("?error=access_denied");
    }

    @Test
    @DisplayName("when Google reports a different code, Spring's wording is kept and annotated")
    void failureAnnotatesTheSpringCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.addParameter("error", "access_denied");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error(
                        "invalid_request", "spring wording", "https://errors.example/spring")));

        LoginFailure failure = failureOf(request);
        assertThat(failure.errorCode()).isEqualTo("access_denied");
        assertThat(failure.description()).isEqualTo("spring wording (spring: invalid_request)");
        assertThat(failure.errorUri())
                .as("Google sent no error_uri, so Spring's is kept")
                .isEqualTo("https://errors.example/spring");
    }

    @Test
    @DisplayName("a blank Google error parameter is ignored in favour of Spring's error")
    void failureIgnoresBlankProviderParameters() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.addParameter("error", "  ");
        request.addParameter("error_description", " ");
        request.addParameter("error_uri", " ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error(
                        "invalid_state_parameter", "state mismatch", "https://errors.example/state")));

        LoginFailure failure = failureOf(request);
        assertThat(failure.errorCode()).isEqualTo("invalid_state_parameter");
        assertThat(failure.description()).isEqualTo("state mismatch");
        assertThat(failure.errorUri()).isEqualTo("https://errors.example/state");
    }

    @Test
    @DisplayName("Spring's error without description or uri still produces a report")
    void failureWithoutAnyDescription() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_request")));

        LoginFailure failure = failureOf(request);
        assertThat(failure.errorCode()).isEqualTo("invalid_request");
        assertThat(failure.description()).isNull();
        assertThat(failure.errorUri()).isNull();
    }

    @Test
    @DisplayName("when Google repeats Spring's code the description is not annotated twice")
    void failureWithoutDuplicateCode() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.addParameter("error", "invalid_request");
        request.addParameter("error_description", "Missing code");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_request", "spring", null)));

        assertThat(failureOf(request).description()).isEqualTo("Missing code");
    }

    @Test
    @DisplayName("a non-OAuth2 failure (e.g. a token exchange IO error) is reported too")
    void failureWithoutOAuth2Error() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.addParameter("error", "server_error");
        request.addParameter("error_description", " ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new AuthenticationServiceException("wrapped",
                        new java.net.UnknownHostException("oauth2.googleapis.com")));

        LoginFailure failure = failureOf(request);
        assertThat(failure.errorCode()).isEqualTo("server_error");
        assertThat(failure.exception()).isEqualTo("AuthenticationServiceException");
        assertThat(failure.rootCause()).isEqualTo("UnknownHostException: oauth2.googleapis.com");
    }

    @Test
    @DisplayName("an exception without a message still produces a readable root cause")
    void rootCauseWithoutMessage() {
        assertThat(LoginMonitoring.rootCause(new IllegalStateException())).isEqualTo("IllegalStateException");
        assertThat(LoginMonitoring.rootCause(new IllegalStateException("   "))).isEqualTo("IllegalStateException");
        assertThat(LoginMonitoring.rootCause(new RuntimeException(new IllegalStateException("inner"))))
                .isEqualTo("IllegalStateException: inner");
    }

    // --- entry point / access denied --------------------------------------------------------

    @Test
    @DisplayName("anonymous requests are sent to Google")
    void entryPointRedirectsToGoogle() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/translate");
        request.setQueryString("x=1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.googleEntryPoint().commence(request, response,
                new InsufficientAuthenticationException("no session"));

        assertThat(response.getRedirectedUrl()).endsWith("/oauth2/authorization/google");
    }

    @Test
    @DisplayName("a blank X-Forwarded-For falls back to the socket address")
    void blankForwardedHeaderFallsBack() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/login/oauth2/code/google");
        request.setQueryString("  ");
        request.addHeader("X-Forwarded-For", "   ");
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.oauth2FailureHandler().onAuthenticationFailure(request, response,
                new OAuth2AuthenticationException(new OAuth2Error("invalid_request")));

        LoginFailure failure = failureOf(request);
        assertThat(failure.remoteAddress()).isEqualTo(request.getRemoteAddr());
        assertThat(failure.requestUri()).isEqualTo("GET /login/oauth2/code/google");
    }

    @Test
    @DisplayName("a 403 is logged and answered with status 403, the email comes from the principal")
    void accessDeniedAnswersForbidden() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/admin");
        request.setQueryString("tab=provider");
        request.addHeader("X-Forwarded-For", "198.51.100.9");
        request.setUserPrincipal(authentication("user@example.com"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        monitoring.accessDeniedHandler(admins)
                .handle(request, response, new AccessDeniedException("not an admin"));

        assertThat(response.getStatus()).isEqualTo(403);
    }

    // --- redirect_uri -----------------------------------------------------------------------

    @Test
    @DisplayName("the expected redirect_uri is built from scheme, host and port, without default ports")
    void redirectUriIsBuiltFromTheRequest() {
        MockHttpServletRequest http = new MockHttpServletRequest();
        http.setScheme("http");
        http.setServerName("example.com");
        http.setServerPort(80);
        assertThat(LoginMonitoring.googleRedirectUri(http)).isEqualTo("http://example.com/login/oauth2/code/google");

        MockHttpServletRequest https = new MockHttpServletRequest();
        https.setScheme("https");
        https.setServerName("example.com");
        https.setServerPort(443);
        assertThat(LoginMonitoring.googleRedirectUri(https)).isEqualTo("https://example.com/login/oauth2/code/google");

        MockHttpServletRequest custom = new MockHttpServletRequest();
        custom.setScheme("https");
        custom.setServerName("example.com");
        custom.setServerPort(8443);
        assertThat(LoginMonitoring.googleRedirectUri(custom))
                .isEqualTo("https://example.com:8443/login/oauth2/code/google");
    }

    private static LoginFailure failureOf(MockHttpServletRequest request) {
        Object stored = request.getSession(true).getAttribute(LoginMonitoring.FAILURE_SESSION_KEY);
        assertThat(stored).isInstanceOf(LoginFailure.class);
        return (LoginFailure) stored;
    }

    private static Authentication authentication(String email) {
        DefaultOAuth2User user = new DefaultOAuth2User(List.of(),
                Map.of("sub", "1", "email", email), "sub");
        return new OAuth2AuthenticationToken(user, List.of(), "google");
    }
}
