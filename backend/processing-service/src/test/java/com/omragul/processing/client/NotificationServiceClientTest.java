package com.omragul.processing.client;

import com.omragul.processing.client.impl.NotificationServiceClientImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Field;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class NotificationServiceClientTest {

    private NotificationServiceClientImpl notificationServiceClient;
    private MockRestServiceServer mockServer;
    private final String secret = "test-secret-123";

    @BeforeEach
    void setUp() throws Exception {
        notificationServiceClient = new NotificationServiceClientImpl("http://localhost:8085", secret);

        RestClient.Builder builder = RestClient.builder().baseUrl("http://localhost:8085");
        mockServer = MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.build();

        Field field = NotificationServiceClientImpl.class.getDeclaredField("restClient");
        field.setAccessible(true);
        field.set(notificationServiceClient, restClient);
    }

    @Test
    @DisplayName("publishDocumentProcessed sends correct internal notification payload and headers")
    void testPublishDocumentProcessed() {
        UUID docId = UUID.randomUUID();
        UUID kbId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        mockServer.expect(requestTo("http://localhost:8085/internal/notifications"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Secret", secret))
                .andExpect(header("X-Internal-Secret", secret))
                .andExpect(header("X-Internal-Caller-Service", "processing-service"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.recipient_id").value(ownerId.toString()))
                .andExpect(jsonPath("$.type").value("DOCUMENT_PROCESSING"))
                .andExpect(jsonPath("$.title").value("Document Processing Completed"))
                .andExpect(jsonPath("$.source_service").value("PROCESSING_SERVICE"))
                .andExpect(jsonPath("$.source_event_type").value("DOCUMENT_PROCESSED"))
                .andExpect(jsonPath("$.source_event_id").value(jobId.toString()))
                .andRespond(withStatus(HttpStatus.CREATED));

        notificationServiceClient.publishDocumentProcessed(docId, kbId, ownerId, jobId);

        mockServer.verify();
    }

    @Test
    @DisplayName("publishDocumentFailed sends correct failure payload and headers")
    void testPublishDocumentFailed() {
        UUID docId = UUID.randomUUID();
        UUID kbId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        mockServer.expect(requestTo("http://localhost:8085/internal/notifications"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Service-Secret", secret))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.recipient_id").value(ownerId.toString()))
                .andExpect(jsonPath("$.type").value("DOCUMENT_PROCESSING"))
                .andExpect(jsonPath("$.title").value("Document Processing Failed"))
                .andExpect(jsonPath("$.source_service").value("PROCESSING_SERVICE"))
                .andExpect(jsonPath("$.source_event_type").value("DOCUMENT_FAILED"))
                .andExpect(jsonPath("$.source_event_id").value(jobId.toString()))
                .andExpect(jsonPath("$.metadata.error_code").value("EXTRACTION_FAILED"))
                .andRespond(withStatus(HttpStatus.CREATED));

        notificationServiceClient.publishDocumentFailed(docId, kbId, ownerId, jobId, "EXTRACTION_FAILED", "Corrupted PDF");

        mockServer.verify();
    }

    @Test
    @DisplayName("publishDocumentProcessed fails safely on downstream 500 error without throwing")
    void testFailSafeOnDownstreamError() {
        UUID docId = UUID.randomUUID();
        UUID kbId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        mockServer.expect(requestTo("http://localhost:8085/internal/notifications"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatCode(() -> notificationServiceClient.publishDocumentProcessed(docId, kbId, ownerId, jobId))
                .doesNotThrowAnyException();

        mockServer.verify();
    }
}
