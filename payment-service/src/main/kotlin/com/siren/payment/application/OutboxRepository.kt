package com.siren.payment.application

import com.siren.payment.domain.OutboxMessage

interface OutboxRepository {
    fun save(message: OutboxMessage)
}
