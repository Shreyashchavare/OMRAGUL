package com.omragul.knowledge.client.impl;

import com.omragul.knowledge.client.AnalyticsServiceClient;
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
            @Value("${knowledge.analytics-service.url:${ANALYTICS_SERVICE_URL:http://localhost:8084}}") String baseUrl,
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
    public void publishDocumentUploaded(UUID documentId, UUID knowledgeBaseId, UUID ownerId, String mimeType) {
        if (documentId == null) {
            return;
        }

        try {
            Map<String, Object> payload = Map.of(
                    "event_id", UUID.randomUUID().toString(),
                    "event_type", "DOCUMENT_UPLOADED",
                    "source_service", "KNOWLEDGE_SERVICE",
                    "status", "SUCCESS",
                    "occurred_at", Instant.now().toString(),
                    "actor_id", (ownerId != null ? ownerId.toString() : UUID.randomUUID().toString()),
                    "metadata", Map.of(
                            "document_id", documentId.toString(),
                            "knowledge_base_id", (knowledgeBaseId != null ? knowledgeBaseId.toString() : ""),
                            "mime_type", (mimeType != null ? mimeType : "application/octet-stream")
                    )
            );

            restClient.post()
                    .uri("/internal/events")
                    .header("X-Internal-Service-Secret", internalSecret)
                    .header("X-Internal-Secret", internalSecret)
                    .header("X-Internal-Caller-Service", "knowledge-service")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();

            log.info("Successfully published DOCUMENT_UPLOADED analytics event for doc: {}", documentId);
        } catch (Exception e) {
            log.warn("Non-fatal: failed to publish DOCUMENT_UPLOADED analytics event for doc {}: {}", documentId, e.getMessage());
        }
    }
}
