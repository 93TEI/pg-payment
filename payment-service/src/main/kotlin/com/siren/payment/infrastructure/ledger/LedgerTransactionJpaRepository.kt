package com.siren.payment.infrastructure.ledger

import com.siren.payment.domain.LedgerTransactionType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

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

    fun findByMerchantIdAndSettledAtIsNullAndRecordedAtLessThanEqual(merchantId: String, asOf: Instant): List<LedgerTransactionEntity>

    @Query("select distinct e.merchantId from LedgerTransactionEntity e where e.settledAt is null and e.recordedAt <= :asOf")
    fun findDistinctMerchantIdsWithUnsettledTransactions(@Param("asOf") asOf: Instant): List<String>

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update LedgerTransactionEntity e set e.settledAt = :settledAt where e.paymentId = :paymentId and e.type = :type")
    fun markSettled(@Param("paymentId") paymentId: String, @Param("type") type: LedgerTransactionType, @Param("settledAt") settledAt: Instant): Int
}
