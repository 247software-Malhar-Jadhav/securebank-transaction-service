package com.securebank.transaction.event;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Domain event published to Kafka topic {@code securebank.transactions} after a transfer
 * COMPLETES (and after the DB commit). notification-service consumes it.
 *
 * <p>A record is used as an immutable, JSON-serializable event payload.
 */
public record TransactionCompletedEvent(
        String reference,
        String fromAccountId,
        String toAccountId,
        BigDecimal amount,
        String currency,
        String status,
        Double fraudScore,
        String initiatedBy,
        OffsetDateTime completedAt
) {
}
