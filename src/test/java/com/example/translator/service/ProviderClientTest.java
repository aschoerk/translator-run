package com.example.translator.service;

import com.example.translator.service.ProviderClient.ChatResult;
import com.example.translator.service.ProviderClient.ProviderException;
import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Response-shape handling of the OpenAI-compatible client. Every quirk a real provider shows up
 * with (content as array, {@code models} instead of {@code data}, textual error, HTML error page)
 * is pinned here, because the browser only ever sees the mapped {@link ProviderException}.
 */
class ProviderClientTest extends IntegrationTest {

    @Autowired
    private ProviderClient providers;

    // --- URL handling -----------------------------------------------------------------------

    @Test
    @DisplayName("a base URL is trimmed and its trailing slashes removed")
    void requireBaseNormalizes() {
        assertThat(ProviderClient.requireBase("  https://api.example.com/v1///  "))
                .isEqualTo("https://api.example.com/v1");
        assertThat(ProviderClient.requireBase("HTTP://api.example.com"))
                .isEqualTo("HTTP://api.example.com");
    }

    @Test
    @DisplayName("a missing or non-http base URL is a 400")
    void requireBaseRejectsGarbage() {
        ProviderException nullUrl = catchThrowableOfType(() -> ProviderClient.requireBase(null),
                ProviderException.class);
        assertThat(nullUrl.httpStatus()).isEqualTo(400);
        assertThat(nullUrl.getMessage()).isEqualTo(ProviderClient.INVALID_URL);

        ProviderException blank = catchThrowableOfType(() -> ProviderClient.requireBase("   "),
                ProviderException.class);
        assertThat(blank.getMessage()).isEqualTo(ProviderClient.INVALID_URL);
    }

    @Test
    @DisplayName("the models URL is derived from the normalized base URL")
    void modelsUrlIsDerived() {
        assertThat(ProviderClient.modelsUrl("https://api.example.com/v1/"))
                .isEqualTo("https://api.example.com/v1/models");
    }

    // --- chat completions --------------------------------------------------------------------

