package com.siren.payment.infrastructure.outbox

import com.siren.payment.domain.OutboxMessage
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "outbox_messages")
class OutboxMessageEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "aggregate_type", nullable = false)
    val aggregateType: String,

    @Column(name = "aggregate_id", nullable = false)
    val aggregateId: String,

    @Column(name = "event_type", nullable = false)
    val eventType: String,

    @Column(nullable = false)
    val payload: String,

    @Column(name = "occurred_at", nullable = false)
    val occurredAt: Instant,

    @Column(name = "published_at")
    val publishedAt: Instant? = null,
) {
    fun toDomain(): OutboxMessage = OutboxMessage(aggregateType, aggregateId, eventType, payload, occurredAt)

    companion object {
        fun fromDomain(message: OutboxMessage): OutboxMessageEntity = OutboxMessageEntity(
            aggregateType = message.aggregateType,
            aggregateId = message.aggregateId,
            eventType = message.eventType,
            payload = message.payload,
            occurredAt = message.occurredAt,
        )
    }
}
