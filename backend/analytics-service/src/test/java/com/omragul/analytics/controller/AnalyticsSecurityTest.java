package com.omragul.analytics.controller;

import com.omragul.analytics.config.SecurityConfig;
import com.omragul.analytics.dto.request.IngestEventRequestDto;
import com.omragul.analytics.dto.response.DashboardResponseDto;
import com.omragul.analytics.dto.response.IngestEventResponseDto;
import com.omragul.analytics.dto.response.UserDashboardResponseDto;
import com.omragul.analytics.enums.EventStatus;
import com.omragul.analytics.enums.EventType;
import com.omragul.analytics.enums.SourceService;
import com.omragul.analytics.security.InternalAuthService;
import com.omragul.analytics.security.JwtAuthenticationEntryPoint;
import com.omragul.analytics.security.JwtAuthenticationFilter;
import com.omragul.analytics.security.JwtValidator;
import com.omragul.analytics.service.DashboardService;
import com.omragul.analytics.service.DocumentAnalyticsService;
import com.omragul.analytics.service.EventIngestionService;
import com.omragul.analytics.service.QueryAnalyticsService;
import com.omragul.analytics.service.UsageAnalyticsService;
import com.omragul.analytics.service.UserAnalyticsService;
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
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Security-focused controller tests.
 * Verifies that:
 * 1. Unauthenticated requests are rejected (401).
 * 2. Unauthorized user requests are rejected (403).
 * 3. User-level data isolation is enforced (/user/{userId} forbidden for other users).
 * 4. Internal service-to-service secret authentication succeeds (201).
 * 5. Invalid internal service secrets are rejected (401).
 * 6. Admin and internal JWT authentication succeed.
 * 7. Health endpoint is public.
 */
@WebMvcTest({AnalyticsController.class, AnalyticsDetailController.class, InternalEventIngestionController.class, HealthController.class})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        AnalyticsSecurityTest.TestSecurityConfig.class
})
class AnalyticsSecurityTest {

    private static final String TEST_INTERNAL_SECRET = "omragul-integration-test-secret-4096-phase2";

    @TestConfiguration
    static class TestSecurityConfig {
        @Bean
        public JwtValidator jwtValidator() {
            return new JwtValidator(TestJwtFactory.getPublicKeyResource(), "http://localhost:8080");
        }