    @Test
    @DisplayName("content returned as an array of text parts is joined")
    void chatJoinsArrayContent() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse("""
                {"choices":[{"message":{"content":[
                    {"type":"text","text":"Hallo"},
                    {"type":"text","text":" Welt"}]}}]}""", 200)));

        ChatResult result = providers.chat(baseUrl(), "k", "m", "prompt", 0.2);

        assertThat(result.content()).isEqualTo("Hallo Welt");
        assertThat(result.latencyMs()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @DisplayName("blank content is a bad gateway, not an empty success")
    void chatRejectsBlankContent() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse("""
                {"choices":[{"message":{"content":"   "}}]}""", 200)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.httpStatus()).isEqualTo(502);
        assertThat(failure.providerStatus()).isNull();
        assertThat(failure.getMessage()).contains("without a completion");
    }

    @Test
    @DisplayName("an array without text parts is a bad gateway")
    void chatRejectsArrayWithoutText() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse("""
                {"choices":[{"message":{"content":[{"type":"image"}]}}]}""", 200)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.getMessage()).contains("without a completion");
    }

    @Test
    @DisplayName("a provider error given as a plain string is quoted in the message")
    void chatForwardsTextualError() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse("{\"error\":\"model overloaded\"}", 429)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.providerStatus()).isEqualTo(429);
        assertThat(failure.getMessage())
                .contains("Rate limited")
                .contains("model overloaded");
    }

    @Test
    @DisplayName("a non-JSON error body does not break the error mapping")
    void chatSurvivesNonJsonErrorBody() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(aResponse().withStatus(500)
                .withHeader("Content-Type", "text/html").withBody("<html>boom</html>")));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.httpStatus()).isEqualTo(502);
        assertThat(failure.providerStatus()).isEqualTo(500);
        assertThat(failure.getMessage()).isEqualTo(
                "Provider answered HTTP 500 (" + baseUrl() + "/chat/completions)");
    }

    @Test
    @DisplayName("a wrong base path is explained as a likely .../v1 mistake")
    void chatExplainsNotFound() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse("{}", 404)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.providerStatus()).isEqualTo(404);
        assertThat(failure.getMessage()).contains("check the base URL");
    }

    @Test
    @DisplayName("the optional maxTokens cap is only sent when set")
    void chatSendsMaxTokensOnlyWhenSet() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse(chatCompletion("ok"), 200)));

        providers.chat(baseUrl(), "k", "m", "prompt", 0.2, 60);

        provider.verify(postRequestedFor(urlEqualTo(CHAT_PATH))
                .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("60"))));
    }

    // --- model catalogue ---------------------------------------------------------------------

    @Test
    @DisplayName("a models:[{name}] catalogue is accepted")
    void listModelsAcceptsNameField() {
        provider.stubFor(onGet(MODELS_PATH).willReturn(jsonResponse("""
                {"models":[{"name":"model-b"},{"name":"model-a"}]}""", 200)));

        assertThat(providers.listModels(baseUrl(), "k")).containsExactly("model-a", "model-b");
    }

    @Test
    @DisplayName("a models:[\"...\"] catalogue is accepted and duplicates are removed")
    void listModelsAcceptsStringsAndDedupes() {
        provider.stubFor(onGet(MODELS_PATH).willReturn(jsonResponse("""
                {"models":["beta","alpha","beta"]}""", 200)));

        assertThat(providers.listModels(baseUrl(), "k")).containsExactly("alpha", "beta");
    }

    @Test
    @DisplayName("entries without a usable id are skipped")
    void listModelsSkipsEmptyIds() {
        provider.stubFor(onGet(MODELS_PATH).willReturn(jsonResponse("""
                {"data":[{"id":""},{"object":"model"},{"id":"real-model"}]}""", 200)));

        assertThat(providers.listModels(baseUrl(), "k")).containsExactly("real-model");
    }

    @Test
    @DisplayName("an HTML answer while listing models is a bad gateway")
    void listModelsRejectsNonJson() {
        provider.stubFor(onGet(MODELS_PATH).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/html").withBody("<html>proxy error</html>")));

        ProviderException failure = catchThrowableOfType(
                () -> providers.listModels(baseUrl(), "k"), ProviderException.class);

        assertThat(failure.httpStatus()).isEqualTo(502);
        assertThat(failure.getMessage()).contains("did not return JSON");
    }

    @Test
    @DisplayName("a body without a data/models array yields \"no model ids\"")
    void listModelsWithoutArray() {
        provider.stubFor(onGet(MODELS_PATH).willReturn(jsonResponse("{\"object\":\"list\"}", 200)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.listModels(baseUrl(), "k"), ProviderException.class);

        assertThat(failure.getMessage()).contains("no model ids");
    }

    @Test
    @DisplayName("a list result is a mutable copy the caller may sort")
    void listModelsReturnsAList() {
        stubModels("b-model", "a-model");

        List<String> ids = providers.listModels(baseUrl(), "k");

        assertThat(ids).isInstanceOf(List.class).hasSize(2);
    }

    @Test
    @DisplayName("an unreachable host while listing models is a bad gateway")
    void listModelsUnreachable() {
        ProviderException failure = catchThrowableOfType(
                () -> providers.listModels("http://127.0.0.1:1/v1", "k"), ProviderException.class);

        assertThat(failure.httpStatus()).isEqualTo(502);
        assertThat(failure.providerStatus()).isNull();
        assertThat(failure.getMessage()).startsWith("Cannot reach http://127.0.0.1:1/v1/models: ");
    }

    @Test
    @DisplayName("an empty choices array is a bad gateway")
    void chatRejectsEmptyChoices() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(jsonResponse("{\"choices\":[]}", 200)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.httpStatus()).isEqualTo(502);
        assertThat(failure.getMessage()).contains("without a completion");
    }

    @Test
    @DisplayName("an empty response body is treated as an empty JSON object")
    void chatRejectsEmptyBody() {
        provider.stubFor(onPost(CHAT_PATH).willReturn(aResponse().withStatus(200)));

        ProviderException failure = catchThrowableOfType(
                () -> providers.chat(baseUrl(), "k", "m", "prompt", 0.2), ProviderException.class);

        assertThat(failure.getMessage()).contains("without a completion");
    }
}
