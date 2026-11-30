package com.example.translator.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;

@Configuration
public class SecurityConfig {
    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .authorizeHttpRequests(a -> a
                .requestMatchers("/css/**", "/js/**", "/error").permitAll()
                .anyRequest().authenticated()
            )
            // No login page: unauthenticated requests go straight to Google.
            .oauth2Login(Customizer.withDefaults())
            .exceptionHandling(e -> e.authenticationEntryPoint(
                new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/google")))
            .logout(l -> l.logoutSuccessUrl("/"))
            .csrf(c -> c.ignoringRequestMatchers("/api/**"));
        return http.build();
    }
}
