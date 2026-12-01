package com.example.translator.service;

import com.example.translator.service.ProviderClient.ProviderException;
import com.example.translator.service.SharedProvider.Descriptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * "Is the shared provider usable?" must be answered in exactly one place, because the translator
 * page, the admin API and the endpoints all depend on the same answer.
 */
class SharedProviderTest {

    @TempDir
    Path directory;

    private SharedProvider shared(String url, String model, String improveModel, String apiKey) {
        CheapSettingsStore store = new CheapSettingsStore(directory.resolve("settings.json").toString(),
                "Groq", url, model, improveModel);
        return new SharedProvider(store, apiKey);
    }

    @Test
    @DisplayName("without a server key the provider is not offered")
    void withoutKeyTheProviderIsNotAvailable() {
        SharedProvider shared = shared("https://api.groq.com/openai/v1", "llama", "", "");

        assertThat(shared.apiKeyConfigured()).isFalse();
        assertThat(shared.available()).isFalse();
        assertThat(shared.describe().available()).isFalse();
        assertThat(shared.describe().reason()).isEqualTo("no API key configured on the server");

        ProviderException failure = catchThrowableOfType(shared::requireApiKey, ProviderException.class);
        assertThat(failure).isNotNull();
        assertThat(failure.httpStatus()).isEqualTo(400);
        assertThat(failure.getMessage()).isEqualTo(SharedProvider.NO_KEY);
        assertThat(failure.getMessage()).doesNotContain("key=");
    }

    @Test
    @DisplayName("without a URL the provider is not offered")
    void withoutUrlTheProviderIsNotAvailable() {
        SharedProvider shared = shared("", "llama", "", "key");

        assertThat(shared.available()).isFalse();
        assertThat(shared.describe().reason()).isEqualTo("no provider URL configured");
    }

    @Test
    @DisplayName("without a model the provider is not offered")
    void withoutModelTheProviderIsNotAvailable() {
        SharedProvider shared = shared("https://api.groq.com/openai/v1", "", "", "key");

        assertThat(shared.available()).isFalse();
        assertThat(shared.describe().reason()).isEqualTo("no model selected");
    }

    @Test
    @DisplayName("a complete configuration is available and its values are exposed without the key")
    void completeConfigurationIsAvailable() {
        SharedProvider shared = shared("https://api.groq.com/openai/v1", "llama", "improve", "secret-key");

        assertThat(shared.available()).isTrue();
        Descriptor descriptor = shared.describe();
        assertThat(descriptor.available()).isTrue();
        assertThat(descriptor.provider()).isEqualTo("Groq");
        assertThat(descriptor.url()).isEqualTo("https://api.groq.com/openai/v1");
        assertThat(descriptor.model()).isEqualTo("llama");
        assertThat(descriptor.improveModel()).isEqualTo("improve");
        assertThat(descriptor.reason()).isNull();
        assertThat(descriptor.toString()).doesNotContain("secret-key");

        assertThat(shared.requireApiKey()).isEqualTo("secret-key");
        assertThat(shared.requireUrl()).isEqualTo("https://api.groq.com/openai/v1");
        assertThat(shared.requireModel()).isEqualTo("llama");
        assertThat(shared.requireImproveModel()).isEqualTo("improve");
    }

    @Test
    @DisplayName("without a dedicated improve model the translation model is used")
    void improveModelFallsBackToTheTranslationModel() {
        SharedProvider shared = shared("https://api.groq.com/openai/v1", "llama", "  ", "key");

        assertThat(shared.requireImproveModel()).isEqualTo("llama");
        assertThat(shared.describe().improveModel()).isEqualTo("llama");
    }

    @Test
    @DisplayName("a missing key is detected even when the value is null rather than blank")
    void nullKeyIsNotConfigured() {
        SharedProvider shared = shared("https://api.groq.com/openai/v1", "llama", "", null);

        assertThat(shared.apiKeyConfigured()).isFalse();
        assertThat(shared.available()).isFalse();
    }

    @Test
    @DisplayName("requiring a model that was never configured fails with 400")
    void blankModelIsRejected() {
        SharedProvider shared = shared("https://api.groq.com/openai/v1", "", "", "key");

        ProviderException model = catchThrowableOfType(shared::requireModel, ProviderException.class);
        assertThat(model.httpStatus()).isEqualTo(400);
        assertThat(model.getMessage()).isEqualTo("No model configured – an administrator must choose one on /admin");

        ProviderException improve = catchThrowableOfType(shared::requireImproveModel, ProviderException.class);
        assertThat(improve.httpStatus()).isEqualTo(400);
        assertThat(improve.getMessage()).isEqualTo(model.getMessage());
    }

    @Test
    @DisplayName("an invalid provider URL is a client error, not a provider error")
    void invalidUrlIsAClientError() {
        SharedProvider shared = shared("openrouter.ai", "llama", "", "key");

        ProviderException failure = catchThrowableOfType(shared::requireUrl, ProviderException.class);
        assertThat(failure).isNotNull();
        assertThat(failure.httpStatus()).isEqualTo(400);
        assertThat(failure.getMessage()).isEqualTo(ProviderClient.INVALID_URL);
    }
}
