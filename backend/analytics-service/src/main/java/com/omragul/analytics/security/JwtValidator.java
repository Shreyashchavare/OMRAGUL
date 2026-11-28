package com.omragul.analytics.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.UUID;

/**
 * JWT validation service for the Analytics Service.
 * Uses the Identity Service's RSA public key to verify RS256 tokens.
 * This service does NOT issue tokens; it only validates and reads them.
 */
@Component
public class JwtValidator {

    private static final Logger log = LoggerFactory.getLogger(JwtValidator.class);
    private static final String DEV_PUBLIC_KEY_PATH = "classpath:certs/dev_public_key.pem";

    private final PublicKey publicKey;
    private final String issuer;

    @Autowired
    public JwtValidator(
            @Value("${analytics.jwt.public-key:}") String publicKeyPath,
            @Value("${analytics.jwt.issuer:http://localhost:8080}") String issuer,
            ResourceLoader resourceLoader,
            Environment environment) {
        this.publicKey = loadPublicKey(publicKeyPath, resourceLoader, environment);
        this.issuer = issuer;
    }

    public JwtValidator(Resource publicKeyResource, String issuer) {
        this.publicKey = loadPublicKeyFromResource(publicKeyResource);
        this.issuer = issuer;
    }

    public boolean isTokenValid(String token) {
        try {
            extractClaims(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public UUID extractUserId(String token) {
        String subject = extractClaims(token).getSubject();
        return UUID.fromString(subject);
    }

    public Claims extractClaims(String token) {
        return Jwts.parser()
                .verifyWith(publicKey)
                .requireIssuer(issuer)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private PublicKey loadPublicKey(String path, ResourceLoader resourceLoader, Environment environment) {
        boolean devOrTest = isDevOrTestProfile(environment);
        Resource resource = null;

        if (path != null && !path.trim().isEmpty()) {
            String trimmedPath = path.trim();
            if (trimmedPath.startsWith("classpath:") || trimmedPath.startsWith("file:")) {
                resource = resourceLoader != null ? resourceLoader.getResource(trimmedPath) : null;
            } else {
                resource = new FileSystemResource(trimmedPath);
                if (!resource.exists() && resourceLoader != null) {
                    resource = resourceLoader.getResource(trimmedPath);
                }
            }
        }

        if (resource == null || !resource.exists()) {
            if (devOrTest) {
                log.warn("JWT public key configuration '{}' not found or empty. Falling back to dev public key in dev/test environment.", path);
                if (resourceLoader != null) {
                    resource = resourceLoader.getResource(DEV_PUBLIC_KEY_PATH);
                }
            } else {
                throw new IllegalStateException("JWT public key configuration is missing or points to a non-existent resource: " + path);
            }
        }

        if (resource == null || !resource.exists()) {
            throw new IllegalStateException("Failed to resolve JWT public key resource: " + (path != null ? path : DEV_PUBLIC_KEY_PATH));
        }

        return loadPublicKeyFromResource(resource);
    }

    private boolean isDevOrTestProfile(Environment environment) {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("dev".equalsIgnoreCase(profile) || "test".equalsIgnoreCase(profile) || "development".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        for (String profile : environment.getDefaultProfiles()) {
            if ("dev".equalsIgnoreCase(profile) || "test".equalsIgnoreCase(profile) || "development".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    private PublicKey loadPublicKeyFromResource(Resource resource) {
        if (resource == null || !resource.exists()) {
            throw new IllegalStateException("JWT public key resource does not exist: " + resource);
        }
        try (InputStream inputStream = resource.getInputStream()) {
            String key = new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);

            key = key
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");

            if (key.trim().isEmpty()) {
                throw new IllegalArgumentException("JWT public key content is empty");
            }

            byte[] decodedKey = Base64.getDecoder().decode(key);

            X509EncodedKeySpec keySpec = new X509EncodedKeySpec(decodedKey);
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");

            return keyFactory.generatePublic(keySpec);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load RSA public key for JWT validation: " + resource.getDescription(), e);
        }
    }
}
