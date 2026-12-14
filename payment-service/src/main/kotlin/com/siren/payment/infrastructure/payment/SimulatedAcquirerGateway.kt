package com.siren.payment.infrastructure.payment

import com.siren.payment.application.AcquirerDecision
import com.siren.payment.application.AcquirerGateway
import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * Stands in for a real card-network/VAN integration, which this codebase
 * does not have (no live commercial contract). Approves everything except
 * a reserved test amount, mirroring how real PG sandboxes (Toss, Stripe)
 * let integrators deliberately trigger a decline without a real card.
 * [com.siren.payment.application.AcquirerGateway] is the seam a real
 * adapter replaces this behind, untouched by the use case that calls it.
 *
 * The decline amount is configurable (`payment.simulator.decline-test-amount`)
 * rather than a hardcoded constant, because a fixed value is a real
 * merchant-amount collision risk — e.g. 99,999 KRW or $999.99 are both
 * plausible genuine charges, not just test fixtures. Deployments should set
 * this to a value with no realistic meaning for their own merchants, and
 * this whole adapter is meant to be deleted once a real acquirer exists.
 */
@Component
class SimulatedAcquirerGateway(
    @Value("\${payment.simulator.decline-test-amount:9999999}") private val declineTestAmountMinorUnits: Long,
) : AcquirerGateway {

    override fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision =
        if (amount.minorUnits == declineTestAmountMinorUnits) {
            AcquirerDecision.Declined(reason = "simulated decline for test amount $declineTestAmountMinorUnits")
        } else {
            AcquirerDecision.Approved(acquirerTransactionId = "sim_${UUID.randomUUID()}")
        }
}
