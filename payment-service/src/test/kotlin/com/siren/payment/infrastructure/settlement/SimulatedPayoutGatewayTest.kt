package com.siren.payment.infrastructure.settlement

import com.siren.payment.application.PayoutDecision
import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SimulatedPayoutGatewayTest {

    @Test
    fun `completes a payout for an ordinary amount`() {
        val gateway = SimulatedPayoutGateway(failureTestAmountMinorUnits = 9_999_999)

        val decision = gateway.payout("merchant_1", Money(10_000, Currency.KRW))

        assertThat(decision).isInstanceOf(PayoutDecision.Completed::class.java)
    }

    @Test
    fun `fails a payout for the reserved test amount`() {
        val gateway = SimulatedPayoutGateway(failureTestAmountMinorUnits = 9_999_999)

        val decision = gateway.payout("merchant_1", Money(9_999_999, Currency.KRW))

        assertThat(decision).isInstanceOf(PayoutDecision.Failed::class.java)
    }
}
