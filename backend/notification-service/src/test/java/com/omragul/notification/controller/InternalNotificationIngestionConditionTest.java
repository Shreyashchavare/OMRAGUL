package com.omragul.notification.controller;

import com.omragul.notification.service.NotificationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Verifies fail-closed conditional registration semantics for {@link InternalNotificationIngestionController}.
 */
class InternalNotificationIngestionConditionTest {

    @Configuration
    static class MockServiceConfig {
        @Bean
        public NotificationService notificationService() {
            return mock(NotificationService.class);
        }
    }

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withUserConfiguration(MockServiceConfig.class, InternalNotificationIngestionController.class);

    @Test
    @DisplayName("Controller is registered when notification.internal-ingestion.enabled=true")
    void testControllerEnabledWhenPropertyExplicitlyTrue() {
        contextRunner
                .withPropertyValues("notification.internal-ingestion.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(InternalNotificationIngestionController.class);
                });
    }

    @Test
    @DisplayName("Controller is NOT registered when notification.internal-ingestion.enabled=false")
    void testControllerDisabledWhenPropertyExplicitlyFalse() {
        contextRunner
                .withPropertyValues("notification.internal-ingestion.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(InternalNotificationIngestionController.class);
                });
    }

    @Test
    @DisplayName("Controller is NOT registered when notification.internal-ingestion.enabled is completely absent (fail-closed)")
    void testControllerDisabledWhenPropertyAbsent() {
        contextRunner
                .run(context -> {
                    assertThat(context).doesNotHaveBean(InternalNotificationIngestionController.class);
                });
    }
}
