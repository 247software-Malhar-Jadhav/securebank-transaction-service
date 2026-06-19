package com.securebank.transaction.grpc;

import com.securebank.contracts.common.v1.Money;
import com.securebank.contracts.transaction.v1.Transaction;
import com.securebank.contracts.transaction.v1.TransactionServiceGrpc;
import com.securebank.contracts.transaction.v1.TransferRequest;
import com.securebank.contracts.transaction.v1.TransferResult;
import com.securebank.contracts.transaction.v1.TxRefRequest;
import com.securebank.transaction.domain.TransactionEntity;
import com.securebank.transaction.exception.TransactionNotFoundException;
import com.securebank.transaction.mapper.MoneyMapper;
import com.securebank.transaction.saga.TransferCommand;
import com.securebank.transaction.saga.TransferOutcome;
import com.securebank.transaction.saga.TransferSagaOrchestrator;
import com.securebank.transaction.service.TransactionQueryService;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;

/**
 * gRPC SERVER implementation of {@code TransactionService} (Transfer / GetTransaction).
 *
 * <p>This is the gRPC-facing adapter; like the REST controller it just translates wire
 * messages to/from the internal saga types. The same {@link TransferSagaOrchestrator}
 * backs both entry points, so REST and gRPC behave identically.
 *
 * <p>{@code @GrpcService} (net.devh) registers this bean on the gRPC server bound to the
 * port in application.yml ({@code grpc.server.port=9093}).
 */
@Slf4j
@GrpcService
@RequiredArgsConstructor
public class TransactionGrpcService extends TransactionServiceGrpc.TransactionServiceImplBase {

    private final TransferSagaOrchestrator sagaOrchestrator;
    private final TransactionQueryService queryService;

    @Override
    public void transfer(TransferRequest request, StreamObserver<TransferResult> responseObserver) {
        TransferCommand cmd = new TransferCommand(
                request.getFromAccountId(),
                request.getToAccountId(),
                MoneyMapper.toBigDecimal(request.getAmount()),
                request.getAmount().getCurrency(),
                request.getDescription(),
                request.getInitiatedBy());

        TransferOutcome outcome = sagaOrchestrator.transfer(cmd);

        TransferResult.Builder result = TransferResult.newBuilder()
                .setReference(outcome.reference())
                .setStatus(outcome.status().name())
                .setReason(outcome.reason() == null ? "" : outcome.reason())
                .setFraudScore(outcome.fraudScore());
        if (outcome.sourceBalanceAfter() != null) {
            result.setSourceBalanceAfter(MoneyMapper.toMoney(outcome.sourceBalanceAfter(), cmd.currency()));
        }

        responseObserver.onNext(result.build());
        responseObserver.onCompleted();
    }

    @Override
    public void getTransaction(TxRefRequest request, StreamObserver<Transaction> responseObserver) {
        try {
            TransactionEntity tx = queryService.getEntityByReference(request.getReference());
            Money amount = MoneyMapper.toMoney(tx.getAmount(), tx.getCurrency());
            Transaction message = Transaction.newBuilder()
                    .setReference(tx.getReference())
                    .setFromAccountId(tx.getFromAccountId())
                    .setToAccountId(tx.getToAccountId())
                    .setAmount(amount)
                    .setStatus(tx.getStatus().name())
                    .setCreatedAt(tx.getCreatedAt().toString())
                    .build();
            responseObserver.onNext(message);
            responseObserver.onCompleted();
        } catch (TransactionNotFoundException ex) {
            // Map our domain "not found" to the gRPC NOT_FOUND status code.
            responseObserver.onError(Status.NOT_FOUND
                    .withDescription(ex.getMessage())
                    .asRuntimeException());
        }
    }
}
