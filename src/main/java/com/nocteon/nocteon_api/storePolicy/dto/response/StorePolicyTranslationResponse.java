package com.nocteon.nocteon_api.storePolicy.dto.response;

import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
public class StorePolicyTranslationResponse {

    private String language;
    private String title;
    private String content;
}
