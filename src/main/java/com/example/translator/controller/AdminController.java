package com.example.translator.controller;

import com.example.translator.service.CheapSettingsStore;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the administration page. Access is restricted to {@code translator.admin.emails}
 * in {@code SecurityConfig}; everyone else gets a 403.
 */
@Controller
public class AdminController {
    private final CheapSettingsStore store;

    public AdminController(CheapSettingsStore store) {
        this.store = store;
    }

    @GetMapping("/admin")
    public String admin(@AuthenticationPrincipal OAuth2User user, Model model) {
        if (user != null) {
            model.addAttribute("name", user.getAttribute("name"));
            model.addAttribute("email", user.getAttribute("email"));
        }
        model.addAttribute("settingsFile", store.file().toString());
        return "admin";
    }
}
