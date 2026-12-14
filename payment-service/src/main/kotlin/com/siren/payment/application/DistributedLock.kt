package com.siren.payment.application

import java.time.Duration

/**
 * Serializes operations on the same [key] across all payment-service
 * instances (not just within one JVM) — needed once two different code
 * paths (e.g. a capture and a cancel, or a webhook retry and a manual API
 * call) can race on the same payment aggregate. Idempotency-key reservation
 * (see [IdempotencyService]) solves a different problem — rejecting a
 * *duplicate* of the same request — and does not protect against two
 * *different* requests both legitimately targeting the same payment.
 */
interface DistributedLock {
    /**
     * Runs [action] while holding an exclusive lock on [key].
     *
     * @throws LockAcquisitionException if the lock is not acquired within [waitTime].
     */
    fun <T> withLock(key: String, waitTime: Duration, leaseTime: Duration, action: () -> T): T
}

class LockAcquisitionException(val key: String) : RuntimeException("failed to acquire lock for key: $key")
