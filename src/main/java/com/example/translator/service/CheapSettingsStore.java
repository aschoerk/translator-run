package com.example.translator.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Server-side settings for the cheap/free translation provider, editable on {@code /admin}.
 *
 * <p>The API key is deliberately <em>not</em> part of the settings: it only lives in the
 * {@code CHEAP_API_KEY} environment variable (a Cloud Run secret) and never reaches a browser.
 *
 * <p>Values are persisted to a small JSON file so they survive restarts of one instance and
 * can be pre-seeded through the {@code CHEAP_PROVIDER} / {@code CHEAP_BASE_URL} /
 * {@code CHEAP_MODEL} environment variables.
 */
@Component
public class CheapSettingsStore {
    private static final Logger log = LoggerFactory.getLogger(CheapSettingsStore.class);
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    /**
     * @param improveModel model for the text-improvement feature; blank means "same as {@code model}"
     */
    public record Settings(String provider, String url, String model, String improveModel) {
        public Settings(String provider, String url, String model) {
            this(provider, url, model, "");
        }

        /** The model {@code POST /api/improve} uses: the dedicated one, else the translation model. */
        public String effectiveImproveModel() {
            return improveModel == null || improveModel.isBlank() ? model : improveModel;
        }
    }

    private final Path file;
    private final Settings defaults;
    private final AtomicReference<Settings> current;

    public CheapSettingsStore(@Value("${translator.cheap.settings-file}") String file,
                              @Value("${translator.cheap.provider:}") String provider,
                              @Value("${translator.cheap.base-url:}") String url,
                              @Value("${translator.cheap.model:}") String model,
                              @Value("${translator.cheap.improve-model:}") String improveModel) {
        this.file = Path.of(file).toAbsolutePath();
        this.defaults = new Settings(nvl(provider), nvl(url), nvl(model), nvl(improveModel));
        this.current = new AtomicReference<>(load());
    }

    public Settings get() {
        return current.get();
    }

    public Path file() {
        return file;
    }

    public synchronized Settings save(Settings settings) {
        write(settings);
        current.set(settings);
        log.info("Cheap provider settings saved: {} / {} / model={} improveModel={}",
                settings.provider(), settings.url(), settings.model(),
                settings.improveModel().isBlank() ? "<same as model>" : settings.improveModel());
        return settings;
    }

    private Settings load() {
        if (!Files.isReadable(file)) {
            log.info("No settings file at {} – using defaults from environment", file);
            return defaults;
        }
        try {
            Settings stored = JSON.readValue(file.toFile(), Settings.class);
            if (stored != null) {
                log.info("Loaded cheap provider settings from {}", file);
                return new Settings(nvl(stored.provider()), nvl(stored.url()), nvl(stored.model()),
                        nvl(stored.improveModel()));
            }
        } catch (IOException e) {
            log.warn("Cannot read settings file {} ({}), falling back to defaults", file, e.getMessage());
        }
        return defaults;
    }

    private void write(Settings settings) {
        Path dir = file.getParent();
        try {
            if (dir != null) {
                Files.createDirectories(dir);
            }
            Path tmp = Files.createTempFile(dir, "translator-cheap", ".json");
            JSON.writeValue(tmp.toFile(), settings);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicNotSupported) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot save settings to " + file + ": " + e.getMessage(), e);
        }
    }

    private static String nvl(String value) {
        return value == null ? "" : value.trim();
    }
}
