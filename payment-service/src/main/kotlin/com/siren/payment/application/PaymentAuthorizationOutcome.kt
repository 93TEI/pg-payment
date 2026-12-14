package com.siren.payment.application

import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus

/** The part of an authorization result that gets persisted and replayed for a repeated idempotent request. */
sealed interface PaymentAuthorizationOutcome {
    data class Authorized(val paymentId: PaymentId, val status: PaymentStatus) : PaymentAuthorizationOutcome
    data class Declined(val paymentId: PaymentId, val reason: String) : PaymentAuthorizationOutcome
}

/** Converts a [PaymentAuthorizationOutcome] to and from the string stored in an idempotency record. */
interface PaymentAuthorizationOutcomeCodec {
    fun serialize(outcome: PaymentAuthorizationOutcome): String
    fun deserialize(encoded: String): PaymentAuthorizationOutcome
}

/** The full result of handling an authorization request, including non-persisted conflict signals. */
sealed interface AuthorizePaymentResult {
    data class Completed(val outcome: PaymentAuthorizationOutcome) : AuthorizePaymentResult
    data object DuplicateInProgress : AuthorizePaymentResult
    data object PayloadMismatch : AuthorizePaymentResult
}
