package com.securebank.transaction.domain;

/**
 * Direction of a double-entry ledger leg.
 *
 * <p>A completed transfer produces exactly one {@link #DEBIT} (source loses money)
 * and one {@link #CREDIT} (destination gains money) of equal amount, so the books
 * stay balanced.
 */
public enum EntryDirection {
    DEBIT,
    CREDIT
}
