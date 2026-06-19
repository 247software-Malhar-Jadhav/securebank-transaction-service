package com.securebank.transaction.saga;

import java.math.BigDecimal;

/**
 * Immutable input to the Transfer saga, decoupled from both the REST DTO and the gRPC
 * request message so the orchestrator has one stable internal contract.
 *
 * @param fromAccountId source account
 * @param toAccountId   destination account
 * @param amount        positive amount to move
 * @param currency      ISO-4217 code
 * @param description   optional statement text
 * @param initiatedBy   user id from the trusted X-User-Id header (or gateway)
 */
public record TransferCommand(
        String fromAccountId,
        String toAccountId,
        BigDecimal amount,
        String currency,
        String description,
        String initiatedBy
) {
}
