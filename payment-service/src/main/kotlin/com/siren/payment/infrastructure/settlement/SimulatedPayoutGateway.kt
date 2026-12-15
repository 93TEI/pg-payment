package com.siren.payment.infrastructure.settlement

import com.siren.payment.application.PayoutDecision
import com.siren.payment.application.PayoutGateway
import com.siren.payment.domain.Money
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * Stands in for a real payout/banking-rail integration (eventually an
 * AWS-hosted transfer service), which this codebase does not have (no live
 * commercial contract). Mirrors [com.siren.payment.infrastructure.payment.SimulatedAcquirerGateway]
 * exactly: completes everything except a reserved test amount, and
 * [PayoutGateway] is the seam a real adapter replaces this behind, untouched
 * by [com.siren.payment.application.SettleMerchantUseCase].
 *
 * The failure amount is configurable (`payment.settlement.simulator.failure-test-amount`)
 * for the same collision-risk reason as the acquirer simulator's decline
 * amount: a fixed constant could coincide with a genuine settlement total.
 */
@Component
class SimulatedPayoutGateway(
    @Value("\${payment.settlement.simulator.failure-test-amount:9999999}") private val failureTestAmountMinorUnits: Long,
) : PayoutGateway {

    override fun payout(merchantId: String, amount: Money): PayoutDecision =
        if (amount.minorUnits == failureTestAmountMinorUnits) {
            PayoutDecision.Failed(reason = "simulated payout failure for test amount $failureTestAmountMinorUnits")
        } else {
            PayoutDecision.Completed(payoutReference = "sim_payout_${UUID.randomUUID()}")
        }
}
