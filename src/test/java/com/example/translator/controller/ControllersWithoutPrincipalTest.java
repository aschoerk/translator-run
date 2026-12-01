package com.example.translator.controller;

import com.example.translator.config.Admins;
import com.example.translator.service.CheapSettingsStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ui.ExtendedModelMap;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The page controllers tolerate a missing principal (they only add the user attributes when one
 * is present). Security normally makes that impossible, but the code is written defensively and
 * the fallback is what a misconfigured chain would hit.
 */
class ControllersWithoutPrincipalTest {

    @TempDir
    Path directory;

    private final HomeController home = new HomeController(new Admins("admin@example.com"));

    @Test
    @DisplayName("/translate without a principal still renders the translate panel")
    void homeWithoutPrincipal() {
        ExtendedModelMap model = new ExtendedModelMap();

        assertThat(home.translate(null, model)).isEqualTo("index");
        assertThat(model.get("mode")).isEqualTo("translate");
        assertThat(model).doesNotContainKeys("email", "name", "admin");
    }

    @Test
    @DisplayName("/improve without a principal still renders the improve panel")
    void improveWithoutPrincipal() {
        ExtendedModelMap model = new ExtendedModelMap();

        assertThat(home.improve(null, model)).isEqualTo("index");
        assertThat(model.get("mode")).isEqualTo("improve");
        assertThat(model).doesNotContainKeys("email", "name", "admin");
    }

    @Test
    @DisplayName("/admin without a principal still reports the settings file")
    void adminWithoutPrincipal() {
        CheapSettingsStore store = new CheapSettingsStore(
                directory.resolve("settings.json").toString(), "", "", "", "");
        ExtendedModelMap model = new ExtendedModelMap();

        assertThat(new AdminController(store).admin(null, model)).isEqualTo("admin");
        assertThat(model.get("settingsFile")).isEqualTo(store.file().toString());
        assertThat(model).doesNotContainKeys("email", "name");
    }
}
