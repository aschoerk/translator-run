package com.example.translator.controller;

import com.example.translator.service.ProviderClient;
import com.example.translator.service.ProviderClient.ProviderException;
import com.example.translator.service.SharedProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class TranslateController {
    /** Provider selection sent by the page: the administrator's free provider. */
    public static final String SOURCE_SERVER = "server";
    /** Provider selection sent by the page: the caller's own URL, key and model. */
    public static final String SOURCE_OWN = "own";

    private static final String SERVER_FIXED =
            "The server provider is fixed – do not send providerUrl, apiKey or model with source=server";
    private static final String SERVER_MISSING =
            "No provider configured on the server – an administrator must choose one on /admin";
    private static final String OWN_INCOMPLETE =
            "providerUrl, apiKey and model are required for source=own";

    private static final Logger log = LoggerFactory.getLogger(TranslateController.class);

    private final ProviderClient providers;
    private final SharedProvider shared;

    public TranslateController(ProviderClient providers, SharedProvider shared) {
        this.providers = providers;
        this.shared = shared;
    }

    /**
     * @param source {@code "server"} (admin provider + server key) or {@code "own"}
     *               (caller's URL/key/model); {@code null} is resolved from the other fields
     */
    public record TranslateRequest(String source, String providerUrl, String apiKey, String model,
                                   String text, String fromLang, String toLang) {}

    /**
     * Request of {@code /improve}: one text, the language it is written in (blank = let the model
     * keep whatever language it sees) and the same provider selection as {@link TranslateRequest}.
     */
    public record ImproveRequest(String source, String providerUrl, String apiKey, String model,
                                 String text, String lang) {}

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

    /** The provider a request will actually use, once {@link #resolve} has applied the rules. */
    private record Target(String providerUrl, String apiKey, String model, boolean server) {}

    @PostMapping("/translate")
    public ResponseEntity<?> translate(@RequestBody TranslateRequest req) {
        Target target = resolve(req.source(), req.providerUrl(), req.apiKey(), req.model(), false);

        String prompt = "Translate the following text from " + req.fromLang() + " to " + req.toLang() +
                        ". Return only the translation, no explanation.\n\n" + req.text();

        ProviderClient.ChatResult result = providers.chat(
                target.providerUrl(), target.apiKey(), target.model(), prompt, 0.2);

        if (target.server()) {
            log.info("Translated with the server provider ({}) – model={} (fixed by the administrator)",
                    shared.settings().provider(), target.model());
        } else {
            log.debug("Translated with the caller's provider {} – model={}", target.providerUrl(), target.model());
        }
        return ResponseEntity.ok(Map.of("translation", result.content().trim()));
    }

    /**
     * Grammar/style improvement of one text. Uses the same provider selection as {@code /translate};
     * with the server provider the model is the administrator's dedicated improve model, or their
     * translation model when none was chosen.
     */
    @PostMapping("/improve")
    public ResponseEntity<?> improve(@RequestBody ImproveRequest req) {
        Target target = resolve(req.source(), req.providerUrl(), req.apiKey(), req.model(), true);

        ProviderClient.ChatResult result = providers.chat(
                target.providerUrl(), target.apiKey(), target.model(), improvePrompt(req.lang(), req.text()), 0.2);

        if (target.server()) {
            String dedicated = shared.settings().improveModel();
            log.info("Improved text with the server provider ({}) – model={} ({})",
                    shared.settings().provider(), target.model(),
                    dedicated.isBlank() ? "translation model" : "improve model");
        } else {
            log.debug("Improved text with the caller's provider {} – model={}", target.providerUrl(), target.model());
        }
        return ResponseEntity.ok(Map.of("improvement", result.content().trim()));
    }

    /** Prompt for {@code /improve}: fixes grammar/style but never translates or reformats the text. */
    private static String improvePrompt(String lang, String text) {
        String language = nvl(lang);
        String what = language.isEmpty() ? "the following text" : "the following " + language + " text";
        return "Improve " + what + ". Correct grammar, spelling, punctuation, word order and wording. "
                + "Keep the meaning, the tone and the language. Return only the improved text, no "
                + "explanation.\n\n" + text;
    }

    /**
     * Decides which provider a request may use. The invariant that matters: <b>whenever the server
     * key is used, URL and model come from the administrator's settings only</b> – a caller can
     * never pair the shared key with a provider or model of its own choosing.
     *
     * <ul>
     *   <li>{@code source=server} – providerUrl/apiKey/model must all be absent, otherwise the
     *       request is rejected instead of silently ignoring the caller's values.</li>
     *   <li>{@code source=own} – all three are required; nothing is ever filled in from the server.</li>
     *   <li>{@code source} absent – an empty provider triple means "server default", a complete
     *       triple means "own"; a partial triple is rejected so the two can never be mixed.</li>
     * </ul>
     *
     * @param improve {@code true} for {@code /improve}: the server provider then contributes its
     *                improve model instead of the translation model
     */
    private Target resolve(String source, String providerUrl, String apiKey, String model, boolean improve) {
        String normalized = source == null ? "" : source.trim().toLowerCase(Locale.ROOT);
        List<String> given = List.of(nvl(providerUrl), nvl(apiKey), nvl(model));
        boolean allBlank = given.stream().allMatch(String::isEmpty);
        boolean anyBlank = given.stream().anyMatch(String::isEmpty);

        return switch (normalized) {
            case SOURCE_SERVER -> {
                if (!allBlank) {
                    throw new ProviderException(SERVER_FIXED, 400);
                }
                yield serverTarget(improve);
            }
            case SOURCE_OWN -> {
                if (anyBlank) {
                    throw new ProviderException(OWN_INCOMPLETE, 400);
                }
                yield ownTarget(providerUrl, apiKey, model);
            }
            case "" -> {
                if (allBlank) {
                    yield serverTarget(improve);
                }
                if (anyBlank) {
                    throw new ProviderException("providerUrl, apiKey and model must be given together", 400);
                }
                yield ownTarget(providerUrl, apiKey, model);
            }
            default -> throw new ProviderException(
                    "Unknown provider source '" + source + "' – use 'server' or 'own'", 400);
        };
    }

    /** Everything comes from the administrator's settings; the caller contributes nothing. */
    private Target serverTarget(boolean improve) {
        if (!shared.available()) {
            throw new ProviderException(SERVER_MISSING, 503);
        }
        return new Target(shared.requireUrl(), shared.requireApiKey(),
                improve ? shared.requireImproveModel() : shared.requireModel(), true);
    }

    /** Everything comes from the caller; the server key is never involved. */
    private Target ownTarget(String providerUrl, String apiKey, String model) {
        return new Target(ProviderClient.requireBase(providerUrl), apiKey.trim(), model.trim(), false);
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

    /** Trimmed value, never {@code null}, so blank/whitespace counts as "not supplied". */
    private static String nvl(String s) {
        return s == null ? "" : s.trim();
    }
}
