package com.siren.payment.application

import com.siren.payment.domain.Currency
import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Money
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class CapturePaymentUseCaseTest {

    private val paymentRepository = CaptureFakePaymentRepository()
    private val ledgerRepository = CaptureFakeLedgerRepository()
    private val transactionRunner = CaptureFakeTransactionRunner()
    private val lock = CaptureFakeDistributedLock()
    private val fixedNow = Instant.parse("2026-01-01T00:00:00Z")
    private val noFee: (Money) -> Money = { Money.zero(it.currency) }

    private fun useCase(platformFeeCalculator: (Money) -> Money = noFee) = CapturePaymentUseCase(
        paymentRepository, ledgerRepository, transactionRunner, lock, platformFeeCalculator,
    ) { fixedNow }

    @Test
    fun `captures an authorized payment and records a balanced capture transaction`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize()
        paymentRepository.save(payment)

        val result = useCase { Money(300, it.currency) }.handle(payment.id)

        assertThat(result).isEqualTo(CapturePaymentResult.Captured(payment.id, PaymentStatus.CAPTURED))
        assertThat(paymentRepository.findById(payment.id)?.status).isEqualTo(PaymentStatus.CAPTURED)
        val recorded = ledgerRepository.findByPaymentIdAndType(payment.id, LedgerTransactionType.CAPTURE)
        assertThat(recorded?.entries?.sumOf { it.amount.minorUnits }).isEqualTo(20_000) // 10000 debit + 9700 + 300 credit
    }

    @Test
    fun `returns NotFound for a payment that does not exist`() {
        val result = useCase().handle(PaymentId("missing"))

        assertThat(result).isEqualTo(CapturePaymentResult.NotFound)
    }

    @Test
    fun `returns AlreadyCaptured without creating a second ledger transaction for a payment already captured`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize().capture()
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CapturePaymentResult.AlreadyCaptured)
        assertThat(ledgerRepository.savedTransactions).isEmpty()
    }

    @Test
    fun `returns InvalidState for a payment that was never authorized`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW))
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CapturePaymentResult.InvalidState(PaymentStatus.REQUESTED))
    }

    @Test
    fun `returns InvalidState for a payment that was already cancelled`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize().cancel()
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CapturePaymentResult.InvalidState(PaymentStatus.CANCELLED))
    }

    @Test
    fun `holds a distributed lock scoped to the payment id while capturing`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize()
        paymentRepository.save(payment)

        useCase().handle(payment.id)

        assertThat(lock.lockedKeys).containsExactly("payment:pay_1")
    }
}

private class CaptureFakePaymentRepository : PaymentRepository {
    private val store = mutableMapOf<PaymentId, Payment>()
    override fun save(payment: Payment) { store[payment.id] = payment }
    override fun findById(id: PaymentId): Payment? = store[id]
}

private class CaptureFakeLedgerRepository : LedgerRepository {
    val savedTransactions = mutableListOf<LedgerTransaction>()
    override fun save(transaction: LedgerTransaction) { savedTransactions.add(transaction) }
    override fun findByPaymentIdAndType(paymentId: PaymentId, type: LedgerTransactionType): LedgerTransaction? =
        savedTransactions.lastOrNull { it.paymentId == paymentId && it.type == type }

    override fun findUnsettledTransactions(merchantId: String, asOf: Instant): List<LedgerTransaction> =
        savedTransactions.filter { it.merchantId == merchantId && it.settledAt == null && !it.recordedAt.isAfter(asOf) }

    override fun markSettled(paymentId: PaymentId, type: LedgerTransactionType, settledAt: Instant) {
        val index = savedTransactions.indexOfLast { it.paymentId == paymentId && it.type == type }
        if (index >= 0) savedTransactions[index] = savedTransactions[index].copy(settledAt = settledAt)
    }

    override fun findMerchantIdsWithUnsettledTransactions(asOf: Instant): List<String> =
        savedTransactions.filter { it.settledAt == null && !it.recordedAt.isAfter(asOf) }.map { it.merchantId }.distinct()
}

private class CaptureFakeTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T = action()
}

private class CaptureFakeDistributedLock : DistributedLock {
    val lockedKeys = mutableListOf<String>()
    override fun <T> withLock(key: String, waitTime: Duration, leaseTime: Duration, action: () -> T): T {
        lockedKeys.add(key)
        return action()
    }
}
