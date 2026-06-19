package com.securebank.transaction.service;

import com.securebank.contracts.common.v1.Money;
import com.securebank.contracts.fraud.v1.FraudServiceGrpc;
import com.securebank.contracts.fraud.v1.ScoreRequest;
import com.securebank.contracts.fraud.v1.ScoreResult;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.stereotype.Component;

/**
 * gRPC CLIENT wrapper for fraud-service {@code Score}.
 *
 * <p>Design patterns:
 * <ul>
 *   <li><b>Adapter / Anti-corruption layer</b> — keeps generated gRPC stubs out of the
 *       saga so the orchestrator depends on a small, intention-revealing API.</li>
 *   <li><b>Circuit Breaker + Retry</b> (Resilience4j) — a flaky/slow fraud-service must
 *       not hang or cascade-fail the transfer path. Config lives in application.yml under
 *       the {@code fraud} instance names.</li>
 * </ul>
 *
 * <p>The {@code @GrpcClient("fraud-service")} name maps to a channel defined in
 * application.yml ({@code grpc.client.fraud-service.address}).
 */
@Component
public class FraudClient {

    @GrpcClient("fraud-service")
    private FraudServiceGrpc.FraudServiceBlockingStub fraudStub;

    /**
     * Score a prospective transfer. Wrapped with retry (transient errors) and a circuit
     * breaker (sustained failures). On open circuit / exhausted retries the
     * {@link #scoreFallback} kicks in.
     */
    @Retry(name = "fraud")
    @CircuitBreaker(name = "fraud", fallbackMethod = "scoreFallback")
    public ScoreResult score(String fromAccountId, String toAccountId, Money amount, String customerId) {
        ScoreRequest request = ScoreRequest.newBuilder()
                .setFromAccountId(fromAccountId)
                .setToAccountId(toAccountId)
                .setAmount(amount)
                .setCustomerId(customerId == null ? "" : customerId)
                .build();
        return fraudStub.score(request);
    }

    /**
     * Fallback when fraud-service is unavailable. We FAIL OPEN to REVIEW (not BLOCK and
     * not silently ALLOW): money may still move, but the transaction is flagged for
     * review. The {@code Throwable} parameter is required by Resilience4j's fallback
     * signature.
     */
    @SuppressWarnings("unused")
    private ScoreResult scoreFallback(String fromAccountId, String toAccountId, Money amount,
                                      String customerId, Throwable t) {
        return ScoreResult.newBuilder()
                .setScore(0.0)
                .setDecision("REVIEW")
                .addReasons("fraud-service unavailable: " + t.getClass().getSimpleName())
                .build();
    }
}
