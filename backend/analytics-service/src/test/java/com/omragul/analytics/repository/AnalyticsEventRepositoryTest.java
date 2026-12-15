package com.omragul.analytics.repository;

import com.omragul.analytics.entity.AnalyticsEvent;
import com.omragul.analytics.enums.EventStatus;
import com.omragul.analytics.enums.EventType;
import com.omragul.analytics.enums.SourceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Persistence integration tests using Testcontainers PostgreSQL.
 * Tests run against a real database with Flyway migrations applied.
 */
@DataJpaTest
@Testcontainers
class AnalyticsEventRepositoryTest {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17")
            .withDatabaseName("analytics_test_db")
            .withUsername("test")
            .withPassword("test");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
    }

    @Autowired
    private AnalyticsEventRepository repository;

    private Instant from;
    private Instant to;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        to = Instant.now();
        from = to.minus(30, ChronoUnit.DAYS);
    }

    private AnalyticsEvent buildEvent(EventType type, EventStatus status) {
        return AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(type)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(10))
                .receivedAt(Instant.now())
                .status(status)
                .build();
    }

    @Test
    void findByEventId_whenExists_returnsEvent() {
        UUID eventId = UUID.randomUUID();
        AnalyticsEvent event = AnalyticsEvent.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .build();
        repository.save(event);

        Optional<AnalyticsEvent> found = repository.findByEventId(eventId);

        assertThat(found).isPresent();
        assertThat(found.get().getEventId()).isEqualTo(eventId);
    }

    @Test
    void findByEventId_whenNotExists_returnsEmpty() {
        Optional<AnalyticsEvent> found = repository.findByEventId(UUID.randomUUID());
        assertThat(found).isEmpty();
    }

    @Test
    void countDocumentEventsByPeriod_countsOnlyDocumentEvents() {
        repository.save(buildEvent(EventType.DOCUMENT_UPLOADED, EventStatus.SUCCESS));
        repository.save(buildEvent(EventType.DOCUMENT_PROCESSED, EventStatus.SUCCESS));
        repository.save(buildEvent(EventType.QUERY_SUCCEEDED, EventStatus.SUCCESS));

        long count = repository.countDocumentEventsByPeriod(from, to);

        assertThat(count).isEqualTo(2L);
    }

    @Test
    void countQueryEventsByPeriod_countsOnlyQueryEvents() {
        repository.save(buildEvent(EventType.QUERY_EXECUTED, EventStatus.SUCCESS));
        repository.save(buildEvent(EventType.QUERY_FAILED, EventStatus.FAILURE));
        repository.save(buildEvent(EventType.DOCUMENT_UPLOADED, EventStatus.SUCCESS));

        long count = repository.countQueryEventsByPeriod(from, to);

        assertThat(count).isEqualTo(2L);
    }

    @Test
    void countQueryEventsByPeriod_withCorrelatedSuccessfulAndFailedQueries_countsEachQueryOnce() {
        UUID query1CorrelationId = UUID.randomUUID();
        UUID query2CorrelationId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        // Query 1: Successful query emitting QUERY_EXECUTED and QUERY_SUCCEEDED with same correlationId
        AnalyticsEvent q1Executed = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_EXECUTED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(10))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(actorId)
                .correlationId(query1CorrelationId)
                .resourceId(query1CorrelationId.toString())
                .durationMs(100L)
                .build();

        AnalyticsEvent q1Succeeded = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_SUCCEEDED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(9))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(actorId)
                .correlationId(query1CorrelationId)
                .resourceId(query1CorrelationId.toString())
                .durationMs(100L)
                .build();

        // Query 2: Failed query emitting QUERY_EXECUTED and QUERY_FAILED with same correlationId
        AnalyticsEvent q2Executed = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_EXECUTED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .receivedAt(Instant.now())
                .status(EventStatus.FAILURE)
                .actorId(actorId)
                .correlationId(query2CorrelationId)
                .resourceId(query2CorrelationId.toString())
                .durationMs(50L)
                .build();

        AnalyticsEvent q2Failed = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_FAILED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(4))
                .receivedAt(Instant.now())
                .status(EventStatus.FAILURE)
                .actorId(actorId)
                .correlationId(query2CorrelationId)
                .resourceId(query2CorrelationId.toString())
                .durationMs(50L)
                .build();

        repository.save(q1Executed);
        repository.save(q1Succeeded);
        repository.save(q2Executed);
        repository.save(q2Failed);

        // Verification 1: Exactly 2 distinct queries counted, NOT 4
        long totalQueries = repository.countQueryEventsByPeriod(from, to);
        assertThat(totalQueries).isEqualTo(2L);

        // Verification 2: Exactly 1 succeeded, exactly 1 failed
        long succeeded = repository.countByEventTypeAndPeriod(EventType.QUERY_SUCCEEDED, from, to);
        long failed = repository.countByEventTypeAndPeriod(EventType.QUERY_FAILED, from, to);
        assertThat(succeeded).isEqualTo(1L);
        assertThat(failed).isEqualTo(1L);

        // Verification 3: Status aggregation
        long successStatusQueries = repository.countQueryEventsByStatusAndPeriod(EventStatus.SUCCESS, from, to);
        long failureStatusQueries = repository.countQueryEventsByStatusAndPeriod(EventStatus.FAILURE, from, to);
        assertThat(successStatusQueries).isEqualTo(1L);
        assertThat(failureStatusQueries).isEqualTo(1L);

        // Verification 4: Actor-scoped query counts
        long actorTotalQueries = repository.countQueryEventsByActorIdAndPeriod(actorId, from, to);
        assertThat(actorTotalQueries).isEqualTo(2L);

        // Verification 5: Average duration is correctly calculated: (100+100+50+50)/4 = 75.0
        Double avgDuration = repository.avgQueryDurationMs(from, to);
        assertThat(avgDuration).isNotNull();
        assertThat(avgDuration).isEqualTo(75.0);
    }

    @Test
    void sumInputTokensByPeriod_sumsOnlyModelUsageEvents() {
        AnalyticsEvent usageEvent1 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.MODEL_USAGE)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(10))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .inputTokens(100)
                .outputTokens(50)
                .build();

        AnalyticsEvent usageEvent2 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.MODEL_USAGE)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .inputTokens(200)
                .outputTokens(80)
                .build();

        // Non-usage event — should not affect token sums
        AnalyticsEvent nonUsage = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(3))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .build();

        repository.save(usageEvent1);
        repository.save(usageEvent2);
        repository.save(nonUsage);

        assertThat(repository.sumInputTokensByPeriod(from, to)).isEqualTo(300L);
        assertThat(repository.sumOutputTokensByPeriod(from, to)).isEqualTo(130L);
    }

    @Test
    void countDistinctActiveUsersByPeriod_countsDistinctActorIds() {
        UUID actor1 = UUID.randomUUID();
        UUID actor2 = UUID.randomUUID();

        // actor1 has two events — should be counted once
        AnalyticsEvent e1 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_SUCCEEDED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(20))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(actor1)
                .build();

        AnalyticsEvent e2 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_SUCCEEDED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(10))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(actor1)
                .build();

        AnalyticsEvent e3 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.QUERY_SUCCEEDED)
                .sourceService(SourceService.RAG_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(actor2)
                .build();

        repository.save(e1);
        repository.save(e2);
        repository.save(e3);

        long distinctUsers = repository.countDistinctActiveUsersByPeriod(from, to);
        assertThat(distinctUsers).isEqualTo(2L);
    }

    @Test
    void duplicateEventId_throwsConstraintViolation() {
        UUID eventId = UUID.randomUUID();

        AnalyticsEvent first = AnalyticsEvent.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(10))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .build();

        repository.saveAndFlush(first);

        AnalyticsEvent duplicate = AnalyticsEvent.builder()
                .eventId(eventId)
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(Instant.now().minusSeconds(5))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .build();

        org.junit.jupiter.api.Assertions.assertThrows(
                Exception.class,
                () -> repository.saveAndFlush(duplicate),
                "Expected unique constraint violation on event_id"
        );
    }

    @Test
    void findRecentEventsByActorIdAndPeriod_filtersByActorAndDateRange() {
        UUID targetActor = UUID.randomUUID();
        UUID otherActor = UUID.randomUUID();

        Instant rangeFrom = Instant.now().minus(7, ChronoUnit.DAYS);
        Instant rangeTo = Instant.now().minus(1, ChronoUnit.DAYS);

        // Event 1: targetActor, within range (newer)
        AnalyticsEvent e1 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(rangeFrom.plus(3, ChronoUnit.DAYS))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(targetActor)
                .build();

        // Event 2: targetActor, within range (older)
        AnalyticsEvent e2 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(rangeFrom.plus(1, ChronoUnit.DAYS))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(targetActor)
                .build();

        // Event 3: targetActor, before range (must be excluded)
        AnalyticsEvent e3 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(rangeFrom.minus(1, ChronoUnit.DAYS))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(targetActor)
                .build();

        // Event 4: targetActor, after range (must be excluded)
        AnalyticsEvent e4 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_UPLOADED)
                .sourceService(SourceService.KNOWLEDGE_SERVICE)
                .occurredAt(rangeTo.plus(1, ChronoUnit.DAYS))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(targetActor)
                .build();

        // Event 5: otherActor, within range (must be excluded due to user isolation)
        AnalyticsEvent e5 = AnalyticsEvent.builder()
                .eventId(UUID.randomUUID())
                .eventType(EventType.DOCUMENT_PROCESSED)
                .sourceService(SourceService.PROCESSING_SERVICE)
                .occurredAt(rangeFrom.plus(2, ChronoUnit.DAYS))
                .receivedAt(Instant.now())
                .status(EventStatus.SUCCESS)
                .actorId(otherActor)
                .build();

        repository.save(e1);
        repository.save(e2);
        repository.save(e3);
        repository.save(e4);
        repository.save(e5);

        java.util.List<AnalyticsEvent> results = repository.findRecentEventsByActorIdAndPeriod(
                targetActor, rangeFrom, rangeTo, org.springframework.data.domain.PageRequest.of(0, 10));

        assertThat(results).hasSize(2);
        assertThat(results.get(0).getEventId()).isEqualTo(e1.getEventId());
        assertThat(results.get(1).getEventId()).isEqualTo(e2.getEventId());

        // Test max limit / pagination
        java.util.List<AnalyticsEvent> limited = repository.findRecentEventsByActorIdAndPeriod(
                targetActor, rangeFrom, rangeTo, org.springframework.data.domain.PageRequest.of(0, 1));
        assertThat(limited).hasSize(1);
        assertThat(limited.get(0).getEventId()).isEqualTo(e1.getEventId());
    }
}
