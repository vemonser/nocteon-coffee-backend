package com.nocteon.nocteon_api.monitoring.entity;

import com.nocteon.nocteon_api.common.entity.BaseEntity;
import com.nocteon.nocteon_api.monitoring.enums.AlertSeverity;
import com.nocteon.nocteon_api.monitoring.enums.AlertType;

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

/**
 * A durable operational alert. Rows are append-only evidence that an operator
 * needed to know about a failure; context is JSON so a dashboard can render
 * facts without parsing the sentence.
 */
@Entity
@SuperBuilder
@Table(name = "system_alerts", indexes = {
        @Index(name = "idx_system_alerts_created", columnList = "created_at")
})
@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
public class SystemAlert extends BaseEntity {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 64)
    private AlertType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AlertSeverity severity;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    @Column(columnDefinition = "TEXT")
    private String context;
}
