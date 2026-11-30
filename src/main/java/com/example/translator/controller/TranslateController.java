package com.example.translator.controller;

import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.*;

@RestController
@RequestMapping("/api")
public class TranslateController {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int TRANSLATE_READ_TIMEOUT_MS = 120_000;
    private static final int PROBE_READ_TIMEOUT_MS = 20_000;

    private final RestTemplate rest = client(TRANSLATE_READ_TIMEOUT_MS);
    private final RestTemplate probe = client(PROBE_READ_TIMEOUT_MS);

    private static RestTemplate client(int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(readTimeoutMs);
        return new RestTemplate(factory);
    }

    public record TranslateRequest(String providerUrl, String apiKey, String model,
                                   String text, String fromLang, String toLang) {}

    public record ProviderRequest(String providerUrl, String apiKey) {}

    @PostMapping("/translate")
    public ResponseEntity<?> translate(@RequestBody TranslateRequest req) {
        if (isBlank(req.providerUrl()) || isBlank(req.apiKey()) || isBlank(req.model())) {
            return ResponseEntity.badRequest().body(Map.of("error", "providerUrl, apiKey, model required"));
        }
        String base = baseUrl(req.providerUrl());
        if (base == null) {
            return ResponseEntity.badRequest().body(Map.of("error", INVALID_URL));
        }
        String prompt = "Translate the following text from " + req.fromLang() + " to " + req.toLang() +
                        ". Return only the translation, no explanation.\n\n" + req.text();

        Map<String, Object> body = Map.of(
            "model", req.model(),
            "messages", List.of(Map.of("role", "user", "content", prompt)),
            "temperature", 0.2
        );

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(req.apiKey());
        headers.setContentType(MediaType.APPLICATION_JSON);

        String url = base + "/chat/completions";
        try {
            ResponseEntity<Map> resp = rest.exchange(url, HttpMethod.POST,
                    new HttpEntity<>(body, headers), Map.class);
            Map choices = (Map) ((List) resp.getBody().get("choices")).get(0);
            String content = (String) ((Map) choices.get("message")).get("content");
            return ResponseEntity.ok(Map.of("translation", content.trim()));
        } catch (Exception e) {
            return ResponseEntity.status(502).body(Map.of("error", e.getMessage()));
        }
    }

    private static final String INVALID_URL = "providerUrl must start with http:// or https://";

    /**
     * Lists models from an OpenAI-compatible {@code GET /models} endpoint.
     * Also acts as the provider connection test, since it validates URL + API key.
     */
    @PostMapping("/models")
    public ResponseEntity<?> models(@RequestBody ProviderRequest req) {
        if (isBlank(req.providerUrl()) || isBlank(req.apiKey())) {
            return ResponseEntity.badRequest().body(Map.of("error", "providerUrl and apiKey required"));
        }
        String base = baseUrl(req.providerUrl());
        if (base == null) {
            return ResponseEntity.badRequest().body(Map.of("error", INVALID_URL));
        }
        String url = base + "/models";

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(req.apiKey());
        try {
            ResponseEntity<Map> resp = probe.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), Map.class);
            List<String> ids = extractModelIds(resp.getBody());
            if (ids.isEmpty()) {
                return ResponseEntity.status(502).body(Map.of(
                        "error", "Connected to " + url + " but the response contained no model ids"));
            }
            return ResponseEntity.ok(Map.of("ok", true, "url", url, "count", ids.size(), "models", ids));
        } catch (HttpStatusCodeException e) {
            return ResponseEntity.status(502).body(Map.of(
                    "error", describe(e.getStatusCode().value()) + " (" + url + ")",
                    "status", e.getStatusCode().value()));
        } catch (RestClientException e) {
            return ResponseEntity.status(502).body(Map.of(
                    "error", "Cannot reach " + url + ": " + rootMessage(e)));
        }
    }

    private static String describe(int status) {
        return switch (status) {
            case 401 -> "Unauthorized – the API key was rejected";
            case 403 -> "Forbidden – the key has no access to /models";
            case 404 -> "Not found – check the base URL (most providers use .../v1)";
            case 429 -> "Rate limited – try again shortly";
            default -> "Provider answered HTTP " + status;
        };
    }

    private static String rootMessage(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null && cause.getCause() != cause) {
            cause = cause.getCause();
        }
        String msg = cause.getMessage();
        return (msg == null || msg.isBlank()) ? cause.getClass().getSimpleName() : msg;
    }

    /** Accepts {@code data:[{id:...}]}, {@code models:[{id|name}]} or {@code models:["..."]}. */
    private static List<String> extractModelIds(Map body) {
        Set<String> ids = new LinkedHashSet<>();
        if (body != null) {
            for (String key : List.of("data", "models")) {
                if (!(body.get(key) instanceof List<?> list)) {
                    continue;
                }
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m) {
                        if (m.get("id") instanceof String id && !id.isBlank()) {
                            ids.add(id);
                        } else if (m.get("name") instanceof String name && !name.isBlank()) {
                            ids.add(name);
                        }
                    } else if (item instanceof String s && !s.isBlank()) {
                        ids.add(s);
                    }
                }
            }
        }
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(String::compareToIgnoreCase);
        return sorted;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Normalizes a base URL, or returns {@code null} when it is not http(s). */
    private static String baseUrl(String raw) {
        String url = raw.trim().replaceAll("/+$", "");
        return url.matches("(?i)https?://\\S+") ? url : null;
    }
}
