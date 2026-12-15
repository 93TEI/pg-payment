package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class SettlementTest {

    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val id = SettlementId("settle_1")
    private val merchantId = "merchant_1"
    private val amount = Money(10_000, Currency.KRW)

    @Test
    fun `paid factory builds a PAID settlement carrying the payout reference`() {
        val settlement = Settlement.paid(id, merchantId, amount, now, "payout_ref_1", now)

        assertThat(settlement.status).isEqualTo(SettlementStatus.PAID)
        assertThat(settlement.payoutReference).isEqualTo("payout_ref_1")
        assertThat(settlement.failureReason).isNull()
    }

    @Test
    fun `failed factory builds a FAILED settlement carrying the failure reason`() {
        val settlement = Settlement.failed(id, merchantId, amount, now, "payout gateway timed out", now)

        assertThat(settlement.status).isEqualTo(SettlementStatus.FAILED)
        assertThat(settlement.failureReason).isEqualTo("payout gateway timed out")
        assertThat(settlement.payoutReference).isNull()
    }

    @Test
    fun `refuses a zero-amount settlement`() {
        assertThatThrownBy { Settlement.paid(id, merchantId, Money.zero(Currency.KRW), now, "ref", now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a PAID settlement built directly without a payout reference`() {
        assertThatThrownBy {
            Settlement(id, merchantId, amount, now, SettlementStatus.PAID, payoutReference = null, failureReason = null, createdAt = now)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a FAILED settlement built directly without a failure reason`() {
        assertThatThrownBy {
            Settlement(id, merchantId, amount, now, SettlementStatus.FAILED, payoutReference = null, failureReason = null, createdAt = now)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
