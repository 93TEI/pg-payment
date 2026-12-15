package com.siren.payment.application

import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.Money
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import java.time.Instant

sealed interface CapturePaymentResult {
    data class Captured(val paymentId: PaymentId, val status: PaymentStatus) : CapturePaymentResult
    data object NotFound : CapturePaymentResult
    data object AlreadyCaptured : CapturePaymentResult
    data class InvalidState(val currentStatus: PaymentStatus) : CapturePaymentResult
}

/**
 * Captures a held (AUTHORIZED) payment: the point real funds actually move,
 * so it both transitions [Payment] and records a [LedgerTransaction] via
 * [LedgerTransaction.forCapture] — written together atomically through
 * [transactionRunner], the same reasoning as [AuthorizePaymentUseCase]'s
 * payment-plus-outbox write.
 *
 * Held under a [distributedLock] scoped to the payment id: unlike
 * authorization (protected by idempotency-key reservation against a
 * *duplicate* of the same request), a capture can race with a genuinely
 * different request on the same payment — e.g. a cancellation — which the
 * idempotency mechanism does not guard against.
 *
 * Capturing an already-CAPTURED payment is reported as [CapturePaymentResult.AlreadyCaptured]
 * rather than an error: retrying a capture call is a normal operational
 * occurrence (e.g. a client retry after a timed-out response), not a bug.
 */
class CapturePaymentUseCase(
    private val paymentRepository: PaymentRepository,
    private val ledgerRepository: LedgerRepository,
    private val transactionRunner: TransactionRunner,
    private val distributedLock: DistributedLock,
    private val platformFeeCalculator: (Money) -> Money,
    private val now: () -> Instant = Instant::now,
) {
    fun handle(paymentId: PaymentId): CapturePaymentResult =
        distributedLock.withLock(paymentLockKey(paymentId), PAYMENT_LOCK_WAIT_TIME, PAYMENT_LOCK_LEASE_TIME) {
            val payment = paymentRepository.findById(paymentId) ?: return@withLock CapturePaymentResult.NotFound
            when (payment.status) {
                PaymentStatus.CAPTURED -> CapturePaymentResult.AlreadyCaptured
                PaymentStatus.AUTHORIZED -> doCapture(payment)
                else -> CapturePaymentResult.InvalidState(payment.status)
            }
        }

    private fun doCapture(payment: Payment): CapturePaymentResult {
        val captured = payment.capture()
        val fee = platformFeeCalculator(captured.amount)
        val ledgerTransaction = LedgerTransaction.forCapture(captured.id, captured.merchantId, captured.amount, fee, now())

        transactionRunner.runInNewTransaction {
            paymentRepository.save(captured)
            ledgerRepository.save(ledgerTransaction)
        }

        return CapturePaymentResult.Captured(captured.id, captured.status)
    }
}
