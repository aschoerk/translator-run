package com.example.translator;

import com.example.translator.support.IntegrationTest;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.Collections;
import java.util.Date;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * The complete Google OIDC handshake driven through MockMvc, with WireMock standing in for
 * Google: authorization redirect, code exchange, signed ID token (JWKS), user info — and the
 * two ways the handshake can fail.
 */
class OidcLoginFlowTest extends IntegrationTest {

    private static final String KEY_ID = "translator-test-key";
    private static final String SUBJECT = "google-user-1";

    /** Key that signs the fake ID token; its public part is served as JWKS. */
    private static final RSAKey SIGNING_KEY = newSigningKey();

    private static RSAKey newSigningKey() {
        try {
            return new RSAKeyGenerator(2048)
                    .keyID(KEY_ID)
                    .keyUse(KeyUse.SIGNATURE)
                    .algorithm(JWSAlgorithm.RS256)
                    .generate();
        } catch (JOSEException e) {
            throw new IllegalStateException("cannot create the test signing key", e);
        }
    }

    @Autowired
    private ClientRegistrationRepository registrations;

    @BeforeEach
    void stubGoogleEndpoints() {
        provider.stubFor(onGet(JWKS_PATH).willReturn(jsonResponse(
                new JWKSet(SIGNING_KEY.toPublicJWK()).toString(), 200)));
        provider.stubFor(onGet(USERINFO_PATH).willReturn(jsonResponse("""
                {"sub":"%s","email":"%s","email_verified":true,"name":"Ada Admin"}
                """.formatted(SUBJECT, ADMIN_EMAIL), 200)));
    }

