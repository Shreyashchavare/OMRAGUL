package com.omragul.notification.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;

/**
 * Service-to-service internal authentication verifier for Notification Service.
 * Validates X-Internal-Service-Secret (or legacy X-Internal-Secret) header
 * against the configured INTERNAL_SERVICE_SECRET.
 */
@Service
public class InternalAuthService {

    private static final Set<String> FORBIDDEN_DEFAULTS = Set.of(
            "omragul-internal-service-secret-v2",
            "omragul-internal-dev-secret-v2",
            "changeme",
            "secret",
            "password",
            "default",
            "placeholder",
            "replace_with_a_strong_random_secret"
    );

    private final String internalSecret;

    public InternalAuthService(
            @Value("${internal.service.secret:${INTERNAL_SERVICE_SECRET:}}") String internalSecret
    ) {
        this.internalSecret = internalSecret;
    }

    public boolean isConfigured() {
        return internalSecret != null && !internalSecret.isBlank();
    }

    public boolean isAuthorizedInternalService(String secretHeader) {
        if (secretHeader == null || secretHeader.isBlank()) {
            return false;
        }
        if (internalSecret == null || internalSecret.isBlank()) {
            return false;
        }
        if (FORBIDDEN_DEFAULTS.contains(internalSecret.trim().toLowerCase())) {
            return false;
        }

        byte[] expectedBytes = internalSecret.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = secretHeader.getBytes(StandardCharsets.UTF_8);

        return MessageDigest.isEqual(providedBytes, expectedBytes);
    }
}
