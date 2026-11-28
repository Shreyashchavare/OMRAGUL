package com.omragul.analytics.service.impl;

import com.omragul.analytics.dto.response.UserAnalyticsResponseDto;
import com.omragul.analytics.dto.response.UserDashboardResponseDto;
import com.omragul.analytics.entity.AnalyticsEvent;
import com.omragul.analytics.enums.EventType;
import com.omragul.analytics.repository.AnalyticsEventRepository;
import com.omragul.analytics.service.UserAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UserAnalyticsServiceImpl implements UserAnalyticsService {

    private final AnalyticsEventRepository eventRepository;

    @Override
    @Transactional(readOnly = true)
    public UserAnalyticsResponseDto getUserAnalytics(Instant from, Instant to) {
        long activeUsers = eventRepository.countDistinctActiveUsersByPeriod(from, to);
        long newRegistrations = eventRepository.countUserRegistrationsByPeriod(from, to);

        return UserAnalyticsResponseDto.builder()
                .generatedAt(Instant.now())
                .periodFrom(from)
                .periodTo(to)
                .activeUsers(activeUsers)
                .newRegistrations(newRegistrations)
                .note("'activeUsers' = distinct actorIds in analytics events for the period. " +
                      "Total registered user count from Identity Service is not available here " +
                      "(Identity integration is pending — see README for required contract).")
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    public UserDashboardResponseDto getUserDashboard(UUID userId, Instant from, Instant to) {
        long totalEvents = eventRepository.countByActorIdAndPeriod(userId, from, to);

        // Document metrics for this user
        long documentTotal = eventRepository.countDocumentEventsByActorIdAndPeriod(userId, from, to);
        long documentUploaded = eventRepository.countByActorIdAndEventTypeAndPeriod(
                userId, EventType.DOCUMENT_UPLOADED, from, to);
        long documentProcessed = eventRepository.countByActorIdAndEventTypeAndPeriod(
                userId, EventType.DOCUMENT_PROCESSED, from, to);
        long documentFailed = eventRepository.countByActorIdAndEventTypeAndPeriod(
                userId, EventType.DOCUMENT_FAILED, from, to);
        long documentDeleted = eventRepository.countByActorIdAndEventTypeAndPeriod(
                userId, EventType.DOCUMENT_DELETED, from, to);

        // Query metrics for this user
        long queryTotal = eventRepository.countQueryEventsByActorIdAndPeriod(userId, from, to);
        long querySucceeded = eventRepository.countByActorIdAndEventTypeAndPeriod(
                userId, EventType.QUERY_SUCCEEDED, from, to);
        long queryFailed = eventRepository.countByActorIdAndEventTypeAndPeriod(
                userId, EventType.QUERY_FAILED, from, to);
        Double avgDurationMs = eventRepository.avgQueryDurationMsByActorId(userId, from, to);

        // Usage metrics for this user
        long modelRequests = eventRepository.countModelUsageByActorIdAndPeriod(userId, from, to);
        long inputTokens = eventRepository.sumInputTokensByActorIdAndPeriod(userId, from, to);
        long outputTokens = eventRepository.sumOutputTokensByActorIdAndPeriod(userId, from, to);
        long distinctModels = eventRepository.countDistinctModelsByActorIdAndPeriod(userId, from, to);

        // Recent activity (up to 10 latest events within the requested period)
        List<AnalyticsEvent> recentEvents = eventRepository.findRecentEventsByActorIdAndPeriod(
                userId, from, to, PageRequest.of(0, 10));

        List<UserDashboardResponseDto.UserRecentActivityDto> activityDtos = recentEvents.stream()
                .map(e -> UserDashboardResponseDto.UserRecentActivityDto.builder()
                        .eventId(e.getEventId())
                        .eventType(e.getEventType().name())
                        .status(e.getStatus().name())
                        .occurredAt(e.getOccurredAt())
                        .resourceId(e.getResourceId())
                        .build())
                .toList();

        String dataStatus = totalEvents == 0 ? "EMPTY" : "AVAILABLE";

        return UserDashboardResponseDto.builder()
                .userId(userId)
                .generatedAt(Instant.now())
                .periodFrom(from)
                .periodTo(to)
                .dataStatus(dataStatus)
                .documents(UserDashboardResponseDto.UserDocumentSummary.builder()
                        .total(documentTotal)
                        .uploaded(documentUploaded)
                        .processed(documentProcessed)
                        .failed(documentFailed)
                        .deleted(documentDeleted)
                        .build())
                .queries(UserDashboardResponseDto.UserQuerySummary.builder()
                        .total(queryTotal)
                        .succeeded(querySucceeded)
                        .failed(queryFailed)
                        .avgDurationMs(avgDurationMs)
                        .build())
                .usage(UserDashboardResponseDto.UserUsageSummary.builder()
                        .modelRequests(modelRequests)
                        .totalInputTokens(inputTokens)
                        .totalOutputTokens(outputTokens)
                        .totalTokens(inputTokens + outputTokens)
                        .distinctModels(distinctModels)
                        .build())
                .recentActivities(activityDtos)
                .build();
    }
}
