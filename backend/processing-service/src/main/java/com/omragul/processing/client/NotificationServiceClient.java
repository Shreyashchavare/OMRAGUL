package com.omragul.processing.client;

import java.util.UUID;

/**
 * Client for publishing user-facing notifications to Notification Service.
 * <p>
 * In V7, notification delivery is executed synchronously over bounded HTTP (RestClient)
 * with bounded connect (1000ms) and read (3000ms) timeouts. Delivery is fail-safe:
 * HTTP exceptions and timeouts are logged as non-fatal warnings and will not disrupt or roll back
 * document processing pipeline execution.
 * </p>
 */
public interface NotificationServiceClient {

    /**
     * Publishes a DOCUMENT_PROCESSING completion notification to notification-service synchronously.
     * Guaranteed fail-safe: failures and timeouts are logged as non-fatal warnings and will not disrupt pipeline execution.
     * Bounded by 1000ms connect and 3000ms read timeouts.
     *
     * @param documentId      unique ID of the processed document
     * @param knowledgeBaseId ID of the knowledge base containing the document
     * @param ownerId         ID of the recipient user
     * @param jobId           ID of the processing job
     */
    void publishDocumentProcessed(UUID documentId, UUID knowledgeBaseId, UUID ownerId, UUID jobId);

    /**
     * Publishes a DOCUMENT_PROCESSING failure notification to notification-service synchronously.
     * Guaranteed fail-safe: failures and timeouts are logged as non-fatal warnings and will not disrupt pipeline execution.
     * Bounded by 1000ms connect and 3000ms read timeouts.
     *
     * @param documentId      unique ID of the failed document
     * @param knowledgeBaseId ID of the knowledge base containing the document
     * @param ownerId         ID of the recipient user
     * @param jobId           ID of the processing job
     * @param errorCode       error code explaining the failure
     * @param errorMessage    error message details
     */
    void publishDocumentFailed(UUID documentId, UUID knowledgeBaseId, UUID ownerId, UUID jobId, String errorCode, String errorMessage);
}
