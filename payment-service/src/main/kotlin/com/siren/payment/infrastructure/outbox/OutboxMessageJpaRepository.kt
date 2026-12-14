package com.siren.payment.infrastructure.outbox

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface OutboxMessageJpaRepository : JpaRepository<OutboxMessageEntity, Long> {

    fun findByPublishedAtIsNullOrderById(): List<OutboxMessageEntity>

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update OutboxMessageEntity e set e.publishedAt = :publishedAt where e.id = :id")
    fun markPublished(@Param("id") id: Long, @Param("publishedAt") publishedAt: Instant): Int
}
