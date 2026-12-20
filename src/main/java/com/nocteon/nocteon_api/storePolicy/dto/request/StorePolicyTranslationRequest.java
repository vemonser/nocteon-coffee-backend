package com.nocteon.nocteon_api.storePolicy.dto.request;

import com.nocteon.nocteon_api.common.dto.TranslationRequest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class StorePolicyTranslationRequest implements TranslationRequest {

    @NotBlank(message = "{validation.policy.language.notBlank}")
    @Size(max = 10)
    private String language;

    @NotBlank(message = "{validation.policy.title.notBlank}")
    @Size(max = 200, message = "{validation.policy.title.size}")
    private String title;

    @NotBlank(message = "{validation.policy.content.notBlank}")
    @Size(max = 20000, message = "{validation.policy.content.size}")
    private String content;

    @Override
    public String getName() {
        return title;
    }
}
