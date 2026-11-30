package com.example.translator.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Minimal client for OpenAI-compatible providers:
 * {@code GET {base}/models} and {@code POST {base}/chat/completions}.
 *
 * <p>All failures are surfaced as {@link ProviderException}, which carries the HTTP status the
 * browser should receive so controllers can stay free of try/catch noise.
 */
@Component
public class ProviderClient {
    public static final String INVALID_URL = "providerUrl must start with http:// or https://";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int CHAT_READ_TIMEOUT_MS = 120_000;
    private static final int PROBE_READ_TIMEOUT_MS = 20_000;

    private final RestTemplate chat = client(CHAT_READ_TIMEOUT_MS);
    private final RestTemplate probe = client(PROBE_READ_TIMEOUT_MS);

    /** Completion text plus how long the provider took to answer. */
    public record ChatResult(String content, long latencyMs) {}

    /** A failed provider call; {@link #httpStatus()} is what the browser should see. */
    public static class ProviderException extends RuntimeException {
        private final int httpStatus;
        private final Integer providerStatus;

        public ProviderException(String message, int httpStatus) {
            this(message, httpStatus, null);
        }

        public ProviderException(String message, int httpStatus, Integer providerStatus) {
            super(message);
            this.httpStatus = httpStatus;
            this.providerStatus = providerStatus;
        }

        public int httpStatus() {
            return httpStatus;
        }

        /** Status returned by the provider, or {@code null} when it could not be reached at all. */
        public Integer providerStatus() {
            return providerStatus;
        }
    }

    private static RestTemplate client(int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT_MS);
        factory.setReadTimeout(readTimeoutMs);
        return new RestTemplate(factory);
    }

    /** Normalizes a base URL (no trailing slash), throwing 400 when it is not http(s). */
    public static String requireBase(String rawUrl) {
        String url = rawUrl == null ? "" : rawUrl.trim().replaceAll("/+$", "");
        if (!url.matches("(?i)https?://\\S+")) {
            throw new ProviderException(INVALID_URL, 400);
        }
        return url;
    }

    /** Absolute URL of the model catalogue for a base URL. */
    public static String modelsUrl(String rawUrl) {
        return requireBase(rawUrl) + "/models";
    }

    /**
     * Lists models from an OpenAI-compatible {@code GET /models} endpoint.
     * Doubles as the provider connection test, since it validates URL and API key.
     */
    public List<String> listModels(String rawUrl, String apiKey) {
        String url = modelsUrl(rawUrl);
        try {
            ResponseEntity<String> resp = probe.exchange(url, HttpMethod.GET,
                    new HttpEntity<>(authHeaders(apiKey)), String.class);
            List<String> ids = extractModelIds(parse(url, resp.getBody()));
            if (ids.isEmpty()) {
                throw new ProviderException("Connected to " + url + " but the response contained no model ids", 502);
            }
            return ids;
        } catch (HttpStatusCodeException e) {
            throw new ProviderException(describe(e.getStatusCode().value()) + " (" + url + ")" + detail(e),
                    502, e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new ProviderException("Cannot reach " + url + ": " + rootMessage(e), 502);
        }
    }

    /** Sends a single user message and returns the completion. */
    public ChatResult chat(String rawUrl, String apiKey, String model, String prompt, double temperature) {
        return chat(rawUrl, apiKey, model, prompt, temperature, null);
    }

    /** Sends a single user message and returns the completion, optionally capped at {@code maxTokens}. */
    public ChatResult chat(String rawUrl, String apiKey, String model, String prompt,
                           double temperature, Integer maxTokens) {
        String url = requireBase(rawUrl) + "/chat/completions";

        ObjectNode body = JSON.createObjectNode();
        body.put("model", model);
        body.put("temperature", temperature);
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "user").put("content", prompt);
        if (maxTokens != null) {
            body.put("max_tokens", maxTokens);
        }

        long start = System.nanoTime();
        try {
            ResponseEntity<String> resp = chat.exchange(url, HttpMethod.POST,
                    new HttpEntity<>(body.toString(), authHeaders(apiKey)), String.class);
            long latencyMs = (System.nanoTime() - start) / 1_000_000;
            String content = completion(parse(url, resp.getBody()));
            if (content == null) {
                throw new ProviderException("Provider answered without a completion (" + url + ")", 502);
            }
            return new ChatResult(content, latencyMs);
        } catch (HttpStatusCodeException e) {
            throw new ProviderException(describe(e.getStatusCode().value()) + " (" + url + ")" + detail(e),
                    502, e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new ProviderException("Cannot reach " + url + ": " + rootMessage(e), 502);
        }
    }

    private static HttpHeaders authHeaders(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(apiKey);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        return headers;
    }

    private static JsonNode parse(String url, String json) {
        try {
            return JSON.readTree(json == null || json.isBlank() ? "{}" : json);
        } catch (JsonProcessingException e) {
            throw new ProviderException("Provider at " + url + " did not return JSON: " + e.getOriginalMessage(), 502);
        }
    }

    private static String completion(JsonNode root) {
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return null;
        }
        JsonNode content = choices.get(0).path("message").path("content");
        if (content.isTextual() && !content.asText().isBlank()) {
            return content.asText();
        }
        // Some providers stream parts back as an array of {type, text} objects.
        if (content.isArray()) {
            StringBuilder text = new StringBuilder();
            for (JsonNode part : content) {
                if (part.path("text").isTextual()) {
                    text.append(part.path("text").asText());
                }
            }
            return text.isEmpty() ? null : text.toString();
        }
        return null;
    }

    private static String describe(int status) {
        return switch (status) {
            case 401 -> "Unauthorized – the API key was rejected";
            case 403 -> "Forbidden – the key has no access";
            case 404 -> "Not found – check the base URL (most providers use .../v1)";
            case 429 -> "Rate limited – try again shortly";
            default -> "Provider answered HTTP " + status;
        };
    }

    /** Best-effort extraction of the provider's own error text, e.g. {@code {"error":{"message":...}}}. */
    private static String detail(HttpStatusCodeException e) {
        try {
            JsonNode error = JSON.readTree(e.getResponseBodyAsString()).path("error");
            if (error.isTextual()) {
                return " – " + error.asText();
            }
            if (error.path("message").isTextual()) {
                return " – " + error.path("message").asText();
            }
        } catch (Exception ignored) {
            // Body was not JSON; the generic message is enough.
        }
        return "";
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
    private static List<String> extractModelIds(JsonNode body) {
        Set<String> ids = new LinkedHashSet<>();
        if (body != null) {
            for (String key : List.of("data", "models")) {
                JsonNode array = body.path(key);
                if (!array.isArray()) {
                    continue;
                }
                for (JsonNode item : array) {
                    String id = item.isTextual() ? item.asText() : item.path("id").asText(item.path("name").asText(""));
                    if (id != null && !id.isBlank()) {
                        ids.add(id);
                    }
                }
            }
        }
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(String::compareToIgnoreCase);
        return sorted;
    }
}
