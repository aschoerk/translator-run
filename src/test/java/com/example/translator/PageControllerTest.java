package com.example.translator;

import com.example.translator.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * The three bookmarks ({@code /}, {@code /translate}, {@code /improve}) render the same template
 * with a different initial panel, and {@code /admin} is only rendered for allowed accounts.
 */
class PageControllerTest extends IntegrationTest {

    @Test
    @DisplayName("/ shows the signed-in user and the translate panel")
    void homeShowsTheSignedInUser() throws Exception {
        mockMvc.perform(get("/").with(user()))
                .andExpect(status().isOk())
                .andExpect(view().name("index"))
                .andExpect(model().attribute("mode", "translate"))
                .andExpect(model().attribute("email", USER_EMAIL))
                .andExpect(model().attribute("name", "Normal User"))
                .andExpect(model().attribute("admin", false))
                .andExpect(content().string(containsString(USER_EMAIL)))
                .andExpect(content().string(not(containsString("Administration"))));
    }

    @Test
    @DisplayName("/translate is a bookmarkable alias of /")
    void translateAliasUsesTranslateMode() throws Exception {
        mockMvc.perform(get("/translate").with(user()))
                .andExpect(status().isOk())
                .andExpect(view().name("index"))
                .andExpect(model().attribute("mode", "translate"));
    }

    @Test
    @DisplayName("/improve opens the improvement panel")
    void improvePageUsesImproveMode() throws Exception {
        mockMvc.perform(get("/improve").with(user()))
                .andExpect(status().isOk())
                .andExpect(view().name("index"))
                .andExpect(model().attribute("mode", "improve"));
    }

    @Test
    @DisplayName("an administrator additionally sees the link to /admin")
    void administratorSeesTheAdministrationLink() throws Exception {
        mockMvc.perform(get("/").with(admin()))
                .andExpect(status().isOk())
                .andExpect(model().attribute("admin", true))
                .andExpect(content().string(containsString("Administration")));
    }

    @Test
    @DisplayName("/admin renders the settings page with the settings file location")
    void adminPageIsServedToAdministrators() throws Exception {
        mockMvc.perform(get("/admin").with(admin()))
                .andExpect(status().isOk())
                .andExpect(view().name("admin"))
                .andExpect(model().attribute("email", ADMIN_EMAIL))
                .andExpect(model().attribute("settingsFile", settings.file().toString()))
                .andExpect(content().string(containsString(settings.file().toString())));
    }

    @Test
    @DisplayName("every entry of the comma separated allow-list is an administrator")
    void secondAdminIsAllowed() throws Exception {
        mockMvc.perform(get("/admin").with(signedIn(SECOND_ADMIN_EMAIL, "Second Admin")))
                .andExpect(status().isOk())
                .andExpect(view().name("admin"))
                .andExpect(model().attribute("email", SECOND_ADMIN_EMAIL));
    }

    @Test
    @DisplayName("the allow-list is case insensitive")
    void adminListIsCaseInsensitive() throws Exception {
        mockMvc.perform(get("/admin").with(signedIn(ADMIN_EMAIL.toUpperCase(), "Shouting Admin")))
                .andExpect(status().isOk())
                .andExpect(view().name("admin"));
    }

    @Test
    @DisplayName("the login failure page explains an empty session instead of looping")
    void loginFailedPageWithoutFailure() throws Exception {
        mockMvc.perform(get("/login-failed"))
                .andExpect(status().isOk())
                .andExpect(view().name("login-failed"))
                .andExpect(model().attribute("failure", false))
                .andExpect(content().string(containsString("No failure is recorded in this session")))
                .andExpect(content().string(containsString("/login/oauth2/code/google")));
    }
}
