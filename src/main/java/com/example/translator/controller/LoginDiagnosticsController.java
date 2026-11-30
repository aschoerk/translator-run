package com.example.translator.controller;

import com.example.translator.config.LoginMonitoring;
import com.example.translator.config.LoginMonitoring.LoginFailure;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Public page that explains the last failed Google login. Replaces the usual
 * {@code /login?error} redirect, which in this app has no page behind it and therefore
 * loops back to Google without ever showing the reason.
 */
@Controller
public class LoginDiagnosticsController {
    private static final Logger log = LoggerFactory.getLogger(LoginDiagnosticsController.class);

    @GetMapping(LoginMonitoring.FAILURE_PATH)
    public String loginFailed(HttpServletRequest request, Model model) {
        HttpSession session = request.getSession(false);
        Object stored = session == null ? null : session.getAttribute(LoginMonitoring.FAILURE_SESSION_KEY);

        model.addAttribute("failure", stored instanceof LoginFailure);
        if (stored instanceof LoginFailure failure) {
            model.addAttribute("at", failure.at());
            model.addAttribute("errorCode", failure.errorCode());
            model.addAttribute("description", failure.description());
            model.addAttribute("errorUri", failure.errorUri());
            model.addAttribute("exception", failure.exception());
            model.addAttribute("rootCause", failure.rootCause());
            model.addAttribute("requestUri", failure.requestUri());
        }
        model.addAttribute("redirectUri", LoginMonitoring.googleRedirectUri(request));
        log.debug("Serving login failure page (recorded={})", stored instanceof LoginFailure);
        return "login-failed";
    }

    /** Alias so a stale {@code /login?error} link shows the diagnosis instead of another loop. */
    @GetMapping("/login")
    public String login() {
        return "redirect:" + LoginMonitoring.FAILURE_PATH;
    }
}
