package com.example.translator.controller;

import com.example.translator.service.ProviderClient.ProviderException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Turns provider failures into the small JSON error shape the pages expect:
 * {@code {"error": "...", "status": <provider status, optional>}}.
 */
@RestControllerAdvice
public class ProviderErrorHandler {
    private static final Logger log = LoggerFactory.getLogger(ProviderErrorHandler.class);

    @ExceptionHandler(ProviderException.class)
    public ResponseEntity<Map<String, Object>> handle(ProviderException e) {
        if (e.httpStatus() >= 500) {
            log.warn("Translation provider call failed ({}): {}", e.providerStatus(), e.getMessage());
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", e.getMessage());
        if (e.providerStatus() != null) {
            body.put("status", e.providerStatus());
        }
        return ResponseEntity.status(e.httpStatus()).body(body);
    }
}
