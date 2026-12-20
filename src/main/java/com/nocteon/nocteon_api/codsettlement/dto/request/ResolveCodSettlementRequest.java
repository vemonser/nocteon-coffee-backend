package com.nocteon.nocteon_api.codsettlement.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ResolveCodSettlementRequest {

    @NotBlank
    @Size(max = 1000)
    private String resolutionNote;
}
