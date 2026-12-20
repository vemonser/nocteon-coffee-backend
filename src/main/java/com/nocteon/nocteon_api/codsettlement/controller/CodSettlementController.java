package com.nocteon.nocteon_api.codsettlement.controller;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.nocteon.nocteon_api.codsettlement.dto.request.CreateCodSettlementRequest;
import com.nocteon.nocteon_api.codsettlement.dto.request.ResolveCodSettlementRequest;
import com.nocteon.nocteon_api.codsettlement.dto.response.CodSettlementResponse;
import com.nocteon.nocteon_api.codsettlement.service.CodSettlementService;
import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.auth.security.UserPrincipal;

import lombok.RequiredArgsConstructor;

/**
 * Admin-only COD courier reconciliation. The dashboard gate
 * ({@code dashboard:read}) also applies; the method authority is the
 * finance-only {@code finance:reconcile}.
 */
@RestController
@RequestMapping("/api/dashboard/cod-settlements")
@RequiredArgsConstructor
public class CodSettlementController {

    private final CodSettlementService codSettlementService;

    @PostMapping
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<CodSettlementResponse>> create(
            @Valid @RequestBody CreateCodSettlementRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(
                        codSettlementService.create(request, actorOf(principal)),
                        "COD settlement batch created"));
    }

    @GetMapping
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<PageResponse<CodSettlementResponse>>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success(
                codSettlementService.list(page, size),
                "COD settlement batches retrieved"));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<CodSettlementResponse>> get(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.success(
                codSettlementService.get(id),
                "COD settlement batch retrieved"));
    }

    @PostMapping("/{id}/resolve")
    @PreAuthorize("hasAuthority('finance:reconcile')")
    public ResponseEntity<ApiResponse<CodSettlementResponse>> resolve(
            @PathVariable Long id,
            @Valid @RequestBody ResolveCodSettlementRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.success(
                codSettlementService.resolve(id, request, actorOf(principal)),
                "COD settlement discrepancy resolved"));
    }

    private static String actorOf(UserPrincipal principal) {
        if (principal == null || principal.getUser() == null || principal.getUser().getEmail() == null) {
            return "system";
        }
        return principal.getUser().getEmail();
    }
}
