package com.omragul.notification.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Authentication filter for Notification Service.
 * Validates either:
 * 1. Internal Service shared secret (X-Internal-Service-Secret or legacy X-Internal-Secret) -> grants ROLE_INTERNAL
 * 2. Identity Service Bearer RS256 JWT -> populates SecurityContext with userId and authorities
 */
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER_INTERNAL_SECRET = "X-Internal-Secret";
    public static final String HEADER_INTERNAL_SERVICE_SECRET = "X-Internal-Service-Secret";

    private final JwtValidator jwtValidator;
    private final InternalAuthService internalAuthService;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        // 1. Check for Internal Service credentials (shared secret)
        String secretHeader = request.getHeader(HEADER_INTERNAL_SERVICE_SECRET);
        if (secretHeader == null || secretHeader.isBlank()) {
            secretHeader = request.getHeader(HEADER_INTERNAL_SECRET);
        }

        if (secretHeader != null && !secretHeader.isBlank()) {
            if (internalAuthService.isAuthorizedInternalService(secretHeader)) {
                UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                        "internal-service",
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_INTERNAL")));
                SecurityContextHolder.getContext().setAuthentication(authentication);
                filterChain.doFilter(request, response);
                return;
            } else {
                sendUnauthorizedError(response, "Invalid internal service credentials", request.getRequestURI());
                return;
            }
        }

        // 2. Check for Bearer JWT
        String authorizationHeader = request.getHeader("Authorization");

        if (authorizationHeader != null && authorizationHeader.startsWith("Bearer ")) {
            String token = authorizationHeader.substring(7);

            if (jwtValidator.isTokenValid(token)) {
                UUID userId = jwtValidator.extractUserId(token);
                Claims claims = jwtValidator.extractClaims(token);

                @SuppressWarnings("unchecked")
                List<String> roles = (List<String>) claims.get("roles", List.class);
                @SuppressWarnings("unchecked")
                List<String> permissions = (List<String>) claims.get("permissions", List.class);

                List<SimpleGrantedAuthority> roleAuthorities = (roles == null ? List.<String>of() : roles)
                        .stream()
                        .map(role -> role.startsWith("ROLE_") ? new SimpleGrantedAuthority(role)
                                : new SimpleGrantedAuthority("ROLE_" + role))
                        .toList();

                List<SimpleGrantedAuthority> permissionAuthorities = (permissions == null ? List.<String>of() : permissions)
                        .stream()
                        .map(SimpleGrantedAuthority::new)
                        .toList();

                List<SimpleGrantedAuthority> authorities = Stream
                        .concat(roleAuthorities.stream(), permissionAuthorities.stream())
                        .toList();

                UsernamePasswordAuthenticationToken authentication =
                        new UsernamePasswordAuthenticationToken(userId, null, authorities);

                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }

        filterChain.doFilter(request, response);
    }

    private void sendUnauthorizedError(HttpServletResponse response, String message, String path) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String json = String.format("{\"status\":401,\"error\":\"UNAUTHORIZED\",\"message\":\"%s\",\"path\":\"%s\",\"timestamp\":\"%s\"}",
                message, path, Instant.now());
        response.getWriter().write(json);
    }
}
