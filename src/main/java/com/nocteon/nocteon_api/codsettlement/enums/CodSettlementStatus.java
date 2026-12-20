package com.nocteon.nocteon_api.codsettlement.enums;

public enum CodSettlementStatus {
    /** Reported cash differs from the expected order totals. */
    DISCREPANCY,
    /** Reported cash equals the expected order totals. */
    MATCHED,
    /** A discrepancy was reviewed and accepted/written off by finance. */
    RESOLVED
}
