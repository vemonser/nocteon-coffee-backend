package com.nocteon.nocteon_api.payment.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.payment.dto.response.PaymentWebhookEventDetailResponse;
import com.nocteon.nocteon_api.payment.dto.response.PaymentWebhookEventResponse;
import com.nocteon.nocteon_api.payment.enums.WebhookInboxStatus;
import com.nocteon.nocteon_api.payment.service.PaymentWebhookInboxService;

import lombok.RequiredArgsConstructor;

/**
 * Finance/admin view of the Paymob webhook inbox. The dashboard gate
 * ({@code dashboard:read}) also applies; the method authority is
 * {@code finance:reconcile}.
 */
@RestController
@RequestMapping("/api/dashboard/payment-webhooks")
@RequiredArgsConstructor
public class PaymentWebhookInboxController {

    private final PaymentWebhookInboxService inboxService;

    @GetMapping
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<PageResponse<PaymentWebhookEventResponse>>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) WebhookInboxStatus status) {
        return ResponseEntity.ok(ApiResponse.success(
                inboxService.list(page, size, status),
                "Payment webhook events retrieved"));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<PaymentWebhookEventDetailResponse>> get(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(
                inboxService.get(id),
                "Payment webhook event retrieved"));
    }

    @PostMapping("/{id}/replay")
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<PaymentWebhookEventDetailResponse>> replay(@PathVariable Long id) {
        inboxService.replay(id);
        return ResponseEntity.ok(ApiResponse.success(
                inboxService.get(id),
                "Payment webhook replayed"));
    }
}
