package com.omragul.analytics.controller;

import com.omragul.analytics.dto.response.DashboardResponseDto;
import com.omragul.analytics.dto.response.UserDashboardResponseDto;
import com.omragul.analytics.exception.InvalidEventException;
import com.omragul.analytics.service.DashboardService;
import com.omragul.analytics.service.UserAnalyticsService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Analytics endpoints.
 * Admin dashboard requires ANALYTICS_READ permission or ADMIN role.
 * User-level endpoints (/me, /user/{userId}) enforce strict user data isolation.
 */
@RestController
@RequestMapping("/api/analytics")
@RequiredArgsConstructor
public class AnalyticsController {

    private static final int DEFAULT_PERIOD_DAYS = 30;
    private static final int MAX_RANGE_DAYS = 365;

    private final DashboardService dashboardService;
    private final UserAnalyticsService userAnalyticsService;

    /**
     * GET /api/analytics/dashboard
     * System-wide overview.
     * Requires: ANALYTICS_READ authority or ROLE_ADMIN.
     */
    @GetMapping("/dashboard")
    @PreAuthorize("hasAuthority('ANALYTICS_READ') or hasRole('ADMIN')")
    public ResponseEntity<DashboardResponseDto> getDashboard(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to
    ) {
        Instant[] period = resolvePeriod(from, to);
        DashboardResponseDto response = dashboardService.getDashboard(period[0], period[1]);
        return ResponseEntity.ok(response);
    }

    /**
     * GET /api/analytics/me
     * Returns personal analytics for the currently authenticated user.
     * Enforces user-level data isolation: callers can only see their own metrics.
     */
    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<UserDashboardResponseDto> getMyAnalytics(
            Authentication authentication,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to
    ) {
        UUID callerId = extractCallerUserId(authentication);
        Instant[] period = resolvePeriod(from, to);
        UserDashboardResponseDto response = userAnalyticsService.getUserDashboard(callerId, period[0], period[1]);
        return ResponseEntity.ok(response);
    }

    /**
     * GET /api/analytics/user/{userId} or /api/analytics/users/{userId}
     * Returns analytics for a specific user.
     * Enforces user-level data isolation:
     * - Regular users can only access their own userId (accessing another user returns 403 Forbidden).
     * - Users with ROLE_ADMIN or ANALYTICS_READ can access any user's metrics.
     */
    @GetMapping({"/user/{userId}", "/users/{userId}"})
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<UserDashboardResponseDto> getUserAnalyticsById(
            @PathVariable UUID userId,
            Authentication authentication,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to
    ) {
        UUID callerId = extractCallerUserId(authentication);
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ANALYTICS_READ"));

        if (!isAdmin && !userId.equals(callerId)) {
            throw new AccessDeniedException("User is not authorized to access another user's analytics");
        }

        Instant[] period = resolvePeriod(from, to);
        UserDashboardResponseDto response = userAnalyticsService.getUserDashboard(userId, period[0], period[1]);
        return ResponseEntity.ok(response);
    }

    private UUID extractCallerUserId(Authentication authentication) {
        if (authentication == null || authentication.getPrincipal() == null) {
            throw new AccessDeniedException("Unauthenticated caller");
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof UUID uuid) {
            return uuid;
        }
        try {
            return UUID.fromString(principal.toString());
        } catch (IllegalArgumentException e) {
            throw new AccessDeniedException("Invalid authenticated principal identifier");
        }
    }

    private Instant[] resolvePeriod(Instant from, Instant to) {
        Instant now = Instant.now();
        Instant resolvedTo = (to != null) ? to : now;
        Instant resolvedFrom = (from != null) ? from : resolvedTo.minus(DEFAULT_PERIOD_DAYS, ChronoUnit.DAYS);

        if (resolvedFrom.isAfter(resolvedTo)) {
            throw new InvalidEventException("'from' must not be after 'to'");
        }

        long rangeDays = ChronoUnit.DAYS.between(resolvedFrom, resolvedTo);
        if (rangeDays > MAX_RANGE_DAYS) {
            throw new InvalidEventException(
                    "Date range must not exceed " + MAX_RANGE_DAYS + " days");
        }

        return new Instant[]{ resolvedFrom, resolvedTo };
    }
}
