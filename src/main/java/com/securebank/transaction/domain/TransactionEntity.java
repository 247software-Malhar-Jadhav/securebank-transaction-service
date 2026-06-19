package com.securebank.transaction.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * JPA entity for {@code ledger.transactions} — one row per Transfer saga.
 *
 * <p>Deliberately NOT exposed over REST/gRPC directly: the {@code dto} package and the
 * proto messages are the wire types (DTOs ≠ entities, per platform conventions).
 */
@Entity
@Table(name = "transactions", schema = "ledger")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TransactionEntity {

    @Id
    private UUID id;

    /** Unique business reference; also the idempotency key forwarded to account-service. */
    @Column(nullable = false, unique = true, length = 64)
    private String reference;

    @Column(name = "from_account_id", nullable = false, length = 64)
    private String fromAccountId;

    @Column(name = "to_account_id", nullable = false, length = 64)
    private String toAccountId;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private TransactionStatus status;

    @Column(name = "fraud_score")
    private Double fraudScore;

    @Column(length = 255)
    private String reason;

    @Column(name = "initiated_by", length = 64)
    private String initiatedBy;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    /**
     * The two (or more) double-entry legs for this transaction. Cascade-persisted with
     * the parent so writing the saga outcome is a single atomic JPA flush.
     */
    @OneToMany(mappedBy = "transaction", cascade = CascadeType.ALL, fetch = FetchType.LAZY, orphanRemoval = true)
    @Builder.Default
    private List<LedgerEntryEntity> entries = new ArrayList<>();

    /** Convenience helper that keeps both sides of the bidirectional relation consistent. */
    public void addEntry(LedgerEntryEntity entry) {
        entry.setTransaction(this);
        this.entries.add(entry);
    }
}
