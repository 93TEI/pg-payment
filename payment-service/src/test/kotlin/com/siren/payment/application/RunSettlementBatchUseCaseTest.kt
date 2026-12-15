package com.siren.payment.application

import com.siren.payment.domain.Currency
import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Money
import com.siren.payment.domain.OutboxMessage
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.Settlement
import com.siren.payment.domain.SettlementId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class RunSettlementBatchUseCaseTest {

    private val fixedNow = Instant.parse("2026-01-02T00:00:00Z")
    private val recordedAt = Instant.parse("2026-01-01T00:00:00Z")
    private val idCounter = AtomicInteger(0)

    private fun settleMerchantUseCase(
        ledgerRepository: LedgerRepository,
        settlementRepository: SettlementRepository,
        payoutGateway: PayoutGateway,
    ) = SettleMerchantUseCase(
        ledgerRepository, settlementRepository, BatchFakeOutboxRepository(), BatchFakeTransactionRunner(),
        payoutGateway, { SettlementId("settle_${idCounter.incrementAndGet()}") },
    ) { fixedNow }

    @Test
    fun `settles every merchant with an unsettled balance`() {
        val ledgerRepository = BatchFakeLedgerRepository()
        val settlementRepository = BatchFakeSettlementRepository()
        ledgerRepository.save(LedgerTransaction.forCapture(PaymentId("pay_1"), "merchant_1", Money(10_000, Currency.KRW), Money.zero(Currency.KRW), recordedAt))
        ledgerRepository.save(LedgerTransaction.forCapture(PaymentId("pay_2"), "merchant_2", Money(5_000, Currency.KRW), Money.zero(Currency.KRW), recordedAt))
        val useCase = RunSettlementBatchUseCase(ledgerRepository, settleMerchantUseCase(ledgerRepository, settlementRepository, BatchAlwaysCompletesPayoutGateway()))

        useCase.run(fixedNow)

        assertThat(settlementRepository.saved.map { it.merchantId }).containsExactlyInAnyOrder("merchant_1", "merchant_2")
    }

    @Test
    fun `settles every other merchant when one merchant's payout fails outright with an exception`() {
        val ledgerRepository = BatchFakeLedgerRepository()
        val settlementRepository = BatchFakeSettlementRepository()
        ledgerRepository.save(LedgerTransaction.forCapture(PaymentId("pay_1"), "merchant_broken", Money(10_000, Currency.KRW), Money.zero(Currency.KRW), recordedAt))
        ledgerRepository.save(LedgerTransaction.forCapture(PaymentId("pay_2"), "merchant_ok", Money(5_000, Currency.KRW), Money.zero(Currency.KRW), recordedAt))
        val payoutGateway = ThrowsForMerchantPayoutGateway("merchant_broken")
        val useCase = RunSettlementBatchUseCase(ledgerRepository, settleMerchantUseCase(ledgerRepository, settlementRepository, payoutGateway))

        useCase.run(fixedNow)

        assertThat(settlementRepository.saved.map { it.merchantId }).containsExactly("merchant_ok")
    }

    @Test
    fun `does nothing when no merchant has an unsettled balance`() {
        val ledgerRepository = BatchFakeLedgerRepository()
        val settlementRepository = BatchFakeSettlementRepository()
        val useCase = RunSettlementBatchUseCase(ledgerRepository, settleMerchantUseCase(ledgerRepository, settlementRepository, BatchAlwaysCompletesPayoutGateway()))

        useCase.run(fixedNow)

        assertThat(settlementRepository.saved).isEmpty()
    }
}

private class BatchAlwaysCompletesPayoutGateway : PayoutGateway {
    override fun payout(merchantId: String, amount: Money): PayoutDecision = PayoutDecision.Completed("payout_ref")
}

private class ThrowsForMerchantPayoutGateway(private val brokenMerchantId: String) : PayoutGateway {
    override fun payout(merchantId: String, amount: Money): PayoutDecision {
        if (merchantId == brokenMerchantId) error("simulated payout gateway crash for $merchantId")
        return PayoutDecision.Completed("payout_ref")
    }
}

private class BatchFakeLedgerRepository : LedgerRepository {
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

private class BatchFakeSettlementRepository : SettlementRepository {
    val saved = mutableListOf<Settlement>()
    override fun save(settlement: Settlement) { saved.add(settlement) }
    override fun findByMerchantId(merchantId: String): List<Settlement> = saved.filter { it.merchantId == merchantId }
}

private class BatchFakeOutboxRepository : OutboxRepository {
    override fun save(message: OutboxMessage) {}
}

private class BatchFakeTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T = action()
}