        @Bean
        public InternalAuthService internalAuthService() {
            return new InternalAuthService(TEST_INTERNAL_SECRET);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private DashboardService dashboardService;

    @MockitoBean
    private DocumentAnalyticsService documentAnalyticsService;

    @MockitoBean
    private QueryAnalyticsService queryAnalyticsService;

    @MockitoBean
    private UsageAnalyticsService usageAnalyticsService;

    @MockitoBean
    private UserAnalyticsService userAnalyticsService;

    @MockitoBean
    private EventIngestionService eventIngestionService;

    // -------------------------------------------------------------------------
    // Health Check (Public)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("Health endpoint is accessible without authentication")
    void health_withoutToken_returns200() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    // -------------------------------------------------------------------------
    // Admin Dashboard & Detail Security
    // -------------------------------------------------------------------------

    @Test
    void dashboard_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/analytics/dashboard"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void dashboard_withUserToken_returns403() throws Exception {
        String token = TestJwtFactory.generateUserToken(UUID.randomUUID());

        mockMvc.perform(get("/api/analytics/dashboard")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void dashboard_withAdminToken_returns200() throws Exception {
        String token = TestJwtFactory.generateAdminToken(UUID.randomUUID());

        when(dashboardService.getDashboard(any(), any()))
                .thenReturn(DashboardResponseDto.builder()
                        .dataStatus("AVAILABLE")
                        .periodFrom(Instant.now().minusSeconds(3600))
                        .periodTo(Instant.now())
                        .build());

        mockMvc.perform(get("/api/analytics/dashboard")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void documents_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/analytics/documents"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void queries_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/analytics/queries"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void usage_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/analytics/usage"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void users_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/analytics/users"))
                .andExpect(status().isUnauthorized());
    }

    // -------------------------------------------------------------------------
    // User-Level Data Isolation Endpoints
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("GET /api/analytics/me without token returns 401")
    void me_withoutToken_returns401() throws Exception {
        mockMvc.perform(get("/api/analytics/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GET /api/analytics/me with authenticated user returns 200 with user's dashboard")
    void me_withUserToken_returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = TestJwtFactory.generateUserToken(userId);

        when(userAnalyticsService.getUserDashboard(eq(userId), any(), any()))
                .thenReturn(UserDashboardResponseDto.builder()
                        .userId(userId)
                        .dataStatus("AVAILABLE")
                        .recentActivities(List.of())
                        .build());

        mockMvc.perform(get("/api/analytics/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(userId.toString()));
    }

    @Test
    @DisplayName("GET /api/analytics/user/{userId} for own userId returns 200")
    void userById_withOwnUserToken_returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        String token = TestJwtFactory.generateUserToken(userId);

        when(userAnalyticsService.getUserDashboard(eq(userId), any(), any()))
                .thenReturn(UserDashboardResponseDto.builder()
                        .userId(userId)
                        .dataStatus("AVAILABLE")
                        .recentActivities(List.of())
                        .build());

        mockMvc.perform(get("/api/analytics/user/" + userId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(userId.toString()));
    }

    @Test
    @DisplayName("GET /api/analytics/user/{userId} for another user returns 403 Forbidden (Data Isolation)")
    void userById_withOtherUserToken_returns403() throws Exception {
        UUID callerUserId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        String token = TestJwtFactory.generateUserToken(callerUserId);

        mockMvc.perform(get("/api/analytics/user/" + otherUserId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("GET /api/analytics/user/{userId} with Admin token returns 200 for any user")
    void userById_withAdminToken_returns200() throws Exception {
        UUID adminId = UUID.randomUUID();
        UUID targetUserId = UUID.randomUUID();
        String token = TestJwtFactory.generateAdminToken(adminId);

        when(userAnalyticsService.getUserDashboard(eq(targetUserId), any(), any()))
                .thenReturn(UserDashboardResponseDto.builder()
                        .userId(targetUserId)
                        .dataStatus("AVAILABLE")
                        .recentActivities(List.of())
                        .build());

        mockMvc.perform(get("/api/analytics/user/" + targetUserId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user_id").value(targetUserId.toString()));
    }

    // -------------------------------------------------------------------------
    // Internal Event Ingestion Security
    // -------------------------------------------------------------------------

    @Test
    void internalEvents_withoutToken_returns401() throws Exception {
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .status(EventStatus.SUCCESS)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void internalEvents_withUserToken_returns403() throws Exception {
        String token = TestJwtFactory.generateUserToken(UUID.randomUUID());
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .status(EventStatus.SUCCESS)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());
    }

    @Test
    void internalEvents_withInternalToken_returns201() throws Exception {
        UUID eventId = UUID.randomUUID();
        String token = TestJwtFactory.generateInternalToken(UUID.randomUUID());
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .status(EventStatus.SUCCESS)
                .build();

        when(eventIngestionService.ingestEvent(any()))
                .thenReturn(IngestEventResponseDto.builder()
                        .id(1L)
                        .eventId(eventId)
                        .receivedAt(Instant.now())
                        .duplicate(false)
                        .build());

        mockMvc.perform(post("/internal/analytics/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));
    }

    @Test
    void internalEvents_withAdminToken_returns201() throws Exception {
        UUID eventId = UUID.randomUUID();
        String token = TestJwtFactory.generateAdminToken(UUID.randomUUID());
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .status(EventStatus.SUCCESS)
                .build();

        when(eventIngestionService.ingestEvent(any()))
                .thenReturn(IngestEventResponseDto.builder()
                        .id(1L)
                        .eventId(eventId)
                        .receivedAt(Instant.now())
                        .duplicate(false)
                        .build());

        mockMvc.perform(post("/internal/analytics/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));
    }

    @Test
    @DisplayName("Service-to-service ingestion with valid X-Internal-Service-Secret succeeds (201)")
    void internalEvents_withValidInternalSecretHeader_returns201() throws Exception {
        UUID eventId = UUID.randomUUID();
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now().minusSeconds(2))
                .status(EventStatus.SUCCESS)
                .build();

        when(eventIngestionService.ingestEvent(any()))
                .thenReturn(IngestEventResponseDto.builder()
                        .id(10L)
                        .eventId(eventId)
                        .receivedAt(Instant.now())
                        .duplicate(false)
                        .build());

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", TEST_INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));
    }

    @Test
    @DisplayName("Service-to-service ingestion with invalid X-Internal-Service-Secret returns 401 Unauthorized")
    void internalEvents_withInvalidInternalSecretHeader_returns401() throws Exception {
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now().minusSeconds(2))
                .status(EventStatus.SUCCESS)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", "wrong-secret-value")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("Service-to-service ingestion with forbidden default secret returns 401 Unauthorized")
    void internalEvents_withForbiddenDefaultSecretHeader_returns401() throws Exception {
        IngestEventRequestDto request = IngestEventRequestDto.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(Instant.now().minusSeconds(2))
                .status(EventStatus.SUCCESS)
                .build();

        mockMvc.perform(post("/internal/analytics/events")
                        .header("X-Internal-Service-Secret", "changeme")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
    }
}
