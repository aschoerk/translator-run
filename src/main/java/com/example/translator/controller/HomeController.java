package com.example.translator.controller;

import com.example.translator.config.Admins;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The translator page. Both entries render the same template and only differ in which panel is
 * shown first, so {@code /translate} and {@code /improve} are stable, bookmarkable URLs.
 */
@Controller
public class HomeController {
    /** Panel shown when no specific one was requested. */
    private static final String MODE_TRANSLATE = "translate";
    private static final String MODE_IMPROVE = "improve";

    private final Admins admins;

    public HomeController(Admins admins) {
        this.admins = admins;
    }

    @GetMapping({"/", "/translate"})
    public String translate(@AuthenticationPrincipal OAuth2User user, Model model) {
        return page(MODE_TRANSLATE, user, model);
    }

    @GetMapping("/improve")
    public String improve(@AuthenticationPrincipal OAuth2User user, Model model) {
        return page(MODE_IMPROVE, user, model);
    }

    private String page(String mode, OAuth2User user, Model model) {
        // Reaching this page implies an authenticated session (security redirects otherwise).
        if (user != null) {
            model.addAttribute("name", user.getAttribute("name"));
            model.addAttribute("email", user.getAttribute("email"));
            model.addAttribute("admin", admins.isAdmin(user));
        }
        model.addAttribute("mode", mode);
        return "index";
    }
}
