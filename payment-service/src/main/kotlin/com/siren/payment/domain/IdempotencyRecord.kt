package com.siren.payment.domain

import java.time.Instant

enum class IdempotencyStatus { IN_PROGRESS, COMPLETED }

data class IdempotencyRecord(
    val key: IdempotencyKey,
    val requestFingerprint: String,
    val status: IdempotencyStatus,
    val responseBody: String?,
    val createdAt: Instant,
) {
    init {
        require(status != IdempotencyStatus.COMPLETED || responseBody != null) {
            "a COMPLETED idempotency record must carry the response it is replaying"
        }
    }
}
