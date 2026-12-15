package com.omragul.processing.client.impl;

import com.omragul.processing.client.NotificationServiceClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Synchronous bounded HTTP client implementation for Notification Service.
 * <p>
 * Executes blocking HTTP POST requests to {@code /internal/notifications} with:
 * <ul>
 *   <li>Connect timeout: 1000ms</li>
 *   <li>Read timeout: 3000ms (worst-case worker thread blocking: ~4000ms on downstream unresponsiveness)</li>
 *   <li>Fail-safe isolation: All transport and timeout exceptions are caught and logged as non-fatal warnings</li>
 *   <li>Fire-and-forget delivery: In V7, failed deliveries are dropped without persistent outbox/queue retry</li>
 * </ul>
 * </p>
 */
@Slf4j
@Component
public class NotificationServiceClientImpl implements NotificationServiceClient {

    private final RestClient restClient;
    private final String internalSecret;

    public NotificationServiceClientImpl(
            @Value("${processing.notification-service.url:${NOTIFICATION_SERVICE_URL:http://localhost:8085}}") String baseUrl,
            @Value("${internal.service.secret:}") String internalSecret
    ) {
        this.internalSecret = internalSecret;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(1000));
        factory.setReadTimeout(Duration.ofMillis(3000));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    @Override
    public void publishDocumentProcessed(UUID documentId, UUID knowledgeBaseId, UUID ownerId, UUID jobId) {
        if (ownerId == null) {
            log.debug("Skipping notification: ownerId is null for document {}", documentId);
            return;
        }

        try {
            Map<String, Object> metadata = new HashMap<>();
            if (documentId != null) metadata.put("document_id", documentId.toString());
            if (knowledgeBaseId != null) metadata.put("knowledge_base_id", knowledgeBaseId.toString());
            if (jobId != null) metadata.put("job_id", jobId.toString());

            Map<String, Object> payload = Map.of(
                    "recipient_id", ownerId.toString(),
                    "type", "DOCUMENT_PROCESSING",
                    "title", "Document Processing Completed",
                    "message", "Document processing completed successfully and is ready for search.",
                    "source_service", "PROCESSING_SERVICE",
                    "source_event_type", "DOCUMENT_PROCESSED",
                    "source_event_id", (jobId != null ? jobId.toString() : (documentId != null ? documentId.toString() : UUID.randomUUID().toString())),
                    "metadata", metadata
            );

            restClient.post()
                    .uri("/internal/notifications")
                    .header("X-Internal-Service-Secret", internalSecret)
                    .header("X-Internal-Secret", internalSecret)
                    .header("X-Internal-Caller-Service", "processing-service")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Successfully published DOCUMENT_PROCESSED notification for user {} (doc: {})", ownerId, documentId);
        } catch (Exception e) {
            log.warn("Non-fatal: failed to publish DOCUMENT_PROCESSED notification for doc {}: {}", documentId, e.getMessage());
        }
    }

    @Override
    public void publishDocumentFailed(UUID documentId, UUID knowledgeBaseId, UUID ownerId, UUID jobId, String errorCode, String errorMessage) {
        if (ownerId == null) {
            log.debug("Skipping notification: ownerId is null for document {}", documentId);
            return;
        }

        try {
            Map<String, Object> metadata = new HashMap<>();
            if (documentId != null) metadata.put("document_id", documentId.toString());
            if (knowledgeBaseId != null) metadata.put("knowledge_base_id", knowledgeBaseId.toString());
            if (jobId != null) metadata.put("job_id", jobId.toString());
            if (errorCode != null) metadata.put("error_code", errorCode);
            if (errorMessage != null) metadata.put("error_message", errorMessage);

            String displayError = (errorMessage != null && !errorMessage.isBlank()) ? errorMessage : (errorCode != null ? errorCode : "Unknown error");

            Map<String, Object> payload = Map.of(
                    "recipient_id", ownerId.toString(),
                    "type", "DOCUMENT_PROCESSING",
                    "title", "Document Processing Failed",
                    "message", "Processing failed for document: " + displayError,
                    "source_service", "PROCESSING_SERVICE",
                    "source_event_type", "DOCUMENT_FAILED",
                    "source_event_id", (jobId != null ? jobId.toString() : (documentId != null ? documentId.toString() : UUID.randomUUID().toString())),
                    "metadata", metadata
            );

            restClient.post()
                    .uri("/internal/notifications")
                    .header("X-Internal-Service-Secret", internalSecret)
                    .header("X-Internal-Secret", internalSecret)
                    .header("X-Internal-Caller-Service", "processing-service")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Successfully published DOCUMENT_FAILED notification for user {} (doc: {})", ownerId, documentId);
        } catch (Exception e) {
            log.warn("Non-fatal: failed to publish DOCUMENT_FAILED notification for doc {}: {}", documentId, e.getMessage());
        }
    }
}
