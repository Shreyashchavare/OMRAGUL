package com.omragul.notification.service;

import com.omragul.notification.config.JpaConfig;
import com.omragul.notification.dto.request.IngestNotificationRequestDto;
import com.omragul.notification.dto.response.NotificationResponseDto;
import com.omragul.notification.entity.Notification;
import com.omragul.notification.enums.NotificationType;
import com.omragul.notification.repository.NotificationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Concurrency-focused integration tests for Notification Service.
 * <p>
 * Verifies real PostgreSQL database unique constraint behavior (idx_notifications_source_idempotency)
 * under high-concurrency race conditions, guaranteeing that concurrent duplicate requests produce exactly
 * one database record and all callers receive the identical notification entity.
 * </p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(JpaConfig.class)
class NotificationIngestionConcurrencyTest {

    static {
        System.setProperty("user.timezone", "UTC");
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
    }

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private NotificationRepository notificationRepository;

    private UUID testRecipientId;

    @BeforeEach
    void setUp() {
        notificationRepository.deleteAll();
        testRecipientId = UUID.randomUUID();
    }

    @Test
    @DisplayName("CONC-01: Multiple concurrent ingestion requests with the same idempotency key produce exactly one database record and same ID")
    void testConcurrentIngestionWithSameIdempotencyKey() throws InterruptedException {
        int threadCount = 10;
        String sourceService = "PROCESSING_SERVICE";
        String sourceEventId = "concurrent-event-" + UUID.randomUUID();

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);

        List<NotificationResponseDto> successfulResponses = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger failureCount = new AtomicInteger(0);
        List<Future<?>> futures = new ArrayList<>();

        for (int i = 0; i < threadCount; i++) {
            final int index = i;
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await(); // Release all threads at the exact same moment
                    IngestNotificationRequestDto request = IngestNotificationRequestDto.builder()
                            .recipientId(testRecipientId)
                            .type(NotificationType.DOCUMENT_PROCESSING)
                            .title("Processing Complete #" + index)
                            .message("Your document processing is complete.")
                            .metadata(Map.of("thread_index", index))
                            .sourceService(sourceService)
                            .sourceEventType("DOCUMENT_PROCESSED")
                            .sourceEventId(sourceEventId)
                            .build();

                    NotificationResponseDto response = notificationService.ingestNotification(request);
                    successfulResponses.add(response);
                } catch (Exception e) {
                    System.err.println("Unexpected concurrency error: " + e.getClass().getName() + ": " + e.getMessage());
                    failureCount.incrementAndGet();
                }
            }));
        }

        assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
        startLatch.countDown(); // Fire all threads simultaneously

        executor.shutdown();
        assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();

        // 1. Zero failures or unhandled exceptions across all threads
        assertThat(failureCount.get()).isEqualTo(0);
        assertThat(successfulResponses).hasSize(threadCount);

        // 2. Exactly one database record exists in PostgreSQL
        long dbRecordCount = notificationRepository.count();
        assertThat(dbRecordCount).isEqualTo(1L);

        // 3. All callers received the exact same notification ID
        UUID expectedId = successfulResponses.get(0).getId();
        assertThat(expectedId).isNotNull();
        for (NotificationResponseDto response : successfulResponses) {
            assertThat(response.getId()).isEqualTo(expectedId);
            assertThat(response.getSourceService()).isEqualTo(sourceService);
            assertThat(response.getSourceEventId()).isEqualTo(sourceEventId);
        }

        // 4. Verify database state matches expected recipient and source
        List<Notification> records = notificationRepository.findAll();
        assertThat(records).hasSize(1);
        assertThat(records.get(0).getId()).isEqualTo(expectedId);
        assertThat(records.get(0).getRecipientId()).isEqualTo(testRecipientId);
    }

    @Test
    @DisplayName("CONC-02: Different idempotency keys create separate notifications")
    void testDifferentIdempotencyKeysCreateSeparateNotifications() {
        String sourceService = "PROCESSING_SERVICE";
        String eventA = "event-A-" + UUID.randomUUID();
        String eventB = "event-B-" + UUID.randomUUID();

        IngestNotificationRequestDto requestA = IngestNotificationRequestDto.builder()
                .recipientId(testRecipientId)
                .type(NotificationType.DOCUMENT_PROCESSING)
                .title("Notice A")
                .message("Message A")
                .sourceService(sourceService)
                .sourceEventId(eventA)
                .build();

        IngestNotificationRequestDto requestB = IngestNotificationRequestDto.builder()
                .recipientId(testRecipientId)
                .type(NotificationType.DOCUMENT_PROCESSING)
                .title("Notice B")
                .message("Message B")
                .sourceService(sourceService)
                .sourceEventId(eventB)
                .build();

        NotificationResponseDto responseA = notificationService.ingestNotification(requestA);
        NotificationResponseDto responseB = notificationService.ingestNotification(requestB);

        assertThat(responseA.getId()).isNotNull();
        assertThat(responseB.getId()).isNotNull();
        assertThat(responseA.getId()).isNotEqualTo(responseB.getId());

        assertThat(notificationRepository.count()).isEqualTo(2L);
    }

    @Test
    @DisplayName("CONC-03: Requests without an idempotency key retain their existing behavior")
    void testRequestsWithoutIdempotencyKeyRetainExistingBehavior() {
        IngestNotificationRequestDto request1 = IngestNotificationRequestDto.builder()
                .recipientId(testRecipientId)
                .type(NotificationType.SYSTEM)
                .title("System Maintenance 1")
                .message("Scheduled downtime.")
                .sourceService(null)
                .sourceEventId(null)
                .build();

        IngestNotificationRequestDto request2 = IngestNotificationRequestDto.builder()
                .recipientId(testRecipientId)
                .type(NotificationType.SYSTEM)
                .title("System Maintenance 2")
                .message("Scheduled downtime.")
                .sourceService(null)
                .sourceEventId(null)
                .build();

        NotificationResponseDto response1 = notificationService.ingestNotification(request1);
        NotificationResponseDto response2 = notificationService.ingestNotification(request2);

        assertThat(response1.getId()).isNotNull();
        assertThat(response2.getId()).isNotNull();
        assertThat(response1.getId()).isNotEqualTo(response2.getId());

        assertThat(notificationRepository.count()).isEqualTo(2L);
    }

    @Test
    @DisplayName("CONC-04: An unrelated database failure is not silently converted into a successful duplicate response")
    void testUnrelatedDatabaseFailureIsNotSilentlyConverted() {
        // Build a notification where title exceeds column length limit (varchar(255))
        // causing a real PostgreSQL check/length constraint violation
        String overlongTitle = "A".repeat(300);

        IngestNotificationRequestDto request = IngestNotificationRequestDto.builder()
                .recipientId(testRecipientId)
                .type(NotificationType.SYSTEM)
                .title(overlongTitle)
                .message("Test message with invalid schema property")
                .sourceService("TEST_SERVICE")
                .sourceEventId("unrelated-fail-" + UUID.randomUUID())
                .build();

        // Must rethrow DataIntegrityViolationException and NOT return a success DTO
        assertThatThrownBy(() -> notificationService.ingestNotification(request))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(notificationRepository.count()).isEqualTo(0L);
    }
}
