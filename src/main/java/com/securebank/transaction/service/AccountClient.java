package com.securebank.transaction.service;

import com.securebank.contracts.account.v1.AccountServiceGrpc;
import com.securebank.contracts.account.v1.BalanceChangeRequest;
import com.securebank.contracts.account.v1.BalanceChangeResult;
import com.securebank.contracts.common.v1.Money;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.stereotype.Component;

/**
 * gRPC CLIENT wrapper for account-service {@code Debit} / {@code Credit}.
 *
 * <p>account-service is the ONLY service allowed to mutate a balance; we orchestrate a
 * transfer by calling these locked, idempotent RPCs over gRPC (never touching the
 * accounts DB — database-per-service).
 *
 * <p>Design patterns:
 * <ul>
 *   <li><b>Idempotency key</b> — every Debit/Credit carries the transaction
 *       {@code reference} as {@code transaction_ref}. A retry (ours or Resilience4j's)
 *       therefore never double-applies a balance change.</li>
 *   <li><b>Circuit Breaker + Retry</b> — wrap the network call so account-service blips
 *       are absorbed. NOTE: because Debit/Credit are idempotent on the reference, retry
 *       is safe here.</li>
 * </ul>
 *
 * <p>IMPORTANT: no fallback is supplied for Debit/Credit. If the call ultimately fails
 * the saga MUST observe the exception so it can run the correct compensation path —
 * a silent fallback could leave money half-moved.
 */
@Component
public class AccountClient {

    @GrpcClient("account-service")
    private AccountServiceGrpc.AccountServiceBlockingStub accountStub;

    /**
     * Debit (withdraw) {@code amount} from {@code accountId}, idempotent on {@code reference}.
     *
     * @return result; {@code applied=false} with a {@code reason} (e.g. INSUFFICIENT_FUNDS)
     *         means a clean business decline, NOT an infrastructure error.
     */
    @Retry(name = "account")
    @CircuitBreaker(name = "account")
    public BalanceChangeResult debit(String accountId, Money amount, String reference, String description) {
        return accountStub.debit(build(accountId, amount, reference, description));
    }

    /**
     * Credit (deposit) {@code amount} into {@code accountId}, idempotent on {@code reference}.
     * Used both for the destination leg and for the COMPENSATION leg (with a
     * {@code reference + "-comp"} key so it is a distinct idempotent operation).
     */
    @Retry(name = "account")
    @CircuitBreaker(name = "account")
    public BalanceChangeResult credit(String accountId, Money amount, String reference, String description) {
        return accountStub.credit(build(accountId, amount, reference, description));
    }

    private BalanceChangeRequest build(String accountId, Money amount, String reference, String description) {
        return BalanceChangeRequest.newBuilder()
                .setAccountId(accountId)
                .setAmount(amount)
                .setTransactionRef(reference) // idempotency key
                .setDescription(description == null ? "" : description)
                .build();
    }
}
