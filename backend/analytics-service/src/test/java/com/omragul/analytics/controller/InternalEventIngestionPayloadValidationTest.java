package com.omragul.analytics.controller;

import com.omragul.analytics.config.SecurityConfig;
import com.omragul.analytics.dto.request.IngestEventRequestDto;
import com.omragul.analytics.dto.response.IngestEventResponseDto;
import com.omragul.analytics.enums.EventStatus;
import com.omragul.analytics.enums.EventType;
import com.omragul.analytics.enums.SourceService;
import com.omragul.analytics.security.InternalAuthService;
import com.omragul.analytics.security.JwtAuthenticationEntryPoint;
import com.omragul.analytics.security.JwtAuthenticationFilter;
import com.omragul.analytics.security.JwtValidator;
import com.omragul.analytics.service.EventIngestionService;
import com.omragul.analytics.util.TestJwtFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(InternalEventIngestionController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        InternalEventIngestionPayloadValidationTest.TestConfig.class
})
class InternalEventIngestionPayloadValidationTest {

    private static final String TEST_SECRET = "omragul-integration-test-secret-4096-phase2";

    @TestConfiguration
    static class TestConfig {
        @Bean
        public JwtValidator jwtValidator() {
            return new JwtValidator(TestJwtFactory.getPublicKeyResource(), "http://localhost:8080");
        }

        @Bean
        public InternalAuthService internalAuthService() {
            return new InternalAuthService(TEST_SECRET);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private EventIngestionService eventIngestionService;

    @Test
    @DisplayName("Valid payload passes validation and returns 201")
    void validPayload_returns201() throws Exception {
        UUID eventId = UUID.randomUUID();
        IngestEventRequestDto validDto = IngestEventRequestDto.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now().minusSeconds(1))
                .status(EventStatus.SUCCESS)
                .durationMs(250L)
                .inputTokens(50)
                .outputTokens(100)
                .modelName("bge-m3")
                .resourceId("doc-123")
                .build();

        when(eventIngestionService.ingestEvent(any()))
                .thenReturn(IngestEventResponseDto.builder()
                        .id(1L)
                        .eventId(eventId)
                        .receivedAt(Instant.now())
                        .duplicate(false)
                        .build());

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validDto)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));
    }

    @Test
    @DisplayName("Payload missing eventId fails with 400")
    void missingEventId_returns400() throws Exception {
        IngestEventRequestDto dto = IngestEventRequestDto.builder()
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("Payload missing eventType fails with 400")
    void missingEventType_returns400() throws Exception {
        IngestEventRequestDto dto = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("Payload missing status fails with 400")
    void missingStatus_returns400() throws Exception {
        IngestEventRequestDto dto = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now())
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("Payload with negative durationMs fails with 400")
    void negativeDurationMs_returns400() throws Exception {
        IngestEventRequestDto dto = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .durationMs(-10L)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("Payload with negative inputTokens fails with 400")
    void negativeInputTokens_returns400() throws Exception {
        IngestEventRequestDto dto = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.MODEL_USAGE)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .inputTokens(-5)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("Payload with overlong modelName (>128 chars) fails with 400")
    void overlongModelName_returns400() throws Exception {
        IngestEventRequestDto dto = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.MODEL_USAGE)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .modelName("A".repeat(129))
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }
}
