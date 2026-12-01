package com.example.translator.service;

import com.example.translator.service.CheapSettingsStore.Settings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The settings store is the only state the app keeps; it must survive a restart, tolerate a
 * broken file and never lose the environment defaults.
 */
class CheapSettingsStoreTest {

    @TempDir
    Path directory;

    private Path settingsFile() {
        // A directory that does not exist yet: the store must create it.
        return directory.resolve("conf").resolve("translator-cheap.json");
    }

    private CheapSettingsStore store(String provider, String url, String model, String improveModel) {
        return new CheapSettingsStore(settingsFile().toString(), provider, url, model, improveModel);
    }

    private CheapSettingsStore emptyStore() {
        return store("", "", "", "");
    }

    @Test
    @DisplayName("without a settings file the environment defaults are used")
    void defaultsAreUsedWithoutFile() {
        CheapSettingsStore store = store("OpenRouter", "https://openrouter.ai/api/v1", "model-a", "");

        assertThat(store.get().provider()).isEqualTo("OpenRouter");
        assertThat(store.get().url()).isEqualTo("https://openrouter.ai/api/v1");
        assertThat(store.get().model()).isEqualTo("model-a");
        assertThat(store.get().improveModel()).isEmpty();
        assertThat(store.get().effectiveImproveModel()).isEqualTo("model-a");
        assertThat(store.file()).isEqualTo(settingsFile().toAbsolutePath());
        assertThat(settingsFile()).doesNotExist();
    }

    @Test
    @DisplayName("saved settings are read back by a new instance, i.e. they survive a restart")
    void savedSettingsSurviveARestart() {
        emptyStore().save(new Settings("Groq", " https://api.groq.com/openai/v1 ", " llama-3 ", " improve "));

        CheapSettingsStore restarted = emptyStore();

        assertThat(restarted.get().provider()).isEqualTo("Groq");
        assertThat(restarted.get().url()).isEqualTo("https://api.groq.com/openai/v1");
        assertThat(restarted.get().model()).isEqualTo("llama-3");
        assertThat(restarted.get().improveModel()).isEqualTo("improve");
        assertThat(restarted.get().effectiveImproveModel()).isEqualTo("improve");
    }

    @Test
    @DisplayName("a stored file wins over the environment defaults")
    void storedFileWinsOverDefaults() throws IOException {
        Files.createDirectories(settingsFile().getParent());
        Files.writeString(settingsFile(), """
                {"provider":"Stored","url":"https://stored.example/v1","model":"stored-model","improveModel":""}
                """);

        CheapSettingsStore store = store("Default", "https://default.example/v1", "default-model", "");

        assertThat(store.get().provider()).isEqualTo("Stored");
        assertThat(store.get().url()).isEqualTo("https://stored.example/v1");
        assertThat(store.get().effectiveImproveModel()).isEqualTo("stored-model");
    }

    @Test
    @DisplayName("a broken settings file falls back to the defaults instead of failing the start")
    void brokenFileFallsBackToDefaults() throws IOException {
        Files.createDirectories(settingsFile().getParent());
        Files.writeString(settingsFile(), "{ this is not json");

        CheapSettingsStore store = store("Fallback", "https://fallback.example/v1", "fallback-model", "");

        assertThat(store.get().provider()).isEqualTo("Fallback");
        assertThat(store.get().model()).isEqualTo("fallback-model");
    }

    @Test
    @DisplayName("the settings are persisted as JSON")
    void settingsArePersistedAsJson() throws IOException {
        emptyStore().save(new Settings("Groq", "https://api.groq.com/openai/v1", "llama-3", ""));

        assertThat(Files.readString(settingsFile()))
                .contains("\"provider\"", "Groq")
                .contains("\"url\"", "https://api.groq.com/openai/v1")
                .contains("\"model\"", "llama-3");
    }

    @Test
    @DisplayName("saving twice replaces the file instead of appending")
    void savingTwiceReplacesTheFile() {
        CheapSettingsStore store = emptyStore();
        store.save(new Settings("First", "https://first.example/v1", "first-model", ""));
        store.save(new Settings("Second", "https://second.example/v1", "second-model", ""));

        CheapSettingsStore restarted = emptyStore();

        assertThat(restarted.get().provider()).isEqualTo("Second");
        assertThat(restarted.get().model()).isEqualTo("second-model");
    }
}
