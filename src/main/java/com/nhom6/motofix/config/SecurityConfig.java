package com.nhom6.motofix.config;

import com.nhom6.motofix.security.JwtAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var cookieEndpoints = List.of(
                paths.matcher(HttpMethod.POST, "/api/auth/login"),
                paths.matcher(HttpMethod.POST, "/api/auth/refresh"),
                paths.matcher(HttpMethod.POST, "/api/auth/logout"),
                paths.matcher(HttpMethod.POST, "/api/auth/google"),
                paths.matcher(HttpMethod.POST, "/api/auth/google/complete"),
                paths.matcher(HttpMethod.POST, "/api/auth/google/link"));
        http
                .cors(Customizer.withDefaults())
                // Credentialed cross-origin requests with this header must pass a CORS preflight.
                .csrf(AbstractHttpConfigurer::disable)
                .addFilterAfter((request, response, chain) -> {
                    var httpRequest = (jakarta.servlet.http.HttpServletRequest) request;
                    if (cookieEndpoints.stream().anyMatch(path -> path.matches(httpRequest))
                            && !"1".equals(httpRequest.getHeader("X-MotoFix-CSRF"))) {
                        ((HttpServletResponse) response).sendError(HttpServletResponse.SC_FORBIDDEN);
                        return;
                    }
                    chain.doFilter(request, response);
                }, CorsFilter.class)
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) ->
                        response.sendError(HttpServletResponse.SC_UNAUTHORIZED)))

                // Cấu hình không sử dụng Session lưu trên server
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )

                // Cấu hình phân quyền API
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/health").permitAll()
                        .requestMatchers(HttpMethod.HEAD, "/health").permitAll()
                        .requestMatchers("/api/auth/reset-password").authenticated()
                        .requestMatchers("/api/auth/**").permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/mobile/auth/login",
                                "/api/mobile/auth/refresh",
                                "/api/mobile/auth/logout",
                                "/api/mobile/auth/google",
                                "/api/mobile/auth/google/complete",
                                "/api/mobile/auth/google/link").permitAll()
                        .requestMatchers("/ws/**").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/providers/{providerId}").permitAll()
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/api/providers/{providerId}/reviews").permitAll()
                        .anyRequest().authenticated() // Tất cả API khác đều cần đăng nhập
                )
                .addFilterBefore(
                        jwtAuthenticationFilter,
                        UsernamePasswordAuthenticationFilter.class
                );

        return http.build();
    }

    @Bean
    public CorsConfiguration authCorsConfiguration(@Value("${auth.cors.allowed-origins}") String origins) {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowedOrigins(Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .peek(SecurityConfig::validateOrigin).toList());
        cfg.setAllowCredentials(true);
        cfg.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cfg.setAllowedHeaders(List.of("*"));
        return cfg;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsConfiguration authCorsConfiguration) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", authCorsConfiguration);
        return source;
    }

    private static void validateOrigin(String value) {
        URI origin = URI.create(value);
        if ((!"https".equals(origin.getScheme()) && !"http".equals(origin.getScheme()))
                || origin.getHost() == null || !origin.getRawPath().isEmpty()
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null) {
            throw new IllegalArgumentException("CORS origins must be exact HTTP(S) origins");
        }
    }
}
