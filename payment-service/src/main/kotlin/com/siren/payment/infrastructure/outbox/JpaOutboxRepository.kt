package com.siren.payment.infrastructure.outbox

import com.siren.payment.application.OutboxRepository
import com.siren.payment.domain.OutboxMessage
import org.springframework.stereotype.Repository

@Repository
class JpaOutboxRepository(
    private val jpaRepository: OutboxMessageJpaRepository,
) : OutboxRepository {

    override fun save(message: OutboxMessage) {
        jpaRepository.save(OutboxMessageEntity.fromDomain(message))
    }
}
