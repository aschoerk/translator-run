package com.example.translator.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

@Configuration
public class SecurityConfig {
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, Admins admins,
                                           AuthenticationEntryPoint googleEntryPoint,
                                           AuthenticationSuccessHandler oauth2SuccessHandler,
                                           AuthenticationFailureHandler oauth2FailureHandler,
                                           AccessDeniedHandler accessDeniedHandler) throws Exception {
        // The administration page and its API are limited to translator.admin.emails.
        // Unauthenticated users still get redirected to Google by the entry point below.
        AuthorizationManager<RequestAuthorizationContext> adminOnly =
                (authentication, context) -> new AuthorizationDecision(admins.isAdmin(authentication.get()));

        http
            .authorizeHttpRequests(a -> a
                .requestMatchers("/css/**", "/js/**", "/error", "/favicon.ico").permitAll()
                // Google handshake + the page that explains a failed login must stay public,
                // otherwise the failure redirect loops straight back to Google.
                .requestMatchers("/oauth2/**", "/login/**", LoginMonitoring.FAILURE_PATH).permitAll()
                .requestMatchers("/admin", "/admin/**", "/api/admin/**").access(adminOnly)
                .anyRequest().authenticated()
            )
            // No login page: unauthenticated requests go straight to Google.
            .oauth2Login(o -> o
                .successHandler(oauth2SuccessHandler)
                .failureHandler(oauth2FailureHandler))
            .exceptionHandling(e -> e
                .authenticationEntryPoint(googleEntryPoint)
                .accessDeniedHandler(accessDeniedHandler))
            .logout(l -> l.logoutSuccessUrl("/"))
            .csrf(c -> c.ignoringRequestMatchers("/api/**"));
        return http.build();
    }
}
