package com.example.translator;

import com.example.translator.service.CheapSettingsStore.Settings;
import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/settings} (what the translator page may offer without any secret) and
 * {@code POST /api/models} (the caller's own provider connection test).
 */
class ProviderApiTest extends IntegrationTest {

    @Test
    @DisplayName("/api/settings describes the server provider without leaking the key")
    void settingsDescribeTheServerProvider() throws Exception {
        mockMvc.perform(get("/api/settings").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.provider").value(SERVER_PROVIDER))
                .andExpect(jsonPath("$.url").value(baseUrl()))
                .andExpect(jsonPath("$.model").value(SERVER_MODEL))
                // no dedicated improve model configured -> same as the translation model
                .andExpect(jsonPath("$.improveModel").value(SERVER_MODEL))
                .andExpect(jsonPath("$.reason").value(nullValue()))
                .andExpect(jsonPath("$.apiKey").doesNotExist())
                .andExpect(content().string(not(containsString(SERVER_API_KEY))));
    }

    @Test
    @DisplayName("/api/settings reports why an incomplete server provider is not offered")
    void settingsExplainMissingConfiguration() throws Exception {
        settings.save(new Settings("", "", "", ""));

        mockMvc.perform(get("/api/settings").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.provider").value(""))
                .andExpect(jsonPath("$.url").value(""))
                .andExpect(jsonPath("$.reason").value("no provider URL configured"));
    }

    @Test
    @DisplayName("a missing model is reported as its own reason")
    void settingsExplainMissingModel() throws Exception {
        settings.save(new Settings(SERVER_PROVIDER, baseUrl(), "", ""));

        mockMvc.perform(get("/api/settings").with(user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(false))
                .andExpect(jsonPath("$.reason").value("no model selected"));
    }

    @Test
    @DisplayName("/api/models lists the caller's models, sorted")
    void modelsAreListedAndSorted() throws Exception {
        stubModels("zeta-model", "alpha-model");

        mockMvc.perform(post("/api/models").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"%s","apiKey":"my-key"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.url").value(baseUrl() + "/models"))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.models[0]").value("alpha-model"))
                .andExpect(jsonPath("$.models[1]").value("zeta-model"));

        provider.verify(getRequestedFor(urlEqualTo(MODELS_PATH))
                .withHeader("Authorization", equalTo("Bearer my-key"))
                .withHeader("Accept", containing("application/json")));
    }

    @Test
    @DisplayName("/api/models requires a URL and a key")
    void modelsRequireUrlAndKey() throws Exception {
        mockMvc.perform(post("/api/models").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"%s"}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("providerUrl and apiKey required"));
    }

    @Test
    @DisplayName("/api/models treats a whitespace-only key like a missing one")
    void modelsRejectBlankKey() throws Exception {
        mockMvc.perform(post("/api/models").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"%s","apiKey":"   "}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("providerUrl and apiKey required"));
    }

    @Test
    @DisplayName("/api/models rejects a blank URL before any request is made")
    void modelsRejectBlankUrl() throws Exception {
        mockMvc.perform(post("/api/models").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"  ","apiKey":"my-key"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("providerUrl and apiKey required"));

        provider.verify(0, getRequestedFor(urlEqualTo(MODELS_PATH)));
    }

    @Test
    @DisplayName("a rejected key while listing models becomes 502 with the provider status")
    void modelListingReportsRejectedKey() throws Exception {
        provider.stubFor(onGet(MODELS_PATH).willReturn(jsonResponse("""
                {"error":{"message":"Invalid API key"}}""", 401)));

        mockMvc.perform(post("/api/models").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"%s","apiKey":"wrong"}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error", containsString("Unauthorized")));
    }

    @Test
    @DisplayName("an empty model catalogue is a bad gateway, not an empty success")
    void emptyModelCatalogueIsReported() throws Exception {
        stubModels();

        mockMvc.perform(post("/api/models").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"%s","apiKey":"my-key"}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error", containsString("no model ids")));
    }
}
