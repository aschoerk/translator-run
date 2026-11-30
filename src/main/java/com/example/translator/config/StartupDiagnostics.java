package com.example.translator.config;

import com.example.translator.service.CheapSettingsStore;
import com.example.translator.service.SharedProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Logs the effective configuration once at startup. When something fails in a container or on
 * Cloud Run this single block answers the usual questions (which client id, which redirect URI,
 * is the secret present, who is an admin, is the cheap provider configured) without a shell.
 */
@Component
public class StartupDiagnostics {
    private static final Logger log = LoggerFactory.getLogger(StartupDiagnostics.class);

    private final ClientRegistrationRepository registrations;
    private final Admins admins;
    private final CheapSettingsStore cheap;
    private final SharedProvider shared;
    private final Environment env;
    private final String clientSecret;
    private final String forwardHeaders;

    public StartupDiagnostics(ClientRegistrationRepository registrations,
                              Admins admins,
                              CheapSettingsStore cheap,
                              SharedProvider shared,
                              Environment env,
                              @Value("${spring.security.oauth2.client.registration.google.client-secret:}") String clientSecret,
                              @Value("${server.forward-headers-strategy:}") String forwardHeaders) {
        this.registrations = registrations;
        this.admins = admins;
        this.cheap = cheap;
        this.shared = shared;
        this.env = env;
        this.clientSecret = clientSecret;
        this.forwardHeaders = forwardHeaders;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logConfiguration() {
        log.info("=== translator-run configuration ===");
        log.info("  java              : {} ({})", System.getProperty("java.version"), System.getProperty("os.name"));
        log.info("  google oauth      : {}", describeGoogle());
        log.info("  admin emails      : {}", admins.emails().isEmpty() ? "<none – /admin is unreachable>" : admins.emails());
        log.info("  cheap provider    : {} {} model='{}' improveModel='{}' key={} usable={}",
                cheap.get().provider(), cheap.get().url(), cheap.get().model(),
                cheap.get().improveModel().isBlank() ? "<same as model>" : cheap.get().improveModel(),
                shared.apiKeyConfigured() ? "configured" : "missing", shared.available());
        log.info("  settings file     : {}", cheap.file());
        log.info("  forwarded headers : {}", forwardHeaders.isBlank() ? "<unset>" : forwardHeaders);

        if (clientSecret == null || clientSecret.isBlank()) {
            log.error("  GOOGLE_CLIENT_SECRET is empty – every login will fail with a token exchange error");
        }
        if (admins.emails().isEmpty()) {
            log.warn("  administrator list is empty – set ADMIN_EMAILS=<your google address>");
        }
        if (!shared.available()) {
            log.warn("  the shared provider is incomplete ({}) – the translator page will offer only "
                     + "user-supplied providers", shared.describe().reason());
        }
        if (forwardHeaders.isBlank() && env.getProperty("K_SERVICE") != null) {
            log.warn("  running on Cloud Run without server.forward-headers-strategy – OAuth redirect_uri "
                     + "will be built with http:// and Google answers redirect_uri_mismatch");
        }
        log.info("  login start       : {}", LoginMonitoring.START_PATH);
        log.info("  login callback    : {}", LoginMonitoring.CALLBACK_PATH + " (built from the request host)");
        log.info("====================================");
    }

    private String describeGoogle() {
        return Optional.ofNullable(registrations.findByRegistrationId("google"))
                .map(StartupDiagnostics::describe)
                .orElse("<no 'google' client registration – GOOGLE_CLIENT_ID missing?>");
    }

    private static String describe(ClientRegistration registration) {
        String id = registration.getClientId();
        String maskedId = id == null || id.length() < 16 ? "<missing>"
                : id.substring(0, 16) + "…(" + id.length() + " chars)";
        return "clientId=" + maskedId
                + " scopes=" + registration.getScopes()
                + " redirectUri=" + registration.getRedirectUri();
    }
}
