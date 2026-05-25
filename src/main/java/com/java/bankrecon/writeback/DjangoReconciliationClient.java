package com.java.bankrecon.writeback;

import com.java.bankrecon.domain.ReconciliationOutcome;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

/**
 * Optional fallback client to write reconciliation results back to Django.
 * In the primary flow, Django calls Java synchronously and reads the response body directly.
 * This client is kept as a safety valve for future async use or retry scenarios.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class DjangoReconciliationClient {

    private final RestTemplate restTemplate;

    @Value("${django.internal.base-url}")
    private String djangoBaseUrl;

    @Value("${django.internal.service-token}")
    private String serviceToken;

    /**
     * Posts reconciliation results to Django's internal endpoint.
     * Django's StatementUploadView already handles this via the synchronous response,
     * so this is only called when an explicit writeback is needed.
     */
    public void postResult(Integer reconciliationId, ReconciliationOutcome outcome) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Token " + serviceToken);
        headers.set("Content-Type", "application/json");

        String url = djangoBaseUrl + "/api/internal/banks/reconciliations/" + reconciliationId + "/results/";
        try {
            restTemplate.postForEntity(url, new HttpEntity<>(outcome, headers), Void.class);
            log.info("Posted reconciliation result for ID {} to Django", reconciliationId);
        } catch (RestClientException e) {
            log.warn("Failed to post reconciliation result to Django for ID {}: {}", reconciliationId, e.getMessage());
        }
    }
}

