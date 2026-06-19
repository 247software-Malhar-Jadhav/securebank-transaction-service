package com.securebank.transaction.domain;

/**
 * Terminal outcomes of a Transfer saga.
 *
 * <ul>
 *   <li>{@link #COMPLETED} — fraud allowed, debit applied, credit applied; ledger written.</li>
 *   <li>{@link #REJECTED}  — refused before money moved (fraud BLOCK or insufficient funds).</li>
 *   <li>{@link #FAILED}    — debit applied but credit failed; compensated (source credited back).</li>
 * </ul>
 */
public enum TransactionStatus {
    COMPLETED,
    REJECTED,
    FAILED
}
