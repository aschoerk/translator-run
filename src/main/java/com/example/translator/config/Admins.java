package com.example.translator.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Decides who may use the administration page. The allow-list comes from
 * {@code translator.admin.emails} (comma separated, case-insensitive) so it can be changed per
 * deployment without touching code.
 */
@Component
public class Admins {
    private final Set<String> emails;

    public Admins(@Value("${translator.admin.emails:}") String configured) {
        this.emails = Arrays.stream(configured.split(","))
                .map(String::trim)
                .filter(email -> !email.isEmpty())
                .map(email -> email.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    public Set<String> emails() {
        return emails;
    }

    public boolean isAdmin(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && isAdmin(authentication.getPrincipal());
    }

    public boolean isAdmin(Object principal) {
        String email = emailOf(principal);
        return email != null && emails.contains(email.toLowerCase(Locale.ROOT));
    }

    /** Google exposes the (verified) address as the {@code email} claim of the OAuth2/OIDC user. */
    public static String emailOf(Object principal) {
        if (principal instanceof OAuth2User user) {
            Object email = user.getAttribute("email");
            return email == null ? null : email.toString();
        }
        return null;
    }
}
