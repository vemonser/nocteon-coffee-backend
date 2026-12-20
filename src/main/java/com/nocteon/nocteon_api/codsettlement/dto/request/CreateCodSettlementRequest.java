package com.nocteon.nocteon_api.codsettlement.dto.request;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CreateCodSettlementRequest {

    @NotBlank
    @Size(max = 120)
    private String courier;

    @NotBlank
    @Size(max = 120)
    private String reference;

    @NotNull
    private Instant periodStart;

    @NotNull
    private Instant periodEnd;

    @NotNull
    @DecimalMin("0.00")
    @Digits(integer = 10, fraction = 2)
    private BigDecimal collectedAmount;

    @NotNull
    @DecimalMin("0.00")
    @Digits(integer = 10, fraction = 2)
    private BigDecimal courierFee;

    @Size(max = 1000)
    private String notes;
}
