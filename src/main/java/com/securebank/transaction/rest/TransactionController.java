package com.securebank.transaction.rest;

import com.securebank.transaction.dto.TransactionDto;
import com.securebank.transaction.dto.TransferRequestDto;
import com.securebank.transaction.dto.TransferResponseDto;
import com.securebank.transaction.saga.TransferCommand;
import com.securebank.transaction.saga.TransferOutcome;
import com.securebank.transaction.saga.TransferSagaOrchestrator;
import com.securebank.transaction.service.TransactionQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST surface consumed by the api-gateway. Only the gateway is publicly reachable; it
 * authenticates the caller and forwards a TRUSTED {@code X-User-Id} header. We read the
 * user id from that header rather than re-authenticating here.
 *
 * <p>This is a thin adapter: it maps DTOs to the internal {@link TransferCommand}, calls
 * the saga, and maps the outcome back. No business logic lives here.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Tag(name = "Transactions", description = "Money-movement saga + ledger reads")
public class TransactionController {

    private final TransferSagaOrchestrator sagaOrchestrator;
    private final TransactionQueryService queryService;

    /**
     * Initiate a transfer (runs the saga synchronously).
     *
     * <p>HTTP status reflects the outcome: COMPLETED -> 201, REJECTED -> 422
     * (business rule said no), FAILED -> 502 (downstream failed and was compensated).
     */
    @PostMapping("/transactions/transfer")
    @Operation(summary = "Run the Transfer saga (fraud -> debit -> credit -> ledger -> Kafka)")
    public ResponseEntity<TransferResponseDto> transfer(
            @Valid @RequestBody TransferRequestDto body,
            @RequestHeader(name = "X-User-Id", required = false) String userId) {

        TransferCommand cmd = new TransferCommand(
                body.fromAccountId(), body.toAccountId(), body.amount(),
                body.currency(), body.description(), userId);

        TransferOutcome outcome = sagaOrchestrator.transfer(cmd);

        TransferResponseDto response = new TransferResponseDto(
                outcome.reference(), outcome.status().name(), outcome.reason(),
                outcome.fraudScore(), outcome.sourceBalanceAfter());

        HttpStatus status = switch (outcome.status()) {
            case COMPLETED -> HttpStatus.CREATED;
            case REJECTED -> HttpStatus.UNPROCESSABLE_ENTITY;
            case FAILED -> HttpStatus.BAD_GATEWAY;
        };
        return ResponseEntity.status(status).body(response);
    }

    /** Read one transaction by reference. */
    @GetMapping("/transactions/{reference}")
    @Operation(summary = "Fetch a transaction by reference")
    public TransactionDto getTransaction(@PathVariable String reference) {
        return queryService.getByReference(reference);
    }

    /** Account history from this service's own ledger (in + out), newest first. */
    @GetMapping("/accounts/{id}/transactions")
    @Operation(summary = "List transactions for an account (ledger history)")
    public List<TransactionDto> getAccountTransactions(@PathVariable("id") String accountId) {
        return queryService.getForAccount(accountId);
    }
}
