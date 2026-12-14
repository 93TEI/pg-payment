package com.siren.payment.application

import com.siren.payment.domain.IdempotencyKey

/**
 * Application-layer entry point for idempotent request handling: wires the
 * atomic reservation (infrastructure) to the duplicate-request policy
 * ([IdempotencyGuard]) so callers never have to reimplement that policy.
 */
class IdempotencyService(
    private val repository: IdempotencyRecordRepository,
    private val guard: IdempotencyGuard,
) {

    fun reserve(key: IdempotencyKey, requestFingerprint: String): IdempotencyDecision {
        val existing = repository.insertIfAbsent(key, requestFingerprint)
        return guard.decide(existing, requestFingerprint)
    }

    fun complete(key: IdempotencyKey, responseBody: String) {
        repository.markCompleted(key, responseBody)
    }
}
