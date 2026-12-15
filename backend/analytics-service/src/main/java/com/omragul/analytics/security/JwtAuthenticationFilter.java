package com.omragul.analytics.security;

import com.omragul.analytics.dto.response.common.ErrorResponseDto;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Authentication filter supporting:
 * 1. Internal Service-to-Service Secret (X-Internal-Service-Secret /
 * X-Internal-Secret).
 * 2. Identity Service RSA RS256 Bearer JWTs.
 */
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER_INTERNAL_SECRET = "X-Internal-Secret";
    public static final String HEADER_INTERNAL_SERVICE_SECRET = "X-Internal-Service-Secret";

    private final JwtValidator jwtValidator;
    private final InternalAuthService internalAuthService;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return false;
        }
        return path.startsWith("/health")
                || path.startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        // 1. Check for Internal Service credentials (shared secret)
        String secretHeader = request.getHeader(HEADER_INTERNAL_SECRET);
        if (secretHeader == null || secretHeader.isBlank()) {
            secretHeader = request.getHeader(HEADER_INTERNAL_SERVICE_SECRET);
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

                List<SimpleGrantedAuthority> permissionAuthorities = (permissions == null ? List.<String>of()
                        : permissions)
                        .stream()
                        .map(SimpleGrantedAuthority::new)
                        .toList();

                List<SimpleGrantedAuthority> authorities = java.util.stream.Stream
                        .concat(roleAuthorities.stream(), permissionAuthorities.stream())
                        .toList();

                UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(userId,
                        null, authorities);

                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }

        filterChain.doFilter(request, response);
    }

    private void sendUnauthorizedError(HttpServletResponse response, String message, String path) throws IOException {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ErrorResponseDto errorDto = ErrorResponseDto.builder()
                .timestamp(Instant.now())
                .status(HttpStatus.UNAUTHORIZED.value())
                .error("UNAUTHORIZED")
                .message(message)
                .path(path)
                .build();
        response.getWriter().write(objectMapper.writeValueAsString(errorDto));
    }
}
