package com.example.translator.controller;

import com.example.translator.config.Admins;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class HomeController {
    private final Admins admins;

    public HomeController(Admins admins) {
        this.admins = admins;
    }

    @GetMapping("/")
    public String index(@AuthenticationPrincipal OAuth2User user, Model model) {
        // Reaching this page implies an authenticated session (security redirects otherwise).
        if (user != null) {
            model.addAttribute("name", user.getAttribute("name"));
            model.addAttribute("email", user.getAttribute("email"));
            model.addAttribute("admin", admins.isAdmin(user));
        }
        return "index";
    }
}
