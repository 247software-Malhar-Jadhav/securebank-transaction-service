package com.securebank.transaction.dto;

import java.math.BigDecimal;

/**
 * REST response for a completed/rejected/failed transfer.
 *
 * @param reference          business reference / idempotency key of the transfer
 * @param status             COMPLETED | REJECTED | FAILED
 * @param reason             human-readable detail (e.g. INSUFFICIENT_FUNDS, FRAUD_BLOCK)
 * @param fraudScore         0.0 (safe) .. 1.0 (fraud)
 * @param sourceBalanceAfter source balance after the transfer, when known
 */
public record TransferResponseDto(
        String reference,
        String status,
        String reason,
        double fraudScore,
        BigDecimal sourceBalanceAfter
) {
}
