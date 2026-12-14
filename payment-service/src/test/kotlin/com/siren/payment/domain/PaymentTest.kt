package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PaymentTest {

    private val amount = Money(10_000, Currency.KRW)

    private fun requestedPayment() = Payment.request(
        id = PaymentId("pay_1"),
        merchantId = "merchant-1",
        amount = amount,
    )

    @Test
    fun `starts in the REQUESTED status once requested`() {
        assertThat(requestedPayment().status).isEqualTo(PaymentStatus.REQUESTED)
    }

    @Test
    fun `moves to AUTHORIZED when a requested payment is authorized`() {
        val payment = requestedPayment().authorize()

        assertThat(payment.status).isEqualTo(PaymentStatus.AUTHORIZED)
    }

    @Test
    fun `moves to FAILED when a requested payment fails`() {
        val payment = requestedPayment().fail()

        assertThat(payment.status).isEqualTo(PaymentStatus.FAILED)
    }

    @Test
    fun `moves to CAPTURED when an authorized payment is captured`() {
        val payment = requestedPayment().authorize().capture()

        assertThat(payment.status).isEqualTo(PaymentStatus.CAPTURED)
    }

    @Test
    fun `moves to CANCELLED when an authorized payment is cancelled before capture`() {
        val payment = requestedPayment().authorize().cancel()

        assertThat(payment.status).isEqualTo(PaymentStatus.CANCELLED)
    }

    @Test
    fun `moves to CANCELLED when a captured payment is cancelled, as a refund`() {
        val payment = requestedPayment().authorize().capture().cancel()

        assertThat(payment.status).isEqualTo(PaymentStatus.CANCELLED)
    }

    @Test
    fun `refuses to capture a payment that was never authorized`() {
        assertThatThrownBy { requestedPayment().capture() }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses to authorize a payment that is already authorized`() {
        assertThatThrownBy { requestedPayment().authorize().authorize() }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses to fail a payment that has already been authorized`() {
        assertThatThrownBy { requestedPayment().authorize().fail() }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses to cancel a payment that was never authorized`() {
        assertThatThrownBy { requestedPayment().cancel() }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses any transition out of a captured payment other than cancel`() {
        val captured = requestedPayment().authorize().capture()

        assertThatThrownBy { captured.authorize() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { captured.fail() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { captured.capture() }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses any transition out of a cancelled payment`() {
        val cancelled = requestedPayment().authorize().cancel()

        assertThatThrownBy { cancelled.authorize() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { cancelled.fail() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { cancelled.capture() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { cancelled.cancel() }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses any transition out of a failed payment`() {
        val failed = requestedPayment().fail()

        assertThatThrownBy { failed.authorize() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { failed.fail() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { failed.capture() }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { failed.cancel() }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `preserves identity, merchant and amount across a transition`() {
        val payment = requestedPayment().authorize()

        assertThat(payment.id).isEqualTo(PaymentId("pay_1"))
        assertThat(payment.merchantId).isEqualTo("merchant-1")
        assertThat(payment.amount).isEqualTo(amount)
    }

    @Test
    fun `considers two payments with the same id, merchant, amount and status equal`() {
        assertThat(requestedPayment()).isEqualTo(requestedPayment())
    }

    @Test
    fun `considers two payments with the same id, merchant and amount but different status unequal`() {
        assertThat(requestedPayment()).isNotEqualTo(requestedPayment().authorize())
    }

    @Test
    fun `reconstitutes a payment directly into a persisted status, for repository rehydration`() {
        val reconstituted = Payment.reconstitute(PaymentId("pay_1"), "merchant-1", amount, PaymentStatus.CAPTURED)

        assertThat(reconstituted.status).isEqualTo(PaymentStatus.CAPTURED)
        assertThat(reconstituted.id).isEqualTo(PaymentId("pay_1"))
        assertThat(reconstituted.merchantId).isEqualTo("merchant-1")
        assertThat(reconstituted.amount).isEqualTo(amount)
    }
}
