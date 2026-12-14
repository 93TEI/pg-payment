package com.siren.payment.infrastructure.ledger

import com.siren.payment.domain.LedgerTransactionType
import org.springframework.data.jpa.repository.JpaRepository

interface LedgerTransactionJpaRepository : JpaRepository<LedgerTransactionEntity, Long> {
    /**
     * At most one CAPTURE and at most one REFUND can ever exist per payment
     * today (the [com.siren.payment.domain.Payment] state machine only
     * allows one capture and one cancel/refund per payment) — so this is a
     * genuine uniqueness expectation, not an arbitrary pick. Spring Data
     * throws [org.springframework.dao.IncorrectResultSizeDataAccessException]
     * if that expectation is ever violated, surfacing the bug loudly instead
     * of silently picking one row.
     */
    fun findByPaymentIdAndType(paymentId: String, type: LedgerTransactionType): LedgerTransactionEntity?
}
