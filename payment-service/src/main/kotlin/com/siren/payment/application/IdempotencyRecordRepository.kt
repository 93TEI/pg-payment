package com.siren.payment.application

import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.IdempotencyRecord

/**
 * Port for atomically reserving an idempotency key. The adapter must make
 * [insertIfAbsent] a single atomic operation (e.g. a unique-constrained
 * insert) so that under concurrent calls for the same key, exactly one
 * caller receives null and every other caller receives the record that
 * caller inserted.
 */
interface IdempotencyRecordRepository {

    /**
     * Returns null when this call won the race and a new IN_PROGRESS record
     * was inserted for [key]. Returns the already-existing record otherwise.
     */
    fun insertIfAbsent(key: IdempotencyKey, requestFingerprint: String): IdempotencyRecord?

    fun markCompleted(key: IdempotencyKey, responseBody: String)
}
