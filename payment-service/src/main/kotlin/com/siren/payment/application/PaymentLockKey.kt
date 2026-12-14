package com.siren.payment.application

import com.siren.payment.domain.PaymentId
import java.time.Duration

/**
 * The one place the lock key, and the wait/lease times, scoping a
 * [DistributedLock] to a payment are decided. [CapturePaymentUseCase] and
 * [CancelPaymentUseCase] must agree on all of this exactly, or they stop
 * being mutually exclusive — or start behaving inconsistently towards each
 * other — on the same payment, which is the whole reason either takes a
 * lock at all.
 */
internal fun paymentLockKey(paymentId: PaymentId): String = "payment:${paymentId.value}"

internal val PAYMENT_LOCK_WAIT_TIME: Duration = Duration.ofSeconds(5)
internal val PAYMENT_LOCK_LEASE_TIME: Duration = Duration.ofSeconds(10)
