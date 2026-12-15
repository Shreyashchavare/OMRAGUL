package com.omragul.analytics.exception;

import com.omragul.analytics.dto.response.common.ErrorResponseDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler exceptionHandler;
    private MockHttpServletRequest request;

    @BeforeEach
    void setUp() {
        exceptionHandler = new GlobalExceptionHandler();
        request = new MockHttpServletRequest();
        request.setRequestURI("/api/v1/analytics/dashboard");
    }

    @Test
    @DisplayName("handleGeneralException returns generic error message without disclosing sensitive exception message")
    void handleGeneralException_masksSensitiveExceptionMessage() {
        String sensitiveDetails = "FATAL: password authentication failed for user 'postgres' at jdbc:postgresql://10.0.0.5:5432/analytics_db";
        Exception sensitiveException = new RuntimeException(sensitiveDetails);

        ResponseEntity<ErrorResponseDto> response = exceptionHandler.handleGeneralException(sensitiveException, request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getStatus()).isEqualTo(500);
        assertThat(response.getBody().getError()).isEqualTo("INTERNAL_SERVER_ERROR");
        assertThat(response.getBody().getMessage()).isEqualTo("An unexpected error occurred");
        assertThat(response.getBody().getMessage()).doesNotContain("postgres");
        assertThat(response.getBody().getMessage()).doesNotContain("FATAL");
        assertThat(response.getBody().getMessage()).doesNotContain(sensitiveDetails);
        assertThat(response.getBody().getPath()).isEqualTo("/api/v1/analytics/dashboard");
        assertThat(response.getBody().getTimestamp()).isNotNull();
    }
}
