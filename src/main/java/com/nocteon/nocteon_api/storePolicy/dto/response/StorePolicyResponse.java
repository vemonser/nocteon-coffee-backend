package com.nocteon.nocteon_api.storePolicy.dto.response;

import java.time.Instant;
import java.util.List;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class StorePolicyResponse {

    private Long id;
    private String slug;
    private boolean published;
    private int version;
    private Instant createdAt;
    private Instant updatedAt;
    private Instant deletedAt;
    private List<StorePolicyTranslationResponse> translations;
}
