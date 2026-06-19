package com.securebank.transaction.saga;

import com.securebank.transaction.domain.TransactionStatus;

import java.math.BigDecimal;

/**
 * Result of running the Transfer saga, returned to both the REST and gRPC adapters.
 */
public record TransferOutcome(
        String reference,
        TransactionStatus status,
        String reason,
        double fraudScore,
        BigDecimal sourceBalanceAfter
) {
}
