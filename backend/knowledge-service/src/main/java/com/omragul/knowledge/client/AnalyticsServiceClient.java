package com.omragul.knowledge.client;

import java.util.UUID;

/**
 * Client for publishing document lifecycle events to the Analytics Service.
 */
public interface AnalyticsServiceClient {

    /**
     * Publishes a DOCUMENT_UPLOADED event to analytics-service asynchronously.
     * Guaranteed fail-safe: failures are logged and will not disrupt document creation.
     *
     * @param documentId      unique ID of the uploaded document
     * @param knowledgeBaseId ID of the knowledge base containing the document
     * @param ownerId         ID of the user who owns the document
     * @param mimeType        MIME type of the document
     */
    void publishDocumentUploaded(UUID documentId, UUID knowledgeBaseId, UUID ownerId, String mimeType);
}
