package com.java.bankrecon.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Secures the internal API endpoint using a shared service token.
 * Django sends: Authorization: Token <DJANGO_INTERNAL_SERVICE_TOKEN>
 * We verify that it matches the configured token before allowing access.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Value("${django.internal.service-token}")
    private String expectedToken;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session ->
                    session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                    .anyRequest().authenticated())
            .addFilterBefore(new ServiceTokenFilter(expectedToken),
                    UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * Validates the Authorization: Token <value> header on every request.
     */
    static class ServiceTokenFilter extends OncePerRequestFilter {

        private static final Logger log = LoggerFactory.getLogger(ServiceTokenFilter.class);

        private final String expectedToken;

        ServiceTokenFilter(String expectedToken) {
            this.expectedToken = expectedToken;
            log.info("ServiceTokenFilter initialized — expectedToken length={}, blank={}",
                    expectedToken == null ? -1 : expectedToken.length(),
                    expectedToken == null || expectedToken.isBlank());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request,
                                        HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            boolean matched = false;
            if (header != null && header.startsWith("Token ")) {
                String token = header.substring(6).trim();
                matched = token.equals(expectedToken);
                log.info("Auth check on {} — headerPresent=true, providedLength={}, expectedLength={}, matched={}",
                        request.getRequestURI(), token.length(),
                        expectedToken == null ? -1 : expectedToken.length(), matched);
                if (matched) {
                    UsernamePasswordAuthenticationToken auth =
                            new UsernamePasswordAuthenticationToken(
                                    "django-service", null,
                                    List.of(new SimpleGrantedAuthority("ROLE_SERVICE")));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                }
            } else {
                log.info("Auth check on {} — headerPresent={}, startsWithToken={}",
                        request.getRequestURI(), header != null,
                        header != null && header.startsWith("Token "));
            }
            chain.doFilter(request, response);
        }
    }
}