    @Test
    @DisplayName("the authorization request carries client id, scopes, state and nonce")
    void authorizationRequestIsSentToGoogle() throws Exception {
        MvcResult redirectOnly = mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString(AUTHORIZE_PATH + "?")))
                .andReturn();

        // The order of the query parameters is an implementation detail; parse them.
        Map<String, String> parameters = queryParameters(redirectOnly.getResponse().getRedirectedUrl());

        assertThat(parameters).containsEntry("response_type", "code");
        assertThat(parameters).containsEntry("client_id", GOOGLE_CLIENT_ID);
        assertThat(parameters.get("scope")).contains("openid", "profile", "email");
        assertThat(parameters.get("redirect_uri")).endsWith(CALLBACK_PATH);
        assertThat(parameters.get("state")).isNotBlank();
        assertThat(parameters.get("nonce")).isNotBlank();

        OAuth2AuthorizationRequest stored = storedAuthorizationRequest(sessionOf(redirectOnly));
        assertThat(stored).isNotNull();
        assertThat(stored.getState()).isEqualTo(parameters.get("state"));
        assertThat(nonceOf(stored)).isEqualTo(parameters.get("nonce"));
    }

    @Test
    @DisplayName("the callback exchanges the code and signs the user in with the ID token")
    void callbackWithCodeSignsTheUserIn() throws Exception {
        MvcResult start = mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession session = sessionOf(start);
        OAuth2AuthorizationRequest authorizationRequest = storedAuthorizationRequest(session);
        assertThat(authorizationRequest).isNotNull();

        provider.stubFor(onPost(TOKEN_PATH).willReturn(jsonResponse("""
                {"access_token":"access-token-1","token_type":"Bearer","expires_in":3600,
                 "scope":"openid profile email","id_token":"%s"}
                """.formatted(idToken(nonceOf(authorizationRequest), issuer())), 200)));

        mockMvc.perform(get(CALLBACK_PATH)
                        .param("code", "authorization-code")
                        .param("state", authorizationRequest.getState())
                        .session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));

        // The granted authentication is stored in the session …
        SecurityContext context = requireNonNull((SecurityContext) session.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY),
                "no security context in the session after login");
        Authentication authentication = requireNonNull(context.getAuthentication(),
                "the stored context has no authentication");
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isInstanceOf(OAuth2User.class);
        String signedInEmail = ((OAuth2User) authentication.getPrincipal()).getAttribute("email");
        assertThat(signedInEmail).isEqualTo(ADMIN_EMAIL);

        // … and the very next page request is served for that user.
        mockMvc.perform(get("/").session(session))
                .andExpect(status().isOk())
                .andExpect(view().name("index"))
                .andExpect(model().attribute("email", ADMIN_EMAIL))
                .andExpect(content().string(containsString("Administration")));

        // The user is an administrator, so /admin must open too.
        mockMvc.perform(get("/admin").session(session))
                .andExpect(status().isOk())
                .andExpect(view().name("admin"));
    }

    @Test
    @DisplayName("an ID token issued by another issuer is rejected")
    void idTokenFromAnotherIssuerIsRejected() throws Exception {
        MockHttpSession session = sessionOf(mockMvc.perform(get("/oauth2/authorization/google")).andReturn());
        OAuth2AuthorizationRequest authorizationRequest = storedAuthorizationRequest(session);

        provider.stubFor(onPost(TOKEN_PATH).willReturn(jsonResponse("""
                {"access_token":"access-token-1","token_type":"Bearer","expires_in":3600,
                 "id_token":"%s"}
                """.formatted(idToken(nonceOf(authorizationRequest), "https://attacker.example")), 200)));

        mockMvc.perform(get(CALLBACK_PATH)
                        .param("code", "authorization-code")
                        .param("state", authorizationRequest.getState())
                        .session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login-failed"));

        mockMvc.perform(get("/login-failed").session(session))
                .andExpect(model().attribute("errorCode", "invalid_id_token"));
    }

    @Test
    @DisplayName("an error returned by Google is explained on the public failure page")
    void callbackWithProviderErrorIsReported() throws Exception {
        MvcResult start = mockMvc.perform(get("/oauth2/authorization/google"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        MockHttpSession session = sessionOf(start);
        OAuth2AuthorizationRequest authorizationRequest = storedAuthorizationRequest(session);

        mockMvc.perform(get(CALLBACK_PATH)
                        .param("error", "access_denied")
                        .param("error_description", "The user denied the request")
                        .param("state", authorizationRequest.getState())
                        .session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login-failed"));

        mockMvc.perform(get("/login-failed").session(session))
                .andExpect(status().isOk())
                .andExpect(view().name("login-failed"))
                .andExpect(model().attribute("failure", true))
                .andExpect(model().attribute("errorCode", "access_denied"))
                .andExpect(model().attribute("description", "The user denied the request"))
                .andExpect(model().attribute("rootCause", notNullValue()))
                .andExpect(content().string(containsString("access_denied")))
                .andExpect(content().string(containsString("The user denied the request")))
                .andExpect(content().string(containsString(CALLBACK_PATH)));
    }

    @Test
    @DisplayName("a callback without a matching authorization request does not loop")
    void callbackWithoutAuthorizationRequestIsReported() throws Exception {
        MvcResult result = mockMvc.perform(get(CALLBACK_PATH)
                        .param("code", "authorization-code")
                        .param("state", "not-the-state-we-issued"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login-failed"))
                .andReturn();

        mockMvc.perform(get("/login-failed").session(sessionOf(result)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("failure", true))
                .andExpect(model().attribute("errorCode", "authorization_request_not_found"));
    }

    @Test
    @DisplayName("a tampered state is rejected even when a login is in progress")
    void wrongStateIsRejected() throws Exception {
        MockHttpSession session = sessionOf(mockMvc.perform(get("/oauth2/authorization/google")).andReturn());

        mockMvc.perform(get(CALLBACK_PATH)
                        .param("code", "authorization-code")
                        .param("state", "tampered-state")
                        .session(session))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login-failed"));
    }

    // --- helpers ----------------------------------------------------------------------------

    private static MockHttpSession sessionOf(MvcResult result) {
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    /** The authorization request Spring keeps in the session until the callback arrives. */
    private static OAuth2AuthorizationRequest storedAuthorizationRequest(MockHttpSession session) {
        for (String name : Collections.list(session.getAttributeNames())) {
            if (session.getAttribute(name) instanceof OAuth2AuthorizationRequest request) {
                return request;
            }
        }
        return null;
    }

    private static String nonceOf(OAuth2AuthorizationRequest request) {
        Object nonce = request.getAdditionalParameters().get(OidcParameterNames.NONCE);
        if (nonce == null) {
            nonce = request.getAttributes().get(OidcParameterNames.NONCE);
        }
        return nonce == null ? null : nonce.toString();
    }

    /**
     * The issuer the app expects: Spring Boot's Google defaults already set
     * {@code issuer-uri=https://accounts.google.com}, so the fake token has to use it.
     */
    private String issuer() {
        String configured = registrations.findByRegistrationId("google")
                .getProviderDetails().getIssuerUri();
        return configured != null ? configured : google();
    }

    /** Builds an RS256-signed ID token the way Google would, including the nonce we sent. */
    private static String idToken(String nonce, String issuer) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject(SUBJECT)
                .audience(GOOGLE_CLIENT_ID)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)))
                .claim("email", ADMIN_EMAIL)
                .claim("email_verified", true)
                .claim("name", "Ada Admin");
        if (nonce != null) {
            claims.claim(OidcParameterNames.NONCE, nonce);
        }
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256)
                    .keyID(KEY_ID)
                    .type(JOSEObjectType.JWT)
                    .build(), claims.build());
            jwt.sign(new RSASSASigner(SIGNING_KEY));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException("cannot sign the test ID token", e);
        }
    }
}
