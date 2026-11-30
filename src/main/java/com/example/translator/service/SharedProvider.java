package com.example.translator.service;

import com.example.translator.service.CheapSettingsStore.Settings;
import com.example.translator.service.ProviderClient.ProviderException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The cheap/free provider an administrator selected on {@code /admin}, combined with the
 * server-side {@code CHEAP_API_KEY}. This is the single place that knows whether the shared
 * provider is usable, so the admin API, the translator page and the translate endpoint all
 * agree on what "configured" means.
 *
 * <p>The key never leaves the server: this class deliberately exposes {@link #apiKey()}
 * only for in-process calls.
 */
@Component
public class SharedProvider {
    public static final String NO_KEY =
            "No API key on the server – configure the CHEAP_API_KEY secret (Cloud Run env var) and restart.";

    /** Read-only view for the translator page; no key, no file paths. */
    public record Descriptor(boolean available, String provider, String url, String model,
                             String improveModel, String reason) {}

    private final CheapSettingsStore store;
    private final String apiKey;

    public SharedProvider(CheapSettingsStore store, @Value("${translator.cheap.api-key:}") String apiKey) {
        this.store = store;
        this.apiKey = apiKey;
    }

    public Settings settings() {
        return store.get();
    }

    public boolean apiKeyConfigured() {
        return apiKey != null && !apiKey.isBlank();
    }

    /** True when key, base URL and model are all present, i.e. the page may offer this provider. */
    public boolean available() {
        Settings settings = store.get();
        return apiKeyConfigured() && !settings.url().isBlank() && !settings.model().isBlank();
    }

    /** The key for an in-process provider call; throws 400 when it is not configured. */
    public String requireApiKey() {
        if (!apiKeyConfigured()) {
            throw new ProviderException(NO_KEY, 400);
        }
        return apiKey.trim();
    }

    /** The base URL for an in-process provider call. */
    public String requireUrl() {
        return ProviderClient.requireBase(store.get().url());
    }

    /** The model for an in-process provider call. */
    public String requireModel() {
        return require(store.get().model(),
                "No model configured – an administrator must choose one on /admin");
    }

    /**
     * The model {@code /api/improve} uses: the dedicated improve model if one was chosen, else the
     * translation model – so improving works with nothing but the base configuration.
     */
    public String requireImproveModel() {
        Settings settings = store.get();
        return require(settings.effectiveImproveModel(),
                "No model configured – an administrator must choose one on /admin");
    }

    private static String require(String model, String message) {
        if (model == null || model.isBlank()) {
            throw new ProviderException(message, 400);
        }
        return model.trim();
    }

    /** What the translator page needs to offer "use the server default" without any secret. */
    public Descriptor describe() {
        Settings settings = store.get();
        String reason = !apiKeyConfigured() ? "no API key configured on the server"
                : settings.url().isBlank() ? "no provider URL configured"
                : settings.model().isBlank() ? "no model selected"
                : null;
        boolean available = reason == null;
        return new Descriptor(
                available,
                available ? settings.provider() : "",
                available ? settings.url() : "",
                available ? settings.model() : "",
                available ? settings.effectiveImproveModel() : "",
                reason);
    }
}
