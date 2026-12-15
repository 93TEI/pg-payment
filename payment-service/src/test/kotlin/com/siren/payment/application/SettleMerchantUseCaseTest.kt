package com.siren.payment.application

import com.siren.payment.domain.Currency
import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Money
import com.siren.payment.domain.OutboxMessage
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.Settlement
import com.siren.payment.domain.SettlementId
import com.siren.payment.domain.SettlementStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class SettleMerchantUseCaseTest {

    private val ledgerRepository = SettleFakeLedgerRepository()
    private val settlementRepository = SettleFakeSettlementRepository()
    private val outboxRepository = SettleFakeOutboxRepository()
    private val transactionRunner = SettleFakeTransactionRunner()
    private val fixedNow = Instant.parse("2026-01-02T00:00:00Z")
    private val idCounter = AtomicInteger(0)
    private val merchantId = "merchant_1"

    private fun useCase(payoutGateway: PayoutGateway = AlwaysCompletesPayoutGateway()) = SettleMerchantUseCase(
        ledgerRepository, settlementRepository, outboxRepository, transactionRunner, payoutGateway,
        { SettlementId("settle_${idCounter.incrementAndGet()}") },
    ) { fixedNow }

    @Test
    fun `returns NothingToSettle when the merchant has no unsettled transactions`() {
        val result = useCase().handle(merchantId, fixedNow)

        assertThat(result).isEqualTo(SettleMerchantResult.NothingToSettle)
        assertThat(settlementRepository.saved).isEmpty()
    }

    @Test
    fun `settles the net merchant payable balance and records a PAID settlement`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2026-01-01T00:00:00Z"))
        ledgerRepository.save(capture)

        val result = useCase(AlwaysCompletesPayoutGateway("payout_ref_1")).handle(merchantId, fixedNow)

        assertThat(result).isInstanceOf(SettleMerchantResult.Settled::class.java)
        val settlement = (result as SettleMerchantResult.Settled).settlement
        assertThat(settlement.status).isEqualTo(SettlementStatus.PAID)
        assertThat(settlement.amount).isEqualTo(Money(9_700, Currency.KRW))
        assertThat(settlement.payoutReference).isEqualTo("payout_ref_1")
        assertThat(settlementRepository.saved).containsExactly(settlement)
    }

    @Test
    fun `marks every unsettled transaction settled once paid`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2026-01-01T00:00:00Z"))
        ledgerRepository.save(capture)

        useCase().handle(merchantId, fixedNow)

        assertThat(ledgerRepository.findUnsettledTransactions(merchantId, fixedNow)).isEmpty()
    }

    @Test
    fun `records an outbox message announcing the settlement`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2026-01-01T00:00:00Z"))
        ledgerRepository.save(capture)

        useCase().handle(merchantId, fixedNow)

        assertThat(outboxRepository.saved).hasSize(1)
        assertThat(outboxRepository.saved.single().eventType).isEqualTo("SettlementPaid")
    }

    @Test
    fun `marks settled without creating a settlement record when the capture was fully refunded in the same period`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2026-01-01T00:00:00Z"))
        val refund = LedgerTransaction.forRefund(capture, Instant.parse("2026-01-01T01:00:00Z"))
        ledgerRepository.save(capture)
        ledgerRepository.save(refund)

        val result = useCase().handle(merchantId, fixedNow)

        assertThat(result).isEqualTo(SettleMerchantResult.NothingToSettle)
        assertThat(settlementRepository.saved).isEmpty()
        assertThat(outboxRepository.saved).isEmpty()
        assertThat(ledgerRepository.findUnsettledTransactions(merchantId, fixedNow)).isEmpty()
    }

    @Test
    fun `leaves an unsettled refund pending instead of crashing when it reverses a capture already settled in an earlier run`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2025-12-31T00:00:00Z"))
        ledgerRepository.save(capture)
        useCase().handle(merchantId, Instant.parse("2026-01-01T00:00:00Z"))
        val refund = LedgerTransaction.forRefund(capture, Instant.parse("2026-01-01T12:00:00Z"))
        ledgerRepository.save(refund)

        val result = useCase().handle(merchantId, fixedNow)

        assertThat(result).isEqualTo(SettleMerchantResult.NothingToSettle)
        assertThat(settlementRepository.saved).hasSize(1) // only the first run's PAID settlement
        assertThat(ledgerRepository.findUnsettledTransactions(merchantId, fixedNow)).containsExactly(refund)
    }

    @Test
    fun `leaves transactions unsettled for the next run when the payout gateway fails`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2026-01-01T00:00:00Z"))
        ledgerRepository.save(capture)

        val result = useCase(AlwaysFailsPayoutGateway("bank rail timed out")).handle(merchantId, fixedNow)

        assertThat(result).isInstanceOf(SettleMerchantResult.Settled::class.java)
        val settlement = (result as SettleMerchantResult.Settled).settlement
        assertThat(settlement.status).isEqualTo(SettlementStatus.FAILED)
        assertThat(settlement.failureReason).isEqualTo("bank rail timed out")
        assertThat(ledgerRepository.findUnsettledTransactions(merchantId, fixedNow)).hasSize(1)
    }

    @Test
    fun `records a FAILED settlement when the payout gateway fails`() {
        val capture = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), Instant.parse("2026-01-01T00:00:00Z"))
        ledgerRepository.save(capture)

        useCase(AlwaysFailsPayoutGateway("bank rail timed out")).handle(merchantId, fixedNow)

        assertThat(settlementRepository.saved).hasSize(1)
        assertThat(settlementRepository.saved.single().status).isEqualTo(SettlementStatus.FAILED)
    }
}

