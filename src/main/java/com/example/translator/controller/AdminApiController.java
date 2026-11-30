package com.example.translator.controller;

import com.example.translator.service.CheapSettingsStore;
import com.example.translator.service.CheapSettingsStore.Settings;
import com.example.translator.service.ProviderClient;
import com.example.translator.service.ProviderClient.ProviderException;
import com.example.translator.service.SharedProvider;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Admin API for the cheap/free translation provider. Every call runs with the server-side
 * API key ({@code CHEAP_API_KEY}); the key itself is never returned to the browser.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminApiController {
    /** Smallest meaningful request: proves the model answers and is not obviously broken. */
    private static final String PROBE_PROMPT =
            "Translate \"Good morning\" into German. Answer with the translation only.";

    public record ProviderRequest(String provider, String url) {}

    public record ModelRequest(String provider, String url, String model, String improveModel) {}

    private final CheapSettingsStore store;
    private final ProviderClient providers;
    private final SharedProvider shared;

    public AdminApiController(CheapSettingsStore store, ProviderClient providers, SharedProvider shared) {
        this.store = store;
        this.providers = providers;
        this.shared = shared;
    }

    @GetMapping("/settings")
    public Map<String, Object> settings() {
        Settings settings = store.get();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("provider", settings.provider());
        body.put("url", settings.url());
        body.put("model", settings.model());
        // Blank = the improve feature reuses the translation model.
        body.put("improveModel", settings.improveModel());
        body.put("improveModelEffective", settings.effectiveImproveModel());
        body.put("apiKeyConfigured", shared.apiKeyConfigured());
        body.put("available", shared.available());
        body.put("settingsFile", store.file().toString());
        return body;
    }

    /** Persists provider/url/model. The key is intentionally not part of the payload. */
    @PostMapping("/settings")
    public Map<String, Object> save(@RequestBody ModelRequest req) {
        String url = requireUrl(req.url());
        String model = requireModel(req.model());
        String improveModel = optionalModel(req.improveModel());
        store.save(new Settings(provider(req.provider()), url, model, improveModel));
        return settings();
    }

    /** Provider connection test: base URL + server-side key against {@code GET /models}. */
    @PostMapping("/provider/test")
    public ResponseEntity<?> testProvider(@RequestBody ProviderRequest req) {
        String url = requireUrl(req.url());
        String apiKey = shared.requireApiKey();
        List<String> models = providers.listModels(url, apiKey);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("provider", provider(req.provider()));
        body.put("url", ProviderClient.modelsUrl(url));
        body.put("count", models.size());
        body.put("models", models);
        return ResponseEntity.ok(body);
    }

    /** Model connection test: one tiny translation request through the selected model. */
    @PostMapping("/model/test")
    public ResponseEntity<?> testModel(@RequestBody ModelRequest req) {
        String url = requireUrl(req.url());
        String model = requireModel(req.model());
        String apiKey = shared.requireApiKey();

        ProviderClient.ChatResult result = providers.chat(url, apiKey, model, PROBE_PROMPT, 0.0, 60);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("provider", provider(req.provider()));
        body.put("model", model);
        body.put("latencyMs", result.latencyMs());
        body.put("prompt", PROBE_PROMPT);
        body.put("reply", result.content());
        return ResponseEntity.ok(body);
    }

    private static String requireUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ProviderException("Base URL is required", 400);
        }
        return ProviderClient.requireBase(raw);
    }

    private static String requireModel(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ProviderException("model is required", 400);
        }
        return raw.trim();
    }

    /** Optional value: blank means "not set", which the store reads as "use the translation model". */
    private static String optionalModel(String raw) {
        return raw == null ? "" : raw.trim();
    }

    private static String provider(String raw) {
        return raw == null || raw.isBlank() ? "Custom" : raw.trim();
    }
}
