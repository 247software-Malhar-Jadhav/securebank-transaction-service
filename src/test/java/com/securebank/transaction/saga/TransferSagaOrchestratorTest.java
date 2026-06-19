package com.securebank.transaction.saga;

import com.securebank.contracts.account.v1.BalanceChangeResult;
import com.securebank.contracts.common.v1.Money;
import com.securebank.contracts.fraud.v1.ScoreResult;
import com.securebank.transaction.domain.TransactionStatus;
import com.securebank.transaction.repository.TransactionRepository;
import com.securebank.transaction.service.AccountClient;
import com.securebank.transaction.service.FraudClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the saga's branching: fraud block, insufficient funds, happy path, and
 * the compensation path (the most important invariant — money must not be left half-moved).
 */
@ExtendWith(MockitoExtension.class)
class TransferSagaOrchestratorTest {

    @Mock FraudClient fraudClient;
    @Mock AccountClient accountClient;
    @Mock TransactionRepository transactionRepository;
    @Mock TransferPersistenceService persistenceService;

    @InjectMocks TransferSagaOrchestrator orchestrator;

    private TransferCommand cmd() {
        return new TransferCommand("acc-1", "acc-2", new BigDecimal("100.00"), "INR", "rent", "user-1");
    }

    private ScoreResult score(String decision) {
        return ScoreResult.newBuilder().setScore(0.1).setDecision(decision).build();
    }

    private BalanceChangeResult applied(boolean ok, String reason) {
        return BalanceChangeResult.newBuilder()
                .setApplied(ok)
                .setReason(reason == null ? "" : reason)
                .setNewBalance(Money.newBuilder().setCurrency("INR").setUnits(900).build())
                .build();
    }

    @Test
    void fraudBlock_rejectsBeforeAnyMoneyMoves() {
        when(fraudClient.score(any(), any(), any(), any())).thenReturn(score("BLOCK"));

        TransferOutcome out = orchestrator.transfer(cmd());

        assertThat(out.status()).isEqualTo(TransactionStatus.REJECTED);
        assertThat(out.reason()).isEqualTo("FRAUD_BLOCK");
        verify(accountClient, never()).debit(any(), any(), any(), any());
        verify(persistenceService).recordTerminal(anyString(), any(), eq(TransactionStatus.REJECTED), eq("FRAUD_BLOCK"), eq(0.1));
    }

    @Test
    void insufficientFunds_rejectsWithoutCompensation() {
        when(fraudClient.score(any(), any(), any(), any())).thenReturn(score("ALLOW"));
        when(accountClient.debit(any(), any(), any(), any())).thenReturn(applied(false, "INSUFFICIENT_FUNDS"));

        TransferOutcome out = orchestrator.transfer(cmd());

        assertThat(out.status()).isEqualTo(TransactionStatus.REJECTED);
        assertThat(out.reason()).isEqualTo("INSUFFICIENT_FUNDS");
        verify(accountClient, never()).credit(any(), any(), any(), any());
    }

    @Test
    void happyPath_completesAndPersistsLedger() {
        when(fraudClient.score(any(), any(), any(), any())).thenReturn(score("ALLOW"));
        when(accountClient.debit(any(), any(), any(), any())).thenReturn(applied(true, ""));
        when(accountClient.credit(any(), any(), any(), any())).thenReturn(applied(true, ""));

        TransferOutcome out = orchestrator.transfer(cmd());

        assertThat(out.status()).isEqualTo(TransactionStatus.COMPLETED);
        verify(persistenceService).recordCompleted(anyString(), any(), eq(0.1));
    }

    @Test
    void creditDeclined_compensatesSourceWithCompReferenceAndMarksFailed() {
        when(fraudClient.score(any(), any(), any(), any())).thenReturn(score("ALLOW"));
        when(accountClient.debit(any(), any(), any(), any())).thenReturn(applied(true, ""));
        // First credit (destination) declines; compensation credit (source) succeeds.
        when(accountClient.credit(any(), any(), any(), any()))
                .thenReturn(applied(false, "ACCOUNT_FROZEN"))   // destination credit
                .thenReturn(applied(true, ""));                  // compensation credit

        TransferOutcome out = orchestrator.transfer(cmd());

        assertThat(out.status()).isEqualTo(TransactionStatus.FAILED);
        assertThat(out.reason()).contains("ACCOUNT_FROZEN");

        // Verify the compensation used a distinct "-comp" idempotency key on the source.
        ArgumentCaptor<String> refCaptor = ArgumentCaptor.forClass(String.class);
        verify(accountClient, times(2)).credit(anyString(), any(), refCaptor.capture(), anyString());
        assertThat(refCaptor.getAllValues().get(1)).endsWith("-comp");
        verify(persistenceService).recordTerminal(anyString(), any(), eq(TransactionStatus.FAILED), anyString(), eq(0.1));
    }

    @Test
    void creditThrows_entersCompensation() {
        when(fraudClient.score(any(), any(), any(), any())).thenReturn(score("REVIEW"));
        when(accountClient.debit(any(), any(), any(), any())).thenReturn(applied(true, ""));
        when(accountClient.credit(any(), any(), any(), any()))
                .thenThrow(new RuntimeException("grpc down"))     // destination credit blows up
                .thenReturn(applied(true, ""));                   // compensation succeeds

        TransferOutcome out = orchestrator.transfer(cmd());

        assertThat(out.status()).isEqualTo(TransactionStatus.FAILED);
        assertThat(out.reason()).contains("CREDIT_ERROR");
    }
}
