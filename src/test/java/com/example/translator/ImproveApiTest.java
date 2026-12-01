package com.example.translator;

import com.example.translator.service.CheapSettingsStore.Settings;
import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code POST /api/improve}: grammar/style improvement, and which model the server provider
 * contributes (the dedicated improve model, else the translation model).
 */
class ImproveApiTest extends IntegrationTest {

    @Test
    @DisplayName("without an improve model the translation model is used")
    void translationModelIsTheImproveFallback() throws Exception {
        stubChat("Der bessere Text.");

        mockMvc.perform(post("/api/improve").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"text":"der bessere text","lang":"German"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.improvement").value("Der bessere Text."));

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withHeader("Authorization", equalTo("Bearer " + SERVER_API_KEY))
                .withRequestBody(matchingJsonPath("$.model", equalTo(SERVER_MODEL)))
                .withRequestBody(matchingJsonPath("$.messages[0].content",
                        containing("Improve the following German text.")))
                .withRequestBody(matchingJsonPath("$.messages[0].content",
                        containing("Return only the improved text, no explanation")))
                .withRequestBody(matchingJsonPath("$.messages[0].content", containing("der bessere text"))));
    }

    @Test
    @DisplayName("a dedicated improve model is used when the administrator chose one")
    void dedicatedImproveModelWins() throws Exception {
        settings.save(new Settings(SERVER_PROVIDER, baseUrl(), SERVER_MODEL, "improve-model"));
        stubChat("Better text.");

        mockMvc.perform(post("/api/improve").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"text":"better text","lang":"English"}"""))
                .andExpect(status().isOk());

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withRequestBody(matchingJsonPath("$.model", equalTo("improve-model"))));
    }

    @Test
    @DisplayName("without a language the prompt stays language neutral")
    void blankLanguageIsAllowed() throws Exception {
        stubChat("Better text.");

        mockMvc.perform(post("/api/improve").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"text":"better text"}"""))
                .andExpect(status().isOk());

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withRequestBody(matchingJsonPath("$.messages[0].content",
                        containing("Improve the following text. Correct grammar"))));
    }

    @Test
    @DisplayName("the caller's own provider is used with the caller's key")
    void ownProviderIsUsed() throws Exception {
        stubChat("Better text.");

        mockMvc.perform(post("/api/improve").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"source":"own","providerUrl":"%s","apiKey":"own-key","model":"own-improve-model",
                                 "text":"better text","lang":"English"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.improvement").value("Better text."));

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withHeader("Authorization", equalTo("Bearer own-key"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("own-improve-model"))));
    }

    @Test
    @DisplayName("the same provider invariants hold for /improve")
    void serverSourceRejectsCallerFields() throws Exception {
        mockMvc.perform(post("/api/improve").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"source":"server","apiKey":"stolen","text":"text","lang":"English"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("server provider is fixed")));
    }

    @Test
    @DisplayName("without a configured server provider /improve answers 503")
    void missingServerProviderIsServiceUnavailable() throws Exception {
        settings.save(new Settings("", "", "", ""));

        mockMvc.perform(post("/api/improve").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"text":"text","lang":"English"}"""))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error", containsString("No provider configured on the server")));
    }
}
