package com.nocteon.nocteon_api.storePolicy.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.nocteon.nocteon_api.common.dto.ApiResponse;
import com.nocteon.nocteon_api.common.dto.LookupFilterRequest;
import com.nocteon.nocteon_api.common.dto.PageResponse;
import com.nocteon.nocteon_api.storePolicy.dto.request.StorePolicyRequest;
import com.nocteon.nocteon_api.storePolicy.dto.response.StorePolicyResponse;
import com.nocteon.nocteon_api.storePolicy.service.StorePolicyService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/dashboard/policies")
@Validated
@RequiredArgsConstructor
public class StorePolicyController {

    private final StorePolicyService storePolicyService;

    @GetMapping
    @PreAuthorize("hasAuthority('policy:read')")
    public ResponseEntity<ApiResponse<PageResponse<StorePolicyResponse>>> getAll(
            @Valid @ModelAttribute LookupFilterRequest filter) {
        return ResponseEntity.ok(ApiResponse.success(
                storePolicyService.getAll(filter), "Policies retrieved"));
    }

    @GetMapping("/deleted")
    @PreAuthorize("hasAuthority('policy:read')")
    public ResponseEntity<ApiResponse<PageResponse<StorePolicyResponse>>> getAllDeleted(
            @Valid @ModelAttribute LookupFilterRequest filter) {
        return ResponseEntity.ok(ApiResponse.success(
                storePolicyService.getAllDeleted(filter), "Deleted policies retrieved"));
    }

    @GetMapping("/{slug}")
    @PreAuthorize("hasAuthority('policy:read')")
    public ResponseEntity<ApiResponse<StorePolicyResponse>> getBySlug(@PathVariable String slug) {
        return ResponseEntity.ok(ApiResponse.success(
                storePolicyService.getBySlug(slug), "Policy retrieved"));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('policy:create')")
    public ResponseEntity<ApiResponse<StorePolicyResponse>> create(
            @Valid @RequestBody StorePolicyRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(storePolicyService.create(request), "Policy created"));
    }

    @PutMapping("/{slug}")
    @PreAuthorize("hasAuthority('policy:update')")
    public ResponseEntity<ApiResponse<StorePolicyResponse>> update(
            @PathVariable String slug,
            @Valid @RequestBody StorePolicyRequest request) {
        return ResponseEntity.ok(ApiResponse.success(
                storePolicyService.update(slug, request), "Policy updated"));
    }

    @DeleteMapping("/{slug}")
    @PreAuthorize("hasAuthority('policy:delete')")
    public ResponseEntity<Void> delete(@PathVariable String slug) {
        storePolicyService.delete(slug);
        return ResponseEntity.noContent().build();
    }

    @PatchMapping("/{id}/restore")
    @PreAuthorize("hasAuthority('policy:delete')")
    public ResponseEntity<ApiResponse<Void>> restore(@PathVariable Long id) {
        storePolicyService.restore(id);
        return ResponseEntity.ok(ApiResponse.success(null, "Policy restored"));
    }

    @DeleteMapping("/{id}/permanent")
    @PreAuthorize("hasAuthority('policy:delete')")
    public ResponseEntity<Void> permanentDelete(@PathVariable Long id) {
        storePolicyService.permanentDelete(id);
        return ResponseEntity.noContent().build();
    }
}
