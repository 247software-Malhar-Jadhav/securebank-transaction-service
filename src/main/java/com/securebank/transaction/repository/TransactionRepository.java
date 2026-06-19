package com.securebank.transaction.repository;

import com.securebank.transaction.domain.TransactionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for transactions. Lookups are by business reference
 * (GetTransaction / GET /{reference}) and by account (account history).
 */
public interface TransactionRepository extends JpaRepository<TransactionEntity, UUID> {

    /** Used by GetTransaction RPC and GET /api/transactions/{reference}. */
    Optional<TransactionEntity> findByReference(String reference);

    /** True if a transfer with this reference already exists (idempotency guard). */
    boolean existsByReference(String reference);

    /**
     * Account history: every transaction where the account is either the source or the
     * destination, newest first. Reads this service's own ledger only.
     */
    List<TransactionEntity> findByFromAccountIdOrToAccountIdOrderByCreatedAtDesc(
            String fromAccountId, String toAccountId);
}
