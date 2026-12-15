package com.omragul.analytics.service;

import com.omragul.analytics.dto.response.UserAnalyticsResponseDto;
import com.omragul.analytics.dto.response.UserDashboardResponseDto;

import java.time.Instant;
import java.util.UUID;

public interface UserAnalyticsService {

    /**
     * Admin-facing aggregate user statistics (active users, registrations).
     */
    UserAnalyticsResponseDto getUserAnalytics(Instant from, Instant to);

    /**
     * User-facing or user-scoped analytics dashboard.
     * Enforces user-level data isolation: only queries events for {@code userId}.
     */
    UserDashboardResponseDto getUserDashboard(UUID userId, Instant from, Instant to);
}
