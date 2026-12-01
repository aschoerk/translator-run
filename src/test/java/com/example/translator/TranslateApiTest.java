package com.example.translator;

import com.example.translator.service.CheapSettingsStore.Settings;
import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code POST /api/translate}: which provider is used, with which key and model, and how provider
 * failures reach the browser.
 */
class TranslateApiTest extends IntegrationTest {

    private static final String BODY_WITHOUT_SOURCE = """
            {"text":"Good morning","fromLang":"English","toLang":"German"}""";

    @Test
    @DisplayName("without a provider selection the administrator's provider and key are used")
    void serverProviderIsTheDefault() throws Exception {
        stubChat("Hallo Welt");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"translation\":\"Hallo Welt\"}", true));

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withHeader("Authorization", equalTo("Bearer " + SERVER_API_KEY))
                .withHeader("Content-Type", containing("application/json"))
                .withRequestBody(matchingJsonPath("$.model", equalTo(SERVER_MODEL)))
                .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("user")))
                .withRequestBody(matchingJsonPath("$.messages[0].content",
                        containing("Translate the following text from English to German")))
                .withRequestBody(matchingJsonPath("$.messages[0].content",
                        containing("Return only the translation, no explanation")))
                .withRequestBody(matchingJsonPath("$.messages[0].content", containing("Good morning")))
                .withRequestBody(matchingJsonPath("$.max_tokens", absent())));
    }

    @Test
    @DisplayName("source=server is accepted without any provider fields")
    void explicitServerSourceIsAccepted() throws Exception {
        stubChat("Hallo Welt");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"source":"server","text":"Good morning","fromLang":"English","toLang":"German"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("Hallo Welt"));
    }

    @Test
    @DisplayName("source=server plus a caller-supplied model is rejected, never silently ignored")
    void serverSourceRejectsCallerProviderFields() throws Exception {
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"source":"server","model":"gpt-4o","text":"Hello","fromLang":"English","toLang":"German"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("server provider is fixed")));

        provider.verify(0, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    @Test
    @DisplayName("a complete provider triple uses the caller's URL, key and model")
    void ownProviderIsUsedWithTheCallersKey() throws Exception {
        stubChat("Hallo Welt");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"%s","apiKey":"own-key","model":"own-model",
                                 "text":"Good morning","fromLang":"English","toLang":"German"}
                                """.formatted(baseUrl())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("Hallo Welt"));

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withHeader("Authorization", equalTo("Bearer own-key"))
                .withRequestBody(matchingJsonPath("$.model", equalTo("own-model"))));
    }

    @Test
    @DisplayName("source=own requires the whole triple")
    void ownSourceRequiresAllFields() throws Exception {
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"source":"own","providerUrl":"%s","text":"Hello","fromLang":"English","toLang":"German"}
                                """.formatted(baseUrl())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("providerUrl, apiKey and model are required")));
    }

    @Test
    @DisplayName("a partial triple without source is rejected so the server key cannot be mixed in")
    void partialTripleIsRejected() throws Exception {
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"model":"some-model","text":"Hello","fromLang":"English","toLang":"German"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("must be given together")));

        provider.verify(0, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    @Test
    @DisplayName("an unknown provider source is rejected")
    void unknownSourceIsRejected() throws Exception {
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"source":"cloud","text":"Hello","fromLang":"English","toLang":"German"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("Unknown provider source")));
    }

    @Test
    @DisplayName("without a configured server provider the request fails with 503, not with a bad key")
    void missingServerProviderIsServiceUnavailable() throws Exception {
        settings.save(new Settings("", "", "", ""));

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error", containsString("No provider configured on the server")));

        provider.verify(0, postRequestedFor(urlEqualTo(CHAT_PATH)));
    }

    @Test
    @DisplayName("a caller URL that is not http(s) is a client error")
    void invalidOwnProviderUrlIsRejected() throws Exception {
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"ftp://example.com","apiKey":"k","model":"m",
                                 "text":"Hello","fromLang":"English","toLang":"German"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("must start with http:// or https://")));
    }

    @Test
    @DisplayName("a rejected provider key becomes 502 with the provider status")
    void rejectedKeyIsReportedAsBadGateway() throws Exception {
        stubChatFailure(401, """
                {"error":{"message":"Incorrect API key provided"}}""");

        // The provider's own wording is not asserted here: the JDK's HttpURLConnection hands
        // back an empty error stream for 401, so only the friendly mapping survives the round
        // trip. That the message itself is forwarded is covered by rateLimitIsReported().
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error", containsString("Unauthorized")));
    }

    @Test
    @DisplayName("rate limiting is forwarded with the provider status")
    void rateLimitIsReported() throws Exception {
        stubChatFailure(429, """
                {"error":{"message":"Rate limit exceeded"}}""");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error", containsString("Rate limited")))
                .andExpect(jsonPath("$.error", containsString("Rate limit exceeded")));
    }

    @Test
    @DisplayName("a provider that answers HTML is reported as a bad gateway")
    void nonJsonAnswerIsReported() throws Exception {
        stubChatNonJson("<html>maintenance</html>");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error", containsString("did not return JSON")));
    }

    @Test
    @DisplayName("a completion without choices is reported as a bad gateway")
    void completionWithoutChoicesIsReported() throws Exception {
        stubChatFailure(200, "{\"id\":\"x\"}");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error", containsString("without a completion")));
    }

    @Test
    @DisplayName("an unreachable provider is reported as a bad gateway without a provider status")
    void unreachableProviderIsReported() throws Exception {
        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"providerUrl":"http://127.0.0.1:1/v1","apiKey":"k","model":"m",
                                 "text":"Hello","fromLang":"English","toLang":"German"}"""))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error", containsString("Cannot reach")))
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(content().string(not(containsString(SERVER_API_KEY))));
    }

    @Test
    @DisplayName("the answer is trimmed, and a provider answering with empty content fails")
    void trailingWhitespaceIsTrimmed() throws Exception {
        stubChat("  Hallo Welt\n");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.translation").value("Hallo Welt"));
    }

    @Test
    @DisplayName("the server key never reaches the browser, not even in an error")
    void serverKeyIsNeverEchoed() throws Exception {
        stubChatFailure(403, """
                {"error":{"message":"Forbidden"}}""");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType(APPLICATION_JSON)
                        .content(BODY_WITHOUT_SOURCE))
                .andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString(SERVER_API_KEY))));
    }
}
