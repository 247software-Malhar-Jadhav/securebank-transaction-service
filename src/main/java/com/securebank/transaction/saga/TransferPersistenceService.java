package com.securebank.transaction.saga;

import com.securebank.transaction.domain.EntryDirection;
import com.securebank.transaction.domain.LedgerEntryEntity;
import com.securebank.transaction.domain.TransactionEntity;
import com.securebank.transaction.domain.TransactionStatus;
import com.securebank.transaction.event.TransactionCompletedEvent;
import com.securebank.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Owns the short, atomic DB writes for the saga, kept separate from
 * {@link TransferSagaOrchestrator} so the long-running gRPC steps are NOT wrapped in a
 * database transaction (we never hold a JDBC connection across network calls).
 *
 * <p>Each method is its own {@code @Transactional} unit. The COMPLETED path also raises a
 * Spring application event that is published to Kafka only AFTER this transaction commits
 * (see {@code TransactionEventPublisher}).
 */
@Service
@RequiredArgsConstructor
public class TransferPersistenceService {

    private final TransactionRepository transactionRepository;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * Persist a terminal NON-completed transaction (REJECTED or FAILED). No ledger legs
     * are written because either no money moved (REJECTED) or it was compensated (FAILED).
     */
    @Transactional
    public void recordTerminal(String reference, TransferCommand cmd, TransactionStatus status,
                               String reason, double fraudScore) {
        transactionRepository.save(baseTransaction(reference, cmd, status, reason, fraudScore));
    }

    /**
     * Persist a COMPLETED transfer with its balanced double-entry ledger (one DEBIT leg
     * on the source, one CREDIT leg on the destination), then raise the completion event.
     */
    @Transactional
    public void recordCompleted(String reference, TransferCommand cmd, double fraudScore) {
        TransactionEntity tx = baseTransaction(reference, cmd, TransactionStatus.COMPLETED, "OK", fraudScore);

        OffsetDateTime now = tx.getCreatedAt();

        // DEBIT leg — source account loses the money.
        tx.addEntry(LedgerEntryEntity.builder()
                .id(UUID.randomUUID())
                .accountId(cmd.fromAccountId())
                .direction(EntryDirection.DEBIT)
                .amount(cmd.amount())
                .currency(cmd.currency())
                .createdAt(now)
                .build());

        // CREDIT leg — destination account gains the money. Equal amount/currency, so the
        // two legs net to zero and the ledger stays balanced.
        tx.addEntry(LedgerEntryEntity.builder()
                .id(UUID.randomUUID())
                .accountId(cmd.toAccountId())
                .direction(EntryDirection.CREDIT)
                .amount(cmd.amount())
                .currency(cmd.currency())
                .createdAt(now)
                .build());

        transactionRepository.save(tx);

        // Raise the event INSIDE the transaction; it is only handed to Kafka AFTER commit.
        eventPublisher.publishEvent(new TransactionCompletedEvent(
                reference, cmd.fromAccountId(), cmd.toAccountId(), cmd.amount(), cmd.currency(),
                TransactionStatus.COMPLETED.name(), fraudScore, cmd.initiatedBy(), now));
    }

    private TransactionEntity baseTransaction(String reference, TransferCommand cmd,
                                              TransactionStatus status, String reason, double fraudScore) {
        return TransactionEntity.builder()
                .id(UUID.randomUUID())
                .reference(reference)
                .fromAccountId(cmd.fromAccountId())
                .toAccountId(cmd.toAccountId())
                .amount(cmd.amount())
                .currency(cmd.currency())
                .status(status)
                .reason(reason)
                .fraudScore(fraudScore)
                .initiatedBy(cmd.initiatedBy())
                .createdAt(OffsetDateTime.now())
                .build();
    }
}
