package com.example.translator.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The allow-list is the only thing that protects {@code /admin}, so its parsing and its
 * behaviour for "no principal", "anonymous" and "not a Google user" matter.
 */
class AdminsTest {

    @Test
    @DisplayName("the list is trimmed, blank entries are dropped and matching is case-insensitive")
    void listIsParsedLeniently() {
        Admins admins = new Admins("  Admin@Example.com , ,second@example.com,  ");

        assertThat(admins.emails()).containsExactlyInAnyOrder("admin@example.com", "second@example.com");
        assertThat(admins.isAdmin(principal("Admin@Example.COM"))).isTrue();
        assertThat(admins.isAdmin(principal("second@example.com"))).isTrue();
        assertThat(admins.isAdmin(principal("stranger@example.com"))).isFalse();
    }

    @Test
    @DisplayName("an empty configuration means nobody is an administrator")
    void emptyListDeniesEveryone() {
        Admins admins = new Admins("");

        assertThat(admins.emails()).isEmpty();
        assertThat(admins.isAdmin(principal("admin@example.com"))).isFalse();
    }

    @Test
    @DisplayName("no authentication, unauthenticated or non-OAuth2 principals are never admins")
    void foreignPrincipalsAreNeverAdmins() {
        Admins admins = new Admins("admin@example.com");

        assertThat(admins.isAdmin((org.springframework.security.core.Authentication) null)).isFalse();
        assertThat(admins.isAdmin(UsernamePasswordAuthenticationToken.unauthenticated("admin@example.com", "x")))
                .isFalse();
        assertThat(admins.isAdmin(new UsernamePasswordAuthenticationToken(
                "admin@example.com", "x", List.of())))
                .as("a String principal carries no Google email claim")
                .isFalse();
        assertThat(admins.isAdmin(principal(null))).isFalse();
    }

    @Test
    @DisplayName("the email claim of an OAuth2 principal is what counts, nothing else")
    void oauth2EmailIsUsed() {
        Admins admins = new Admins("admin@example.com");
        OAuth2AuthenticationToken token = new OAuth2AuthenticationToken(
                principal("admin@example.com"), List.of(), "google");

        assertThat(admins.isAdmin(token)).isTrue();
        assertThat(Admins.emailOf(token.getPrincipal())).isEqualTo("admin@example.com");
    }

    @Test
    @DisplayName("emailOf only understands OAuth2 users")
    void emailOfIsTolerant() {
        assertThat(Admins.emailOf(null)).isNull();
        assertThat(Admins.emailOf("plain-string")).isNull();
    }

    private static DefaultOAuth2User principal(String email) {
        Map<String, Object> attributes = email == null
                ? Map.of("sub", "1234", "name", "Someone")
                : Map.of("sub", "1234", "name", "Someone", "email", email);
        return new DefaultOAuth2User(List.of(), attributes, "sub");
    }
}
