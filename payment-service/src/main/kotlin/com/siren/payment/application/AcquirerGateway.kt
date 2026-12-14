package com.siren.payment.application

import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId

/**
 * The real-world counterpart (card network / VAN) this PG stands in front
 * of. There is no production implementation yet — building a genuine
 * acquirer integration requires a live commercial contract this codebase
 * does not have. [AuthorizePaymentUseCase] depends only on this port, so a
 * real adapter can replace the current simulator without touching the use
 * case or its tests.
 */
interface AcquirerGateway {
    fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision
}

sealed interface AcquirerDecision {
    data class Approved(val acquirerTransactionId: String) : AcquirerDecision
    data class Declined(val reason: String) : AcquirerDecision
}
