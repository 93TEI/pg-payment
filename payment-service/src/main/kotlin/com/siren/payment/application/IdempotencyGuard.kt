package com.siren.payment.application

import com.siren.payment.domain.IdempotencyRecord
import com.siren.payment.domain.IdempotencyStatus

/**
 * The single source of truth for how an existing idempotency record affects
 * an incoming request. Callers (an atomic reservation in infrastructure, a
 * REST controller, a message consumer) all funnel through [decide] so the
 * duplicate-request rule is never duplicated or drifted.
 */
class IdempotencyGuard {

    fun decide(existing: IdempotencyRecord?, requestFingerprint: String): IdempotencyDecision {
        if (existing == null) {
            return IdempotencyDecision.Proceed
        }
        if (existing.requestFingerprint != requestFingerprint) {
            return IdempotencyDecision.ConflictPayloadMismatch
        }
        return when (existing.status) {
            IdempotencyStatus.IN_PROGRESS -> IdempotencyDecision.ConflictInProgress
            // safe: IdempotencyRecord's own invariant guarantees a COMPLETED record always has a responseBody
            IdempotencyStatus.COMPLETED -> IdempotencyDecision.ReplayCompleted(existing.responseBody!!)
        }
    }
}
