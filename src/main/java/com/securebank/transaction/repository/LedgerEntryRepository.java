package com.securebank.transaction.repository;

import com.securebank.transaction.domain.LedgerEntryEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/**
 * Spring Data repository for the double-entry legs. Legs are normally written via the
 * parent transaction's cascade, so this exists mainly for auditing/reporting queries.
 */
public interface LedgerEntryRepository extends JpaRepository<LedgerEntryEntity, UUID> {
}
