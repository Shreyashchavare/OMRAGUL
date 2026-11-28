package com.omragul.analytics.dto.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * User-level analytics aggregation response.
 * Enforces user isolation: exposes only metrics and activity belonging to the target user.
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDashboardResponseDto {

    private UUID userId;
    private Instant generatedAt;
    private Instant periodFrom;
    private Instant periodTo;
    private String dataStatus;
    private UserDocumentSummary documents;
    private UserQuerySummary queries;
    private UserUsageSummary usage;
    private List<UserRecentActivityDto> recentActivities;

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserDocumentSummary {
        private long total;
        private long uploaded;
        private long processed;
        private long failed;
        private long deleted;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserQuerySummary {
        private long total;
        private long succeeded;
        private long failed;
        private Double avgDurationMs;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserUsageSummary {
        private long modelRequests;
        private long totalInputTokens;
        private long totalOutputTokens;
        private long totalTokens;
        private long distinctModels;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserRecentActivityDto {
        private UUID eventId;
        private String eventType;
        private String status;
        private Instant occurredAt;
        private String resourceId;
    }
}
