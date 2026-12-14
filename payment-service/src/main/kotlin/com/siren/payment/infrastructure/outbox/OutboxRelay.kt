package com.siren.payment.infrastructure.outbox

import org.slf4j.LoggerFactory
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * The relay half of the Transactional Outbox pattern: polls for messages a
 * use case already committed (see [com.siren.payment.application.TransactionRunner]
 * usage in AuthorizePaymentUseCase) and publishes each to RabbitMQ,
 * marking it published only after a successful send — so a broker outage
 * delays delivery instead of losing the message (at-least-once; a consumer
 * that re-processes the same event twice must itself be idempotent).
 *
 * No exchange/queue topology is declared here: there is no consumer yet for
 * these events (planned for later steps — ledger/settlement/notifications),
 * so declaring bindings now would be speculative. [exchangeName] is
 * configurable so that work can wire it up later without touching this class.
 */
@Component
class OutboxRelay(
    private val jpaRepository: OutboxMessageJpaRepository,
    private val rabbitTemplate: RabbitTemplate,
    @Value("\${payment.outbox.exchange:payment.events}") private val exchangeName: String,
    private val now: () -> Instant = Instant::now,
) {
    private val log = LoggerFactory.getLogger(OutboxRelay::class.java)

    @Scheduled(fixedDelayString = "\${payment.outbox.relay-interval-ms:1000}")
    @Transactional
    fun relayUnpublishedMessages() {
        jpaRepository.findByPublishedAtIsNullOrderById().forEach { message -> relayOne(message) }
    }

    private fun relayOne(message: OutboxMessageEntity) {
        val id = requireNotNull(message.id) { "a persisted outbox message must have an id" }

        try {
            rabbitTemplate.convertAndSend(exchangeName, message.eventType, message.payload)
        } catch (e: Exception) {
            // Not yet sent: safe to retry next run, no duplicate-publish risk.
            log.warn(
                "outbox_relay_send_failed exchange={} event_type={} aggregate_id={} outbox_id={}",
                exchangeName,
                message.eventType,
                message.aggregateId,
                id,
                e,
            )
            return
        }

        try {
            jpaRepository.markPublished(id, now())
        } catch (e: Exception) {
            // Already sent, but not marked: the next run WILL re-send this message.
            // Distinct from a send failure — flagged louder so an operator can tell
            // "retry is safe" apart from "a duplicate publish is now likely".
            log.error(
                "outbox_relay_mark_published_failed_after_send exchange={} event_type={} aggregate_id={} outbox_id={}",
                exchangeName,
                message.eventType,
                message.aggregateId,
                id,
                e,
            )
        }
    }
}