private class AlwaysCompletesPayoutGateway(private val reference: String = "payout_ref") : PayoutGateway {
    override fun payout(merchantId: String, amount: Money): PayoutDecision = PayoutDecision.Completed(reference)
}

private class AlwaysFailsPayoutGateway(private val reason: String) : PayoutGateway {
    override fun payout(merchantId: String, amount: Money): PayoutDecision = PayoutDecision.Failed(reason)
}

private class SettleFakeLedgerRepository : LedgerRepository {
    private val store = mutableListOf<LedgerTransaction>()
    override fun save(transaction: LedgerTransaction) { store.add(transaction) }
    override fun findByPaymentIdAndType(paymentId: PaymentId, type: LedgerTransactionType): LedgerTransaction? =
        store.lastOrNull { it.paymentId == paymentId && it.type == type }

    override fun findUnsettledTransactions(merchantId: String, asOf: Instant): List<LedgerTransaction> =
        store.filter { it.merchantId == merchantId && it.settledAt == null && !it.recordedAt.isAfter(asOf) }

    override fun markSettled(paymentId: PaymentId, type: LedgerTransactionType, settledAt: Instant) {
        val index = store.indexOfLast { it.paymentId == paymentId && it.type == type }
        if (index >= 0) store[index] = store[index].copy(settledAt = settledAt)
    }

    override fun findMerchantIdsWithUnsettledTransactions(asOf: Instant): List<String> =
        store.filter { it.settledAt == null && !it.recordedAt.isAfter(asOf) }.map { it.merchantId }.distinct()
}

private class SettleFakeSettlementRepository : SettlementRepository {
    val saved = mutableListOf<Settlement>()
    override fun save(settlement: Settlement) { saved.add(settlement) }
    override fun findByMerchantId(merchantId: String): List<Settlement> = saved.filter { it.merchantId == merchantId }
}

private class SettleFakeOutboxRepository : OutboxRepository {
    val saved = mutableListOf<OutboxMessage>()
    override fun save(message: OutboxMessage) { saved.add(message) }
}

private class SettleFakeTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T = action()
}
