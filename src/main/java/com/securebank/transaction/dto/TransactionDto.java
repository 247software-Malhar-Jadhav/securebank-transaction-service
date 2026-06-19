package com.securebank.transaction.dto;

import com.securebank.transaction.domain.TransactionEntity;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Read model for GET /api/transactions/{reference} and account history.
 * Projected from {@link TransactionEntity} so the entity never leaks over the wire.
 */
public record TransactionDto(
        String reference,
        String fromAccountId,
        String toAccountId,
        BigDecimal amount,
        String currency,
        String status,
        Double fraudScore,
        String reason,
        OffsetDateTime createdAt
) {
    /** Map a persisted transaction to its DTO projection. */
    public static TransactionDto from(TransactionEntity e) {
        return new TransactionDto(
                e.getReference(),
                e.getFromAccountId(),
                e.getToAccountId(),
                e.getAmount(),
                e.getCurrency(),
                e.getStatus().name(),
                e.getFraudScore(),
                e.getReason(),
                e.getCreatedAt()
        );
    }
}
