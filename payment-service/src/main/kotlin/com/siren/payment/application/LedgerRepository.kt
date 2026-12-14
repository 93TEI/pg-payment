package com.siren.payment.application

import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.PaymentId

interface LedgerRepository {
    fun save(transaction: LedgerTransaction)

    /** Looks up the CAPTURE transaction for [paymentId], needed to build its refund. */
    fun findByPaymentIdAndType(paymentId: PaymentId, type: LedgerTransactionType): LedgerTransaction?
}
