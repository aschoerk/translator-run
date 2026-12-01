package com.example.translator.support;

import com.example.translator.service.CheapSettingsStore;
import com.example.translator.service.CheapSettingsStore.Settings;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;

/**
 * Base class for the MockMvc tests.
 *
 * <p>One Spring context is shared by all test classes (same configuration), one in-process
 * {@link WireMockServer} simulates both the OpenAI-compatible translation provider and the
 * Google OIDC endpoints, so no test ever touches the network.
 *
 * <p>Two kinds of login are covered:
 * <ul>
 *   <li>{@link #signedIn(String, String)} – a ready-made OIDC principal
 *       ({@code SecurityMockMvcRequestPostProcessors.oidcLogin()}), used by every test that is
 *       not about the handshake itself;</li>
 *   <li>the real redirect/token/ID-token handshake, see
 *       {@code com.example.translator.OidcLoginFlowTest}.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class IntegrationTest {

    /** Google account that is allowed to open {@code /admin}. */
    public static final String ADMIN_EMAIL = "admin@example.com";
    /** Second entry of the allow-list (comma separated list must work). */
    public static final String SECOND_ADMIN_EMAIL = "second-admin@example.com";
    /** Ordinary signed-in user, not an administrator. */
    public static final String USER_EMAIL = "user@example.com";

    public static final String GOOGLE_CLIENT_ID = "test-client-id.apps.googleusercontent.com";
    public static final String GOOGLE_CLIENT_SECRET = "test-client-secret";

    /** The server-side {@code CHEAP_API_KEY}; must never reach a browser. */
    public static final String SERVER_API_KEY = "server-secret-key";
    public static final String SERVER_PROVIDER = "WireMock Provider";
    public static final String SERVER_MODEL = "server-model";

    /** Paths of the fake OpenAI-compatible provider (base URL is {@code .../api/v1}). */
    public static final String PROVIDER_BASE_PATH = "/api/v1";
    public static final String CHAT_PATH = PROVIDER_BASE_PATH + "/chat/completions";
    public static final String MODELS_PATH = PROVIDER_BASE_PATH + "/models";

    /** Paths of the fake Google OIDC endpoints. */
    public static final String AUTHORIZE_PATH = "/o/oauth2/v2/auth";
    public static final String TOKEN_PATH = "/token";
    public static final String JWKS_PATH = "/oauth2/v3/certs";
    public static final String USERINFO_PATH = "/oauth2/v3/userinfo";

    /** Path the browser is sent to by Google (see {@code LoginMonitoring.CALLBACK_PATH}). */
    public static final String CALLBACK_PATH = "/login/oauth2/code/google";

    protected static final WireMockServer provider = startWireMock();

    private static final Path SETTINGS_FILE = newSettingsFile();

    private static WireMockServer startWireMock() {
        WireMockServer server = new WireMockServer(options().dynamicPort());
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop, "wiremock-stop"));
        return server;
    }

    private static Path newSettingsFile() {
        try {
            return Files.createTempDirectory("translator-run-test").resolve("translator-cheap.json");
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create the test settings directory", e);
        }
    }

    @DynamicPropertySource
    static void testProperties(DynamicPropertyRegistry registry) {
        // Shared (server-side) provider: points at WireMock, key from the "secret".
        registry.add("translator.cheap.api-key", () -> SERVER_API_KEY);
        registry.add("translator.cheap.provider", () -> SERVER_PROVIDER);
        registry.add("translator.cheap.base-url", IntegrationTest::baseUrl);
        registry.add("translator.cheap.model", () -> SERVER_MODEL);
        registry.add("translator.cheap.improve-model", () -> "");
        registry.add("translator.cheap.settings-file", () -> SETTINGS_FILE.toString());

        registry.add("translator.admin.emails", () -> ADMIN_EMAIL + "," + SECOND_ADMIN_EMAIL);

        // Google OIDC endpoints -> WireMock. No issuer-uri on purpose: Spring then skips the
        // discovery document request, which could not be served before the context starts.
        registry.add("spring.security.oauth2.client.registration.google.client-id", () -> GOOGLE_CLIENT_ID);
        registry.add("spring.security.oauth2.client.registration.google.client-secret", () -> GOOGLE_CLIENT_SECRET);
        registry.add("spring.security.oauth2.client.provider.google.authorization-uri",
                () -> google() + AUTHORIZE_PATH);
        registry.add("spring.security.oauth2.client.provider.google.token-uri", () -> google() + TOKEN_PATH);
        registry.add("spring.security.oauth2.client.provider.google.jwk-set-uri", () -> google() + JWKS_PATH);
        registry.add("spring.security.oauth2.client.provider.google.user-info-uri", () -> google() + USERINFO_PATH);
        registry.add("spring.security.oauth2.client.provider.google.user-name-attribute", () -> "sub");
    }

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected CheapSettingsStore settings;

    /**
     * Clears stubs and request journal and resets the administrator's provider settings to the
     * deterministic test defaults, so tests cannot influence each other.
     */
    @BeforeEach
    void resetProviderAndSettings() {
        provider.resetAll();
        settings.save(new Settings(SERVER_PROVIDER, baseUrl(), SERVER_MODEL, ""));
    }

    // --- URLs -------------------------------------------------------------------------------

    /** Base URL of the fake provider, e.g. {@code http://localhost:34567/api/v1}. */
    public static String baseUrl() {
        return google() + PROVIDER_BASE_PATH;
    }

    /** Origin of the WireMock server, used for the fake Google endpoints. */
    public static String google() {
        return "http://localhost:" + provider.port();
    }

    // --- WireMock stubs ---------------------------------------------------------------------

    /** Stubs {@code POST /chat/completions} to answer with {@code reply}. */
    protected void stubChat(String reply) {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse(chatCompletion(reply), 200)));
    }

    /** Stubs {@code POST /chat/completions} to fail with the given HTTP status and JSON body. */
    protected void stubChatFailure(int status, String jsonBody) {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse(jsonBody, status)));
    }

    /** Stubs {@code POST /chat/completions} with a non-JSON success body. */
    protected void stubChatNonJson(String body) {
        provider.stubFor(onPost(CHAT_PATH).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/plain").withBody(body)));
    }

    /** Stubs {@code GET /models} to advertise the given model ids (in that order). */
    protected void stubModels(String... ids) {
        StringBuilder data = new StringBuilder();
        for (String id : ids) {
            if (data.length() > 0) {
                data.append(',');
            }
            data.append("{\"id\":\"").append(id).append("\",\"object\":\"model\"}");
        }
        provider.stubFor(onGet(MODELS_PATH)
                .willReturn(jsonResponse("{\"object\":\"list\",\"data\":[" + data + "]}", 200)));
    }

    /** A complete OpenAI-compatible chat completion with a single assistant message. */
    public static String chatCompletion(String reply) {
        return "{\"id\":\"chatcmpl-test\",\"object\":\"chat.completion\",\"created\":1,"
               + "\"model\":\"test\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
               + "\"content\":\"" + reply.replace("\"", "\\\"").replace("\n", "\\n") + "\"},"
               + "\"finish_reason\":\"stop\"}]}";
    }

    /** For tests: {@code provider.stubFor(onPost(...))} without importing WireMock's {@code post}. */
    protected static MappingBuilder onPost(String path) {
        return WireMock.post(path);
    }

    /** For tests: {@code provider.stubFor(onGet(...))} without importing WireMock's {@code get}. */
    protected static MappingBuilder onGet(String path) {
        return WireMock.get(path);
    }

    // --- Authentication ---------------------------------------------------------------------

    /** An administrator of the allow-list. */
    protected RequestPostProcessor admin() {
        return signedIn(ADMIN_EMAIL, "Ada Admin");
    }

    /** A signed-in user that is not an administrator. */
    protected RequestPostProcessor user() {
        return signedIn(USER_EMAIL, "Normal User");
    }

    /** An OIDC-authenticated principal carrying the given {@code email} claim. */
    protected RequestPostProcessor signedIn(String email, String name) {
        return oidcLogin().idToken(token -> token
                .claim("sub", "subject-" + email)
                .claim("email", email)
                .claim("email_verified", true)
                .claim("name", name)
                .claim("picture", "https://example.com/picture.png"));
    }

    // --- small helpers ----------------------------------------------------------------------

    /** Query parameters of an absolute URL, percent-decoded. */
    public static Map<String, String> queryParameters(String url) {
        Map<String, String> parameters = new LinkedHashMap<>();
        if (url == null) {
            return parameters;
        }
        int question = url.indexOf('?');
        if (question < 0) {
            return parameters;
        }
        for (String pair : url.substring(question + 1).split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            String value = equals < 0 ? "" : pair.substring(equals + 1);
            parameters.put(URLDecoder.decode(name, StandardCharsets.UTF_8),
                    URLDecoder.decode(value, StandardCharsets.UTF_8));
        }
        return parameters;
    }
}
