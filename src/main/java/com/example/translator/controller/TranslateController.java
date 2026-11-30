package com.example.translator.controller;

import com.example.translator.service.ProviderClient;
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

@RestController
@RequestMapping("/api")
public class TranslateController {
    private final ProviderClient providers;
    private final SharedProvider shared;

    public TranslateController(ProviderClient providers, SharedProvider shared) {
        this.providers = providers;
        this.shared = shared;
    }

    public record TranslateRequest(String providerUrl, String apiKey, String model,
                                   String text, String fromLang, String toLang) {}

    public record ProviderRequest(String providerUrl, String apiKey) {}

    /**
     * Tells the translator page whether the provider an administrator configured server-side can
     * be used. Inside the signed-in area: it exposes the provider name, URL and model, but never
     * the API key.
     */
    @GetMapping("/settings")
    public SharedProvider.Descriptor settings() {
        return shared.describe();
    }

    @PostMapping("/translate")
    public ResponseEntity<?> translate(@RequestBody TranslateRequest req) {
        String providerUrl = req.providerUrl();
        String apiKey = req.apiKey();
        String model = req.model();

        if (isBlank(providerUrl) && isBlank(apiKey) && isBlank(model)) {
            // No provider supplied: use the one an administrator configured on /admin.
            if (!shared.available()) {
                return ResponseEntity.status(503).body(Map.of("error",
                        "No provider configured on the server – an administrator must choose one on /admin"));
            }
            providerUrl = shared.requireUrl();
            apiKey = shared.requireApiKey();
            model = shared.requireModel();
        } else if (isBlank(providerUrl) || isBlank(apiKey) || isBlank(model)) {
            return ResponseEntity.badRequest().body(Map.of("error", "providerUrl, apiKey, model required"));
        }

        String prompt = "Translate the following text from " + req.fromLang() + " to " + req.toLang() +
                        ". Return only the translation, no explanation.\n\n" + req.text();

        ProviderClient.ChatResult result = providers.chat(providerUrl, apiKey, model, prompt, 0.2);
        return ResponseEntity.ok(Map.of("translation", result.content().trim()));
    }

    /**
     * Lists models from an OpenAI-compatible {@code GET /models} endpoint.
     * Also acts as the provider connection test, since it validates URL + API key.
     */
    @PostMapping("/models")
    public ResponseEntity<?> models(@RequestBody ProviderRequest req) {
        if (isBlank(req.providerUrl()) || isBlank(req.apiKey())) {
            return ResponseEntity.badRequest().body(Map.of("error", "providerUrl and apiKey required"));
        }
        List<String> ids = providers.listModels(req.providerUrl(), req.apiKey());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("url", ProviderClient.modelsUrl(req.providerUrl()));
        body.put("count", ids.size());
        body.put("models", ids);
        return ResponseEntity.ok(body);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
