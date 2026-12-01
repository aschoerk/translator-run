package com.example.translator;

import com.example.translator.service.ProviderClient;
import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The administration API: reading/saving the shared provider settings and the two connection
 * tests. Every call runs with the server-side key, which must never appear in a response.
 */
class AdminApiTest extends IntegrationTest {

    @Test
    @DisplayName("the settings endpoint reports configuration state but never the key")
    void settingsAreReportedWithoutTheKey() throws Exception {
        mockMvc.perform(get("/api/admin/settings").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value(SERVER_PROVIDER))
                .andExpect(jsonPath("$.url").value(baseUrl()))
                .andExpect(jsonPath("$.model").value(SERVER_MODEL))
                .andExpect(jsonPath("$.improveModel").value(""))
                .andExpect(jsonPath("$.improveModelEffective").value(SERVER_MODEL))
                .andExpect(jsonPath("$.apiKeyConfigured").value(true))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.settingsFile").value(settings.file().toString()))
                .andExpect(jsonPath("$.apiKey").doesNotExist())
                .andExpect(content().string(not(containsString(SERVER_API_KEY))));
    }

    @Test
    @DisplayName("saving settings normalizes the URL, persists them and applies them immediately")
    void settingsAreSavedAndPersisted() throws Exception {
        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"provider":"Groq","url":"%s/","model":"llama-3.1-70b","improveModel":""}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("Groq"))
                .andExpect(jsonPath("$.url").value(baseUrl()))
                .andExpect(jsonPath("$.model").value("llama-3.1-70b"))
                .andExpect(jsonPath("$.improveModelEffective").value("llama-3.1-70b"));

        String stored = readSettingsFile();
        assertThat(stored).contains("Groq", "llama-3.1-70b").doesNotContain(SERVER_API_KEY);

        // The translator page sees the new model right away.
        mockMvc.perform(get("/api/settings").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("llama-3.1-70b"));
    }

    @Test
    @DisplayName("a dedicated improve model is stored and reported as the effective one")
    void improveModelIsStored() throws Exception {
        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"provider":"Groq","url":"%s","model":"main-model","improveModel":"improve-model"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.improveModel").value("improve-model"))
                .andExpect(jsonPath("$.improveModelEffective").value("improve-model"));
    }

    @Test
    @DisplayName("a blank provider name falls back to \"Custom\"")
    void blankProviderBecomesCustom() throws Exception {
        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"url":"%s","model":"some-model"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("Custom"));
    }

    @Test
    @DisplayName("a whitespace-only provider name falls back to \"Custom\" as well")
    void whitespaceProviderBecomesCustom() throws Exception {
        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"provider":"   ","url":"%s","model":"some-model"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("Custom"));
    }

    @Test
    @DisplayName("an incomplete or invalid setting is rejected with 400")
    void invalidSettingsAreRejected() throws Exception {
        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"model\":\"some-model\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Base URL is required"));

        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"url\":\"" + baseUrl() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("model is required"));

        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"url\":\"ftp://example.com\",\"model\":\"m\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(ProviderClient.INVALID_URL));
    }

    @Test
    @DisplayName("whitespace-only values are rejected like missing ones")
    void blankValuesAreRejected() throws Exception {
        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"url\":\"   \",\"model\":\"m\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Base URL is required"));

        mockMvc.perform(post("/api/admin/settings").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"url\":\"" + baseUrl() + "\",\"model\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("model is required"));

        mockMvc.perform(post("/api/admin/provider/test").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"url\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Base URL is required"));

        mockMvc.perform(post("/api/admin/model/test").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("{\"url\":\"" + baseUrl() + "\",\"model\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("model is required"));
    }

    @Test
    @DisplayName("the provider connection test lists the models with the server key")
    void providerTestListsModels() throws Exception {
        stubModels("model-b", "model-a");

        mockMvc.perform(post("/api/admin/provider/test").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"provider":"Groq","url":"%s"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.provider").value("Groq"))
                .andExpect(jsonPath("$.url").value(baseUrl() + "/models"))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.models[0]").value("model-a"))
                .andExpect(jsonPath("$.models[1]").value("model-b"));

        provider.verify(getRequestedFor(urlEqualTo(MODELS_PATH))
                .withHeader("Authorization", equalTo("Bearer " + SERVER_API_KEY)));
    }

    @Test
    @DisplayName("the provider connection test surfaces a rejected key")
    void providerTestReportsRejectedKey() throws Exception {
        provider.stubFor(onGet(MODELS_PATH).willReturn(jsonResponse("""
                {"error":{"message":"Invalid key"}}""", 401)));

        mockMvc.perform(post("/api/admin/provider/test").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"url":"%s"}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error", containsString("Unauthorized")));
    }

    @Test
    @DisplayName("the model test sends one tiny translation and reports latency and reply")
    void modelTestSendsAProbe() throws Exception {
        stubChat("Guten Morgen");

        mockMvc.perform(post("/api/admin/model/test").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"provider":"Groq","url":"%s","model":"probe-model"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.model").value("probe-model"))
                .andExpect(jsonPath("$.reply").value("Guten Morgen"))
                .andExpect(jsonPath("$.prompt", containsString("Good morning")))
                .andExpect(jsonPath("$.latencyMs").isNumber());

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withHeader("Authorization", equalTo("Bearer " + SERVER_API_KEY))
                .withRequestBody(matchingJsonPath("$.model", equalTo("probe-model")))
                .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("60")))
                .withRequestBody(matchingJsonPath("$.messages[0].content", containing("Good morning"))));
    }

    @Test
    @DisplayName("the model test needs a model")
    void modelTestRequiresAModel() throws Exception {
        mockMvc.perform(post("/api/admin/model/test").with(admin())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"url":"%s"}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("model is required"));
    }

    private String readSettingsFile() throws IOException {
        return Files.readString(settings.file());
    }
}
