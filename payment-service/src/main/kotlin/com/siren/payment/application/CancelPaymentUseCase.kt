package com.siren.payment.application

import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import java.time.Instant

sealed interface CancelPaymentResult {
    data class Cancelled(val paymentId: PaymentId, val status: PaymentStatus) : CancelPaymentResult
    data object NotFound : CancelPaymentResult
    data object AlreadyCancelled : CancelPaymentResult
    data class InvalidState(val currentStatus: PaymentStatus) : CancelPaymentResult

    /**
     * The payment is CAPTURED but no matching CAPTURE [LedgerTransaction] is
     * on record — refunding it would mean guessing at amounts instead of
     * reversing a known entry set. Treated as a distinct, recoverable
     * result (an operator/reconciliation concern) rather than a crash.
     */
    data object CaptureLedgerRecordMissing : CancelPaymentResult
}

/**
 * Cancels a payment. Which, if any, ledger entry this produces depends on
 * whether real money had already moved:
 *  - AUTHORIZED (a hold only): cancel the hold, no ledger entry.
 *  - CAPTURED (money already moved to the merchant/platform split): the
 *    cancellation is really a refund — [LedgerTransaction.forRefund] reverses
 *    the original capture, written atomically with the payment's new status
 *    via [transactionRunner], same reasoning as [CapturePaymentUseCase].
 *
 * Held under the same [distributedLock] convention (scoped to the payment
 * id) as [CapturePaymentUseCase], since a cancel can race a capture on the
 * same payment.
 */
class CancelPaymentUseCase(
    private val paymentRepository: PaymentRepository,
    private val ledgerRepository: LedgerRepository,
    private val transactionRunner: TransactionRunner,
    private val distributedLock: DistributedLock,
    private val now: () -> Instant = Instant::now,
) {
    fun handle(paymentId: PaymentId): CancelPaymentResult =
        distributedLock.withLock(paymentLockKey(paymentId), PAYMENT_LOCK_WAIT_TIME, PAYMENT_LOCK_LEASE_TIME) {
            val payment = paymentRepository.findById(paymentId) ?: return@withLock CancelPaymentResult.NotFound
            when (payment.status) {
                PaymentStatus.CANCELLED -> CancelPaymentResult.AlreadyCancelled
                PaymentStatus.AUTHORIZED -> cancelWithoutRefund(payment)
                PaymentStatus.CAPTURED -> cancelWithRefund(payment)
                else -> CancelPaymentResult.InvalidState(payment.status)
            }
        }

    private fun cancelWithoutRefund(payment: Payment): CancelPaymentResult {
        val cancelled = payment.cancel()
        paymentRepository.save(cancelled)
        return CancelPaymentResult.Cancelled(cancelled.id, cancelled.status)
    }

    private fun cancelWithRefund(payment: Payment): CancelPaymentResult {
        val capture = ledgerRepository.findByPaymentIdAndType(payment.id, LedgerTransactionType.CAPTURE)
            ?: return CancelPaymentResult.CaptureLedgerRecordMissing

        val cancelled = payment.cancel()
        val refund = LedgerTransaction.forRefund(capture, now())

        transactionRunner.runInNewTransaction {
            paymentRepository.save(cancelled)
            ledgerRepository.save(refund)
        }

        return CancelPaymentResult.Cancelled(cancelled.id, cancelled.status)
    }
}
