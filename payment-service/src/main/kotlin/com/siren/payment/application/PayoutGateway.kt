package com.siren.payment.application

import com.siren.payment.domain.Money

/**
 * The real-world payout rail this PG would move a merchant's settlement
 * through — eventually an AWS-hosted banking/transfer service, but there is
 * no production implementation yet (no live commercial contract), mirroring
 * [AcquirerGateway]. [SettleMerchantUseCase] depends only on this port, so a
 * real adapter can replace the current simulator without touching the use
 * case or its tests.
 */
interface PayoutGateway {
    fun payout(merchantId: String, amount: Money): PayoutDecision
}

sealed interface PayoutDecision {
    data class Completed(val payoutReference: String) : PayoutDecision
    data class Failed(val reason: String) : PayoutDecision
}
