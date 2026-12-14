package com.siren.payment.infrastructure.payment

import com.siren.payment.application.AcquirerDecision
import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SimulatedAcquirerGatewayTest {

    private val declineTestAmount = 9_999_999L
    private val gateway = SimulatedAcquirerGateway(declineTestAmount)

    @Test
    fun `approves an ordinary amount with a non-blank acquirer transaction id`() {
        val decision = gateway.authorize(PaymentId("pay_1"), Money(10_000, Currency.KRW))

        assertThat(decision).isInstanceOf(AcquirerDecision.Approved::class.java)
        assertThat((decision as AcquirerDecision.Approved).acquirerTransactionId).isNotBlank()
    }

    @Test
    fun `issues a different acquirer transaction id for each approval`() {
        val first = gateway.authorize(PaymentId("pay_1"), Money(10_000, Currency.KRW)) as AcquirerDecision.Approved
        val second = gateway.authorize(PaymentId("pay_2"), Money(10_000, Currency.KRW)) as AcquirerDecision.Approved

        assertThat(first.acquirerTransactionId).isNotEqualTo(second.acquirerTransactionId)
    }

    @Test
    fun `declines the configured test amount with a reason mentioning that amount`() {
        val decision = gateway.authorize(PaymentId("pay_1"), Money(declineTestAmount, Currency.KRW))

        assertThat(decision).isInstanceOf(AcquirerDecision.Declined::class.java)
        assertThat((decision as AcquirerDecision.Declined).reason).contains(declineTestAmount.toString())
    }
}
