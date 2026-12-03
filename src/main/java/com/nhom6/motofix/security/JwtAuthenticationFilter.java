package com.nhom6.motofix.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtService jwtService;

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        var context = SecurityContextHolder.getContext();
        if (header != null && header.startsWith("Bearer ") && context.getAuthentication() == null) {
            try {
                context.setAuthentication(jwtService.authenticate(jwtService.parseAccess(header.substring(7))));
            } catch (BadCredentialsException ignored) {
                // Public authentication endpoints can proceed with their own credentials.
            }
        }
        chain.doFilter(request, response);
    }
}
