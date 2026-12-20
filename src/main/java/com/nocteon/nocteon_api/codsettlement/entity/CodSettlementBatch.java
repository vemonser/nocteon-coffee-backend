package com.nocteon.nocteon_api.codsettlement.entity;

import java.math.BigDecimal;
import java.time.Instant;

import com.nocteon.nocteon_api.codsettlement.enums.CodSettlementStatus;
import com.nocteon.nocteon_api.common.entity.BaseEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

@Entity
@SuperBuilder
@Table(name = "cod_settlement_batches", indexes = {
        @Index(name = "idx_cod_settlement_batches_created", columnList = "created_at")
})
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
public class CodSettlementBatch extends BaseEntity {

    @Column(nullable = false, length = 120)
    private String courier;

    @Column(nullable = false, length = 120)
    private String reference;

    @Column(name = "period_start", nullable = false)
    private Instant periodStart;

    @Column(name = "period_end", nullable = false)
    private Instant periodEnd;

    @Column(name = "expected_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal expectedAmount;

    @Column(name = "collected_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal collectedAmount;

    @Column(name = "courier_fee", nullable = false, precision = 12, scale = 2)
    private BigDecimal courierFee;

    @Column(name = "difference_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal differenceAmount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CodSettlementStatus status;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @Column(name = "resolution_note", columnDefinition = "TEXT")
    private String resolutionNote;

    @Column(name = "resolved_by", length = 255)
    private String resolvedBy;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "created_by", length = 255)
    private String createdBy;
}
