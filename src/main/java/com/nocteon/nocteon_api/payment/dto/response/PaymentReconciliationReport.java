package com.nocteon.nocteon_api.payment.dto.response;

import java.time.Instant;

public record PaymentReconciliationReport(
        int checked,
        int paid,
        int declined,
        int pending,
        int lateCaptured,
        int notFound,
        int duplicate,
        int ignored,
        int errors,
        Instant startedAt,
        Instant finishedAt) {
}
