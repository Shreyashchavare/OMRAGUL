package com.omragul.analytics.security;

import com.omragul.analytics.util.TestJwtFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtValidatorTest {

    private ResourceLoader resourceLoader;
    private MockEnvironment devEnvironment;
    private MockEnvironment prodEnvironment;

    @BeforeEach
    void setUp() {
        resourceLoader = new DefaultResourceLoader();

        devEnvironment = new MockEnvironment();
        devEnvironment.setActiveProfiles("dev");

        prodEnvironment = new MockEnvironment();
        prodEnvironment.setActiveProfiles("production");
    }

    @Test
    @DisplayName("Valid public key resource successfully validates signed JWT")
    void validKey_validatesTokenSuccessfully() {
        Resource validKeyResource = TestJwtFactory.getPublicKeyResource();
        JwtValidator jwtValidator = new JwtValidator(validKeyResource, "http://localhost:8080");

        UUID userId = UUID.randomUUID();
        String token = TestJwtFactory.generateUserToken(userId);

        assertThat(jwtValidator.isTokenValid(token)).isTrue();
        assertThat(jwtValidator.extractUserId(token)).isEqualTo(userId);
    }

    @Test
    @DisplayName("Missing public key in production fails securely during startup")
    void missingKey_inProduction_throwsIllegalStateException() {
        assertThatThrownBy(() -> new JwtValidator("", "http://localhost:8080", resourceLoader, prodEnvironment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT public key configuration is missing");

        assertThatThrownBy(() -> new JwtValidator(null, "http://localhost:8080", resourceLoader, prodEnvironment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT public key configuration is missing");
    }

    @Test
    @DisplayName("Non-existent public key in production fails securely during startup")
    void nonExistentKey_inProduction_throwsIllegalStateException() {
        assertThatThrownBy(() -> new JwtValidator("classpath:certs/non_existent_key.pem", "http://localhost:8080", resourceLoader, prodEnvironment))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("points to a non-existent resource");
    }

    @Test
    @DisplayName("Invalid or malformed public key content fails securely during startup")
    void invalidKeyBytes_throwsIllegalStateException() {
        Resource invalidResource = new ByteArrayResource("not-a-valid-rsa-key".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> new JwtValidator(invalidResource, "http://localhost:8080"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Failed to load RSA public key");
    }

    @Test
    @DisplayName("Dev profile safely falls back to dev_public_key.pem when path is missing or non-existent")
    void devProfile_fallsBackToDevKey() {
        // Missing path in dev profile
        JwtValidator devValidator1 = new JwtValidator("", "http://localhost:8080", resourceLoader, devEnvironment);
        assertThat(devValidator1).isNotNull();

        // Non-existent path in dev profile
        JwtValidator devValidator2 = new JwtValidator("classpath:certs/missing_file.pem", "http://localhost:8080", resourceLoader, devEnvironment);
        assertThat(devValidator2).isNotNull();
    }

    @Test
    @DisplayName("Test profile safely falls back to dev_public_key.pem when path is missing")
    void testProfile_fallsBackToDevKey() {
        MockEnvironment testEnv = new MockEnvironment();
        testEnv.setActiveProfiles("test");

        JwtValidator testValidator = new JwtValidator("", "http://localhost:8080", resourceLoader, testEnv);
        assertThat(testValidator).isNotNull();
    }
}
