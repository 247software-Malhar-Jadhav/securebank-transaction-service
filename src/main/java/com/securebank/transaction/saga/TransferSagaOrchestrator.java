package com.securebank.transaction.saga;

import com.securebank.contracts.account.v1.BalanceChangeResult;
import com.securebank.contracts.common.v1.Money;
import com.securebank.contracts.fraud.v1.ScoreResult;
import com.securebank.transaction.domain.TransactionStatus;
import com.securebank.transaction.mapper.MoneyMapper;
import com.securebank.transaction.repository.TransactionRepository;
import com.securebank.transaction.service.AccountClient;
import com.securebank.transaction.service.FraudClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * The Transfer SAGA orchestrator (Saga + Orchestration pattern).
 *
 * <p>A transfer spans three independently-owned services (fraud, account, this one) and
 * cannot use one ACID transaction across them. Instead we run an <b>orchestrated saga</b>:
 * a central coordinator (this class) drives a sequence of local steps, and if a later
 * step fails it issues a <b>compensating action</b> to semantically undo the earlier
 * one. The steps:
 *
 * <pre>
 *   1. FraudService.Score        — if decision == BLOCK -> REJECTED, stop (no money moved).
 *   2. AccountService.Debit      — if not applied (e.g. INSUFFICIENT_FUNDS) -> REJECTED, stop.
 *   3. AccountService.Credit     — if it FAILS -> COMPENSATE: Credit the source back with
 *                                   reference+"-comp", mark FAILED.
 *   4. On success                -> persist transaction + balanced double-entry ledger,
 *                                   status COMPLETED, then publish TransactionCompleted to
 *                                   Kafka AFTER the DB commit.
 * </pre>
 *
 * <p>Why no DB transaction wraps the whole method: steps 1–3 are remote gRPC calls that
 * may take time and must not pin a JDBC connection/row lock. The DB write happens in one
 * short transaction in {@link TransferPersistenceService} once the money has actually
 * moved. The saga's "rollback" is the compensating Credit, not a DB rollback.
 *
 * <p>Idempotency: the transaction {@code reference} is the idempotency key passed to
 * account-service on every Debit/Credit, so a retried step never double-applies.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TransferSagaOrchestrator {

    private final FraudClient fraudClient;
    private final AccountClient accountClient;
    private final TransactionRepository transactionRepository;
    private final TransferPersistenceService persistenceService;

    /**
     * Run the saga for one transfer and return its terminal outcome.
     */
    public TransferOutcome transfer(TransferCommand cmd) {
        // A unique, sortable business reference. Also the idempotency key downstream.
        String reference = "TXN-" + UUID.randomUUID();
        Money amount = MoneyMapper.toMoney(cmd.amount(), cmd.currency());

        log.info("SAGA start ref={} from={} to={} amount={} {}",
                reference, cmd.fromAccountId(), cmd.toAccountId(), cmd.amount(), cmd.currency());

        // ---------------------------------------------------------------------
        // STEP 1 — Fraud scoring. A BLOCK decision short-circuits before any money
        // moves: we record a REJECTED transaction and stop. (initiated_by doubles as
        // the customer id hint for the fraud model.)
        // ---------------------------------------------------------------------
        ScoreResult score = fraudClient.score(cmd.fromAccountId(), cmd.toAccountId(), amount, cmd.initiatedBy());
        double fraudScore = score.getScore();
        log.info("SAGA ref={} fraud decision={} score={}", reference, score.getDecision(), fraudScore);

        if ("BLOCK".equalsIgnoreCase(score.getDecision())) {
            persistenceService.recordTerminal(reference, cmd, TransactionStatus.REJECTED,
                    "FRAUD_BLOCK", fraudScore);
            return new TransferOutcome(reference, TransactionStatus.REJECTED, "FRAUD_BLOCK", fraudScore, null);
        }

        // ---------------------------------------------------------------------
        // STEP 2 — Debit the source. applied=false is a clean business decline
        // (e.g. INSUFFICIENT_FUNDS): record REJECTED and stop. No compensation needed
        // because nothing was applied.
        // ---------------------------------------------------------------------
        // Each leg needs its OWN idempotency key. account-service dedupes on the ref
        // alone, and the debit + credit of one transfer hit DIFFERENT accounts, so a
        // shared ref would make account-service treat the credit as a replay of the
        // debit and silently skip it (money would leave the source but never arrive).
        BalanceChangeResult debit = accountClient.debit(
                cmd.fromAccountId(), amount, reference + ":debit", cmd.description());

        if (!debit.getApplied()) {
            String reason = debit.getReason().isBlank() ? "DEBIT_DECLINED" : debit.getReason();
            log.info("SAGA ref={} debit declined reason={}", reference, reason);
            persistenceService.recordTerminal(reference, cmd, TransactionStatus.REJECTED, reason, fraudScore);
            return new TransferOutcome(reference, TransactionStatus.REJECTED, reason, fraudScore, null);
        }
        BigDecimal sourceBalanceAfterDebit = MoneyMapper.toBigDecimal(debit.getNewBalance());

        // ---------------------------------------------------------------------
        // STEP 3 — Credit the destination. This is the step that can leave the system
        // INCONSISTENT (source already debited). Two failure shapes:
        //   (a) applied=false  -> a business refusal (e.g. account FROZEN/CLOSED), or
        //   (b) an exception   -> infra failure after Resilience4j retries/CB.
        // Either way we MUST compensate.
        // ---------------------------------------------------------------------
        try {
            BalanceChangeResult credit = accountClient.credit(
                    cmd.toAccountId(), amount, reference + ":credit", cmd.description());

            if (!credit.getApplied()) {
                String reason = credit.getReason().isBlank() ? "CREDIT_DECLINED" : credit.getReason();
                return compensate(reference, cmd, amount, fraudScore, sourceBalanceAfterDebit, reason);
            }
        } catch (RuntimeException ex) {
            log.error("SAGA ref={} credit threw; entering compensation", reference, ex);
            return compensate(reference, cmd, amount, fraudScore, sourceBalanceAfterDebit,
                    "CREDIT_ERROR:" + ex.getClass().getSimpleName());
        }

        // ---------------------------------------------------------------------
        // STEP 4 — Success. Persist the COMPLETED transaction + balanced double-entry
        // ledger in one short DB transaction; the publisher emits TransactionCompleted
        // to Kafka AFTER that commit.
        // ---------------------------------------------------------------------
        persistenceService.recordCompleted(reference, cmd, fraudScore);
        log.info("SAGA done ref={} COMPLETED", reference);
        return new TransferOutcome(reference, TransactionStatus.COMPLETED, "OK",
                fraudScore, sourceBalanceAfterDebit);
    }

    /**
     * SAGA COMPENSATION ============================================================
     *
     * The source was already debited but the destination credit failed, so the system
     * is temporarily out of balance. We semantically UNDO the debit by crediting the
     * source back. We use a DISTINCT idempotency key ({@code reference + "-comp"}) so
     * account-service treats the refund as its own idempotent operation (and a retry of
     * the compensation itself never double-refunds).
     *
     * The transaction is recorded as FAILED with the original failure reason. If the
     * compensating credit ITSELF fails, we still record FAILED but flag the reason so an
     * operator/reconciliation job can settle it manually — this is the known "stuck saga"
     * edge that a transactional outbox + reconciliation would eventually heal.
     */
    private TransferOutcome compensate(String reference, TransferCommand cmd, Money amount,
                                       double fraudScore, BigDecimal sourceBalanceAfterDebit,
                                       String failureReason) {
        String compReference = reference + "-comp"; // distinct idempotency key for the refund
        log.warn("SAGA COMPENSATE ref={} refunding source {} via ref={} (reason={})",
                reference, cmd.fromAccountId(), compReference, failureReason);

        String reason = failureReason;
        try {
            BalanceChangeResult refund = accountClient.credit(
                    cmd.fromAccountId(), amount, compReference, "Compensation for " + reference);
            if (!refund.getApplied()) {
                reason = failureReason + ";COMPENSATION_NOT_APPLIED";
                log.error("SAGA ref={} compensation not applied: {}", reference, refund.getReason());
            }
        } catch (RuntimeException ex) {
            reason = failureReason + ";COMPENSATION_FAILED:" + ex.getClass().getSimpleName();
            log.error("SAGA ref={} compensation threw — manual reconciliation required", reference, ex);
        }

        persistenceService.recordTerminal(reference, cmd, TransactionStatus.FAILED, reason, fraudScore);
        return new TransferOutcome(reference, TransactionStatus.FAILED, reason,
                fraudScore, sourceBalanceAfterDebit);
    }
}
