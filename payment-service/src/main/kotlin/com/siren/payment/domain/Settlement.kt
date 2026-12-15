package com.siren.payment.domain

import java.time.Instant

enum class SettlementStatus { PAID, FAILED }

/**
 * A completed attempt to pay a merchant their accumulated MERCHANT_PAYABLE
 * balance for a settlement period. Built only once the payout outcome is
 * known — there is no persisted PENDING state — the same shape as
 * [com.siren.payment.application.PaymentAuthorizationOutcome], which records
 * Authorized/Declined only after the acquirer call returns.
 *
 * The one rule this type exists to enforce — a PAID settlement always
 * carries proof of payment, a FAILED one always carries a reason — lives
 * only in `init`, so it holds regardless of which factory builds it.
 */
data class Settlement(
    val id: SettlementId,
    val merchantId: String,
    val amount: Money,
    val periodEnd: Instant,
    val status: SettlementStatus,
    val payoutReference: String?,
    val failureReason: String?,
    val createdAt: Instant,
) {
    init {
        require(amount.minorUnits > 0) { "a settlement must move a non-zero amount" }
        when (status) {
            SettlementStatus.PAID ->
                require(!payoutReference.isNullOrBlank()) { "a PAID settlement must carry a payout reference" }
            SettlementStatus.FAILED ->
                require(!failureReason.isNullOrBlank()) { "a FAILED settlement must carry a failure reason" }
        }
    }

    companion object {
        fun paid(id: SettlementId, merchantId: String, amount: Money, periodEnd: Instant, payoutReference: String, createdAt: Instant): Settlement =
            Settlement(id, merchantId, amount, periodEnd, SettlementStatus.PAID, payoutReference, failureReason = null, createdAt)

        fun failed(id: SettlementId, merchantId: String, amount: Money, periodEnd: Instant, failureReason: String, createdAt: Instant): Settlement =
            Settlement(id, merchantId, amount, periodEnd, SettlementStatus.FAILED, payoutReference = null, failureReason, createdAt)
    }
}
