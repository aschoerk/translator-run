package com.example.translator.controller;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.util.*;

@RestController
@RequestMapping("/api")
public class TranslateController {
    private final RestTemplate rest = new RestTemplate();

    public record TranslateRequest(String providerUrl, String apiKey, String model,
                                   String text, String fromLang, String toLang) {}

    @PostMapping("/translate")
    public ResponseEntity<?> translate(@RequestBody TranslateRequest req) {
        if (req.providerUrl() == null || req.apiKey() == null || req.model() == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "providerUrl, apiKey, model required"));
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

        String url = req.providerUrl().replaceAll("/$", "") + "/chat/completions";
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
}
