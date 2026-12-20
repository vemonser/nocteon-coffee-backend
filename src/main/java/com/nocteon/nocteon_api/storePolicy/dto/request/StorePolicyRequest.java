package com.nocteon.nocteon_api.storePolicy.dto.request;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class StorePolicyRequest {

    @Valid
    @NotEmpty(message = "{validation.policy.translations.notEmpty}")
    @Size(min = 2, message = "{validation.policy.translations.notEmpty}")
    private List<StorePolicyTranslationRequest> translations;

    private Boolean published;
}
