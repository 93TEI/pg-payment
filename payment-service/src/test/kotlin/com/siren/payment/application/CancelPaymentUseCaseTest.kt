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

class CancelPaymentUseCaseTest {

    private val paymentRepository = CancelFakePaymentRepository()
    private val ledgerRepository = CancelFakeLedgerRepository()
    private val transactionRunner = CancelFakeTransactionRunner()
    private val lock = CancelFakeDistributedLock()
    private val fixedNow = Instant.parse("2026-01-01T00:00:00Z")

    private fun useCase() = CancelPaymentUseCase(paymentRepository, ledgerRepository, transactionRunner, lock) { fixedNow }

    @Test
    fun `cancels an authorized payment without recording any ledger transaction`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize()
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CancelPaymentResult.Cancelled(payment.id, PaymentStatus.CANCELLED))
        assertThat(paymentRepository.findById(payment.id)?.status).isEqualTo(PaymentStatus.CANCELLED)
        assertThat(ledgerRepository.savedTransactions).isEmpty()
    }

    @Test
    fun `refunds a captured payment by reversing its original capture transaction`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize().capture()
        paymentRepository.save(payment)
        val capture = LedgerTransaction.forCapture(payment.id, payment.merchantId, payment.amount, Money(300, Currency.KRW), fixedNow)
        ledgerRepository.save(capture)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CancelPaymentResult.Cancelled(payment.id, PaymentStatus.CANCELLED))
        assertThat(paymentRepository.findById(payment.id)?.status).isEqualTo(PaymentStatus.CANCELLED)
        val refund = ledgerRepository.findByPaymentIdAndType(payment.id, LedgerTransactionType.REFUND)
        assertThat(refund).isNotNull()
        assertThat(refund!!.entries).containsExactlyInAnyOrderElementsOf(
            LedgerTransaction.forRefund(capture, fixedNow).entries,
        )
    }

    @Test
    fun `returns NotFound for a payment that does not exist`() {
        val result = useCase().handle(PaymentId("missing"))

        assertThat(result).isEqualTo(CancelPaymentResult.NotFound)
    }

    @Test
    fun `returns AlreadyCancelled for a payment already cancelled`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize().cancel()
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CancelPaymentResult.AlreadyCancelled)
    }

    @Test
    fun `returns InvalidState for a payment that was never authorized`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW))
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CancelPaymentResult.InvalidState(PaymentStatus.REQUESTED))
    }

    @Test
    fun `returns CaptureLedgerRecordMissing when a captured payment has no matching capture transaction on record`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize().capture()
        paymentRepository.save(payment)

        val result = useCase().handle(payment.id)

        assertThat(result).isEqualTo(CancelPaymentResult.CaptureLedgerRecordMissing)
        assertThat(paymentRepository.findById(payment.id)?.status).isEqualTo(PaymentStatus.CAPTURED)
    }

    @Test
    fun `holds a distributed lock scoped to the payment id while cancelling`() {
        val payment = Payment.request(PaymentId("pay_1"), "merchant-1", Money(10_000, Currency.KRW)).authorize()
        paymentRepository.save(payment)

        useCase().handle(payment.id)

        assertThat(lock.lockedKeys).containsExactly("payment:pay_1")
    }
}

private class CancelFakePaymentRepository : PaymentRepository {
    private val store = mutableMapOf<PaymentId, Payment>()
    override fun save(payment: Payment) { store[payment.id] = payment }
    override fun findById(id: PaymentId): Payment? = store[id]
}

private class CancelFakeLedgerRepository : LedgerRepository {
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

private class CancelFakeTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T = action()
}

private class CancelFakeDistributedLock : DistributedLock {
    val lockedKeys = mutableListOf<String>()
    override fun <T> withLock(key: String, waitTime: Duration, leaseTime: Duration, action: () -> T): T {
        lockedKeys.add(key)
        return action()
    }
}
