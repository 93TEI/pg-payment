package com.siren.payment.application

import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.PaymentId
import java.time.Instant

interface LedgerRepository {
    fun save(transaction: LedgerTransaction)

    /** Looks up the CAPTURE transaction for [paymentId], needed to build its refund. */
    fun findByPaymentIdAndType(paymentId: PaymentId, type: LedgerTransactionType): LedgerTransaction?

    /** Every not-yet-settled transaction for [merchantId] recorded at or before [asOf], for a settlement run to total up. */
    fun findUnsettledTransactions(merchantId: String, asOf: Instant): List<LedgerTransaction>

    /** Marks [paymentId]'s [type] transaction as settled, so future settlement runs skip it. */
    fun markSettled(paymentId: PaymentId, type: LedgerTransactionType, settledAt: Instant)

    /** Every merchant with at least one not-yet-settled transaction at or before [asOf] — a settlement batch's work list. */
    fun findMerchantIdsWithUnsettledTransactions(asOf: Instant): List<String>
}
