package com.omragul.processing.client;

import java.util.UUID;

/**
 * Client for publishing document processing completion and failure events to Analytics Service.
 */
public interface AnalyticsServiceClient {

    /**
     * Publishes a DOCUMENT_PROCESSED event to analytics-service asynchronously.
     * Guaranteed fail-safe: failures are logged and will not disrupt pipeline execution.
     *
     * @param documentId      unique ID of the processed document
     * @param knowledgeBaseId ID of the knowledge base containing the document
     * @param ownerId         ID of the user who owns the document
     */
    void publishDocumentProcessed(UUID documentId, UUID knowledgeBaseId, UUID ownerId);

    /**
     * Publishes a DOCUMENT_FAILED event to analytics-service asynchronously.
     * Guaranteed fail-safe: failures are logged and will not disrupt pipeline execution.
     *
     * @param documentId      unique ID of the failed document
     * @param knowledgeBaseId ID of the knowledge base containing the document
     * @param ownerId         ID of the user who owns the document
     * @param errorCode       error code explaining the failure
     * @param errorMessage    error message details
     */
    void publishDocumentFailed(UUID documentId, UUID knowledgeBaseId, UUID ownerId, String errorCode, String errorMessage);
}
