package com.example.translator;

import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Who may reach what: the Google entry point instead of a login form, the admin allow-list and
 * the public paths that keep a failed login from looping.
 */
class SecurityAccessTest extends IntegrationTest {

    @Test
    @DisplayName("an anonymous visitor is redirected to Google, not to a login form")
    void anonymousIsRedirectedToGoogle() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", endsWith("/oauth2/authorization/google")));
    }

    @Test
    @DisplayName("an anonymous API call is redirected to Google instead of answering 401")
    void anonymousApiCallIsRedirectedToGoogle() throws Exception {
        mockMvc.perform(post("/api/translate").contentType("application/json").content("{}"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", endsWith("/oauth2/authorization/google")));
    }

    @Test
    @DisplayName("/login-failed is public, otherwise a failed login would redirect forever")
    void loginFailedPageIsPublic() throws Exception {
        mockMvc.perform(get("/login-failed"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("a stale /login?error link ends up on the diagnostics page")
    void loginAliasRedirectsToDiagnosticsPage() throws Exception {
        mockMvc.perform(get("/login").param("error", "invalid_state_parameter"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", endsWith("/login-failed")));
    }

    @Test
    @DisplayName("static resources are served without authentication")
    void staticResourcesArePublic() throws Exception {
        mockMvc.perform(get("/css/app.css"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/favicon.ico"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("/admin is forbidden for a signed-in user that is not on the allow-list")
    void adminPageIsForbiddenForNormalUsers() throws Exception {
        mockMvc.perform(get("/admin").with(user()))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("the admin API is forbidden for a signed-in user that is not on the allow-list")
    void adminApiIsForbiddenForNormalUsers() throws Exception {
        mockMvc.perform(get("/api/admin/settings").with(user()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/settings").with(user())
                        .contentType("application/json")
                        .content("{\"url\":\"" + baseUrl() + "\",\"model\":\"m\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("CSRF protection is off for /api so the page can post JSON without a token")
    void apiIsExemptFromCsrf() throws Exception {
        stubChat("Hallo Welt");

        mockMvc.perform(post("/api/translate").with(user())
                        .contentType("application/json")
                        .content("{\"text\":\"Hello world\",\"fromLang\":\"English\",\"toLang\":\"German\"}"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"translation\":\"Hallo Welt\"}", true));
    }
}
