package com.securebank.transaction.exception;

/** Thrown when a transaction reference is not found in this service's ledger. */
public class TransactionNotFoundException extends RuntimeException {
    public TransactionNotFoundException(String reference) {
        super("Transaction not found: " + reference);
    }
}
