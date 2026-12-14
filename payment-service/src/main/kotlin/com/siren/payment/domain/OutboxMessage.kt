package com.siren.payment.domain

import java.time.Instant

/**
 * A durable record of a domain event, meant to be inserted in the same local
 * database transaction as the state change it describes (the Transactional
 * Outbox pattern), then relayed to a message broker by a separate process.
 * This decouples "the state change is durable" from "the broker is up" —
 * the two would otherwise be an unsafe dual write.
 */
data class OutboxMessage(
    val aggregateType: String,
    val aggregateId: String,
    val eventType: String,
    val payload: String,
    val occurredAt: Instant,
) {
    init {
        require(aggregateType.isNotBlank()) { "aggregateType must not be blank" }
        require(aggregateId.isNotBlank()) { "aggregateId must not be blank" }
        require(eventType.isNotBlank()) { "eventType must not be blank" }
        require(payload.isNotBlank()) { "payload must not be blank" }
    }
}
