package com.omragul.processing.client.impl;

import com.omragul.processing.client.AnalyticsServiceClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Component
public class AnalyticsServiceClientImpl implements AnalyticsServiceClient {

    private final RestClient restClient;
    private final String internalSecret;

    public AnalyticsServiceClientImpl(
            @Value("${processing.analytics-service.url:${ANALYTICS_SERVICE_URL:http://localhost:8084}}") String baseUrl,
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
    public void publishDocumentProcessed(UUID documentId, UUID knowledgeBaseId, UUID ownerId) {
        if (documentId == null) {
            return;
        }

        try {
            Map<String, Object> payload = Map.of(
                    "event_id", UUID.randomUUID().toString(),
                    "event_type", "DOCUMENT_PROCESSED",
                    "source_service", "PROCESSING_SERVICE",
                    "status", "SUCCESS",
                    "occurred_at", Instant.now().toString(),
                    "actor_id", (ownerId != null ? ownerId.toString() : UUID.randomUUID().toString()),
                    "metadata", Map.of(
                            "document_id", documentId.toString(),
                            "knowledge_base_id", (knowledgeBaseId != null ? knowledgeBaseId.toString() : "")
                    )
            );

            restClient.post()
                    .uri("/internal/events")
                    .header("X-Internal-Service-Secret", internalSecret)
                    .header("X-Internal-Secret", internalSecret)
                    .header("X-Internal-Caller-Service", "processing-service")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Successfully published DOCUMENT_PROCESSED analytics event for doc: {}", documentId);
        } catch (Exception e) {
            log.warn("Non-fatal: failed to publish DOCUMENT_PROCESSED analytics event for doc {}: {}", documentId, e.getMessage());
        }
    }

    @Override
    public void publishDocumentFailed(UUID documentId, UUID knowledgeBaseId, UUID ownerId, String errorCode, String errorMessage) {
        if (documentId == null) {
            return;
        }

        try {
            Map<String, Object> payload = Map.of(
                    "event_id", UUID.randomUUID().toString(),
                    "event_type", "DOCUMENT_FAILED",
                    "source_service", "PROCESSING_SERVICE",
                    "status", "FAILURE",
                    "occurred_at", Instant.now().toString(),
                    "actor_id", (ownerId != null ? ownerId.toString() : UUID.randomUUID().toString()),
                    "metadata", Map.of(
                            "document_id", documentId.toString(),
                            "knowledge_base_id", (knowledgeBaseId != null ? knowledgeBaseId.toString() : ""),
                            "error_code", (errorCode != null ? errorCode : "UNKNOWN_ERROR"),
                            "error_message", (errorMessage != null ? errorMessage : "Processing failed")
                    )
            );

            restClient.post()
                    .uri("/internal/events")
                    .header("X-Internal-Service-Secret", internalSecret)
                    .header("X-Internal-Secret", internalSecret)
                    .header("X-Internal-Caller-Service", "processing-service")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Successfully published DOCUMENT_FAILED analytics event for doc: {}", documentId);
        } catch (Exception e) {
            log.warn("Non-fatal: failed to publish DOCUMENT_FAILED analytics event for doc {}: {}", documentId, e.getMessage());
        }
    }
}
