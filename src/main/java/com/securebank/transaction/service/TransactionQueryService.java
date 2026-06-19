package com.securebank.transaction.service;

import com.securebank.transaction.domain.TransactionEntity;
import com.securebank.transaction.dto.TransactionDto;
import com.securebank.transaction.exception.TransactionNotFoundException;
import com.securebank.transaction.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Read-side service for transactions (CQRS-lite: reads are separate from the saga's
 * writes). Backs both the GetTransaction RPC and the REST read endpoints.
 */
@Service
@RequiredArgsConstructor
public class TransactionQueryService {

    private final TransactionRepository transactionRepository;

    /** Look up one transaction by reference, or fail with a 404-mapped exception. */
    @Transactional(readOnly = true)
    public TransactionDto getByReference(String reference) {
        TransactionEntity tx = transactionRepository.findByReference(reference)
                .orElseThrow(() -> new TransactionNotFoundException(reference));
        return TransactionDto.from(tx);
    }

    /** Entity variant for the gRPC adapter (it builds its own proto message). */
    @Transactional(readOnly = true)
    public TransactionEntity getEntityByReference(String reference) {
        return transactionRepository.findByReference(reference)
                .orElseThrow(() -> new TransactionNotFoundException(reference));
    }

    /**
     * Account history from THIS service's own ledger: all transfers in or out of the
     * account, newest first.
     */
    @Transactional(readOnly = true)
    public List<TransactionDto> getForAccount(String accountId) {
        return transactionRepository
                .findByFromAccountIdOrToAccountIdOrderByCreatedAtDesc(accountId, accountId)
                .stream()
                .map(TransactionDto::from)
                .toList();
    }
}
