package com.siren.payment.application

sealed interface IdempotencyDecision {
    data object Proceed : IdempotencyDecision
    data class ReplayCompleted(val responseBody: String) : IdempotencyDecision
    data object ConflictInProgress : IdempotencyDecision
    data object ConflictPayloadMismatch : IdempotencyDecision
}
