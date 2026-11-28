package com.omragul.analytics.service;

import com.omragul.analytics.dto.response.UserAnalyticsResponseDto;
import com.omragul.analytics.dto.response.UserDashboardResponseDto;
import com.omragul.analytics.entity.AnalyticsEvent;
import com.omragul.analytics.enums.EventStatus;
import com.omragul.analytics.enums.EventType;
import com.omragul.analytics.enums.SourceService;
import com.omragul.analytics.repository.AnalyticsEventRepository;
import com.omragul.analytics.service.impl.UserAnalyticsServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserAnalyticsServiceTest {

    @Mock
    private AnalyticsEventRepository eventRepository;

    private UserAnalyticsService userAnalyticsService;

    private Instant from;
    private Instant to;

    @BeforeEach
    void setUp() {
        userAnalyticsService = new UserAnalyticsServiceImpl(eventRepository);
        to = Instant.now();
        from = to.minus(30, ChronoUnit.DAYS);
    }

    @Test
    @DisplayName("getUserDashboard enforces user-level data isolation by querying only the target actorId")
    void getUserDashboard_enforcesUserIsolation() {
        UUID targetUserId = UUID.randomUUID();

        when(eventRepository.countByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(15L);
        when(eventRepository.countDocumentEventsByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(5L);
        when(eventRepository.countByActorIdAndEventTypeAndPeriod(eq(targetUserId), eq(EventType.DOCUMENT_UPLOADED), any(), any())).thenReturn(2L);
        when(eventRepository.countByActorIdAndEventTypeAndPeriod(eq(targetUserId), eq(EventType.DOCUMENT_PROCESSED), any(), any())).thenReturn(2L);
        when(eventRepository.countByActorIdAndEventTypeAndPeriod(eq(targetUserId), eq(EventType.DOCUMENT_FAILED), any(), any())).thenReturn(1L);
        when(eventRepository.countByActorIdAndEventTypeAndPeriod(eq(targetUserId), eq(EventType.DOCUMENT_DELETED), any(), any())).thenReturn(0L);

        when(eventRepository.countQueryEventsByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(8L);
        when(eventRepository.countByActorIdAndEventTypeAndPeriod(eq(targetUserId), eq(EventType.QUERY_SUCCEEDED), any(), any())).thenReturn(7L);
        when(eventRepository.countByActorIdAndEventTypeAndPeriod(eq(targetUserId), eq(EventType.QUERY_FAILED), any(), any())).thenReturn(1L);
        when(eventRepository.avgQueryDurationMsByActorId(eq(targetUserId), any(), any())).thenReturn(145.5);

        when(eventRepository.countModelUsageByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(4L);
        when(eventRepository.sumInputTokensByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(1200L);
        when(eventRepository.sumOutputTokensByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(450L);
        when(eventRepository.countDistinctModelsByActorIdAndPeriod(eq(targetUserId), any(), any())).thenReturn(1L);

        AnalyticsEvent recentEvent = AnalyticsEvent.builder()
                .id(101L)
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .status(EventStatus.SUCCESS)
                .occurredAt(Instant.now().minusSeconds(10))
                .resourceId("doc-abc-123")
                .actorId(targetUserId)
                .build();

        when(eventRepository.findRecentEventsByActorIdAndPeriod(eq(targetUserId), eq(from), eq(to), eq(PageRequest.of(0, 10))))
                .thenReturn(List.of(recentEvent));

        UserDashboardResponseDto dashboard = userAnalyticsService.getUserDashboard(targetUserId, from, to);

        assertThat(dashboard.getUserId()).isEqualTo(targetUserId);
        assertThat(dashboard.getDataStatus()).isEqualTo("AVAILABLE");

        // Document isolation verification
        assertThat(dashboard.getDocuments().getTotal()).isEqualTo(5L);
        assertThat(dashboard.getDocuments().getUploaded()).isEqualTo(2L);
        assertThat(dashboard.getDocuments().getProcessed()).isEqualTo(2L);
        assertThat(dashboard.getDocuments().getFailed()).isEqualTo(1L);

        // Query isolation verification
        assertThat(dashboard.getQueries().getTotal()).isEqualTo(8L);
        assertThat(dashboard.getQueries().getSucceeded()).isEqualTo(7L);
        assertThat(dashboard.getQueries().getFailed()).isEqualTo(1L);
        assertThat(dashboard.getQueries().getAvgDurationMs()).isEqualTo(145.5);

        // Usage isolation verification
        assertThat(dashboard.getUsage().getModelRequests()).isEqualTo(4L);
        assertThat(dashboard.getUsage().getTotalInputTokens()).isEqualTo(1200L);
        assertThat(dashboard.getUsage().getTotalOutputTokens()).isEqualTo(450L);
        assertThat(dashboard.getUsage().getTotalTokens()).isEqualTo(1650L);

        // Recent activity verification
        assertThat(dashboard.getRecentActivities()).hasSize(1);
        assertThat(dashboard.getRecentActivities().get(0).getResourceId()).isEqualTo("doc-abc-123");
        assertThat(dashboard.getRecentActivities().get(0).getEventType()).isEqualTo("DOCUMENT_PROCESSED");

        // Verify repository was strictly invoked with targetUserId
        verify(eventRepository).countByActorIdAndPeriod(eq(targetUserId), any(), any());
        verify(eventRepository).countDocumentEventsByActorIdAndPeriod(eq(targetUserId), any(), any());
        verify(eventRepository).countQueryEventsByActorIdAndPeriod(eq(targetUserId), any(), any());
        verify(eventRepository).findRecentEventsByActorIdAndPeriod(eq(targetUserId), eq(from), eq(to), eq(PageRequest.of(0, 10)));
    }

    @Test
    @DisplayName("getUserDashboard passes the requested date range to recent activity query")
    void getUserDashboard_passesDateRangeToRecentActivity() {
        UUID targetUserId = UUID.randomUUID();
        Instant specificFrom = Instant.now().minus(7, ChronoUnit.DAYS);
        Instant specificTo = Instant.now().minus(1, ChronoUnit.DAYS);

        AnalyticsEvent recentEvent = AnalyticsEvent.builder()
                .id(102L)
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_SUCCEEDED)
                .sourceService(SourceService.RAG_SERVICE)
                .status(EventStatus.SUCCESS)
                .occurredAt(specificFrom.plusSeconds(3600))
                .resourceId("query-123")
                .actorId(targetUserId)
                .build();

        when(eventRepository.findRecentEventsByActorIdAndPeriod(eq(targetUserId), eq(specificFrom), eq(specificTo), eq(PageRequest.of(0, 10))))
                .thenReturn(List.of(recentEvent));

        UserDashboardResponseDto dashboard = userAnalyticsService.getUserDashboard(targetUserId, specificFrom, specificTo);

        assertThat(dashboard.getPeriodFrom()).isEqualTo(specificFrom);
        assertThat(dashboard.getPeriodTo()).isEqualTo(specificTo);
        assertThat(dashboard.getRecentActivities()).hasSize(1);
        assertThat(dashboard.getRecentActivities().get(0).getResourceId()).isEqualTo("query-123");
        verify(eventRepository).findRecentEventsByActorIdAndPeriod(eq(targetUserId), eq(specificFrom), eq(specificTo), eq(PageRequest.of(0, 10)));
    }

    @Test
    @DisplayName("getUserAnalytics returns system-wide user counts for admin view")
    void getUserAnalytics_returnsSystemWideMetrics() {
        when(eventRepository.countDistinctActiveUsersByPeriod(from, to)).thenReturn(42L);
        when(eventRepository.countUserRegistrationsByPeriod(from, to)).thenReturn(7L);

        UserAnalyticsResponseDto response = userAnalyticsService.getUserAnalytics(from, to);

        assertThat(response.getActiveUsers()).isEqualTo(42L);
        assertThat(response.getNewRegistrations()).isEqualTo(7L);
    }
}
