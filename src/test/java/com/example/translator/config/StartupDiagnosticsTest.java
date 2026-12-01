package com.example.translator.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.example.translator.service.CheapSettingsStore;
import com.example.translator.service.SharedProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The startup block is the first thing anyone reads when a container misbehaves, so the
 * "everything is fine" and the "four things are wrong" variants are both checked.
 */
class StartupDiagnosticsTest {

    @TempDir
    Path directory;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void captureLog() {
        logger = (Logger) LoggerFactory.getLogger(StartupDiagnostics.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void releaseLog() {
        logger.detachAppender(appender);
    }

    @Test
    @DisplayName("a complete configuration is logged without warnings")
    void healthyConfiguration() {
        diagnostics(googleRegistration("941663038727-5jgll86d4960cemmidbbef0ttl5gmf4v"),
                new Admins("admin@example.com"),
                provider("https://openrouter.ai/api/v1", "model-a", "secret"),
                new MockEnvironment().withProperty("K_SERVICE", "translator"),
                "secret", "framework")
                .logConfiguration();

        List<String> messages = messages();
        assertThat(messages).anyMatch(m -> m.startsWith("  google oauth      : clientId=941663038727-5jg")
                && m.contains("(45 chars)"));
        assertThat(messages).anyMatch(m -> m.contains("admin emails      : [admin@example.com]"));
        assertThat(messages).anyMatch(m -> m.contains("key=configured usable=true"));
        assertThat(messages).anyMatch(m -> m.contains("forwarded headers : framework"));
        assertThat(levels()).containsOnly(Level.INFO);
    }

    @Test
    @DisplayName("missing secret, empty admin list, unusable provider and Cloud Run without "
               + "forwarded headers are all reported")
    void brokenConfiguration() {
        diagnostics(googleRegistration("short-id"),
                new Admins(""),
                provider("", "", ""),
                new MockEnvironment().withProperty("K_SERVICE", "translator"),
                "", "")
                .logConfiguration();

        assertThat(messages()).anyMatch(m -> m.contains("clientId=<missing>"));
        assertThat(messages()).anyMatch(m -> m.contains("<none – /admin is unreachable>"));
        assertThat(messages()).anyMatch(m -> m.contains("key=missing usable=false"));
        assertThat(messages()).anyMatch(m -> m.contains("<unset>"));

        List<ILoggingEvent> problems = appender.list.stream()
                .filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN))
                .toList();
        assertThat(problems).extracting(ILoggingEvent::getFormattedMessage)
                .anyMatch(m -> m.contains("GOOGLE_CLIENT_SECRET is empty"))
                .anyMatch(m -> m.contains("administrator list is empty"))
                .anyMatch(m -> m.contains("the shared provider is incomplete (no API key configured"))
                .anyMatch(m -> m.contains("without server.forward-headers-strategy"));
    }

    @Test
    @DisplayName("a dedicated improve model is shown by name, a null secret counts as missing")
    void dedicatedImproveModelAndNullSecret() {
        CheapSettingsStore store = new CheapSettingsStore(directory.resolve("improve.json").toString(),
                "OpenRouter", "https://openrouter.ai/api/v1", "model-a", "improve-model");
        SharedProvider shared = new SharedProvider(store, "secret");
        ClientRegistrationRepository repository = registrationId -> googleRegistration("941663038727-5jgll86d4960cemmidbbef0ttl5gmf4v");

        new StartupDiagnostics(repository, new Admins("admin@example.com"), store, shared,
                new MockEnvironment(), null, "framework")
                .logConfiguration();

        assertThat(messages())
                .anyMatch(m -> m.contains("improveModel='improve-model'"))
                .anyMatch(m -> m.contains("GOOGLE_CLIENT_SECRET is empty"));
    }

    @Test
    @DisplayName("a missing google client registration is named as such")
    void missingRegistration() {
        diagnostics(null,
                new Admins("admin@example.com"),
                provider("https://openrouter.ai/api/v1", "model-a", "secret"),
                new MockEnvironment(),
                "secret", "")
                .logConfiguration();

        assertThat(messages()).anyMatch(m -> m.contains("<no 'google' client registration"));
        assertThat(appender.list.stream()
                .filter(event -> event.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage))
                .as("no Cloud Run warning when not running on Cloud Run")
                .noneMatch(m -> m.contains("without server.forward-headers-strategy"));
    }

    private StartupDiagnostics diagnostics(ClientRegistration registration, Admins admins,
                                           Provider provider, MockEnvironment env,
                                           String clientSecret, String forwardHeaders) {
        ClientRegistrationRepository repository = registrationId ->
                "google".equals(registrationId) ? registration : null;
        return new StartupDiagnostics(repository, admins, provider.store(), provider.shared(),
                env, clientSecret, forwardHeaders);
    }

    /** A settings store plus the shared provider that reads it, as the app wires them. */
    private record Provider(CheapSettingsStore store, SharedProvider shared) {}

    /** A provider over a settings store with the given values (key passed to {@link SharedProvider}). */
    private Provider provider(String url, String model, String apiKey) {
        CheapSettingsStore store = new CheapSettingsStore(directory.resolve("settings.json").toString(),
                "OpenRouter", url, model, "");
        return new Provider(store, new SharedProvider(store, apiKey));
    }

    private List<String> messages() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private List<Level> levels() {
        return appender.list.stream().map(ILoggingEvent::getLevel).toList();
    }

    private static ClientRegistration googleRegistration(String clientId) {
        return ClientRegistration.withRegistrationId("google")
                .clientId(clientId)
                .clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .tokenUri("https://oauth2.googleapis.com/token")
                .scope("openid", "profile", "email")
                .build();
    }
}
