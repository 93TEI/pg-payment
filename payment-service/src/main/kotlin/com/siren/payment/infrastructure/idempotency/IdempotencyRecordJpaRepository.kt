package com.siren.payment.infrastructure.idempotency

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface IdempotencyRecordJpaRepository : JpaRepository<IdempotencyRecordEntity, Long> {

    fun findByMerchantApiKeyAndHttpMethodAndEndpointAndClientKey(
        merchantApiKey: String,
        httpMethod: String,
        endpoint: String,
        clientKey: String,
    ): IdempotencyRecordEntity?

    /**
     * An explicit UPDATE rather than load-then-mutate-then-save: correctness
     * here must not depend on the entity having been loaded inside an
     * already-open, non-read-only transaction — an easy invariant to break
     * by a future refactor. Returns the number of rows updated (0 or 1).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        """
        update IdempotencyRecordEntity e
        set e.status = com.siren.payment.domain.IdempotencyStatus.COMPLETED, e.responseBody = :responseBody
        where e.merchantApiKey = :merchantApiKey
          and e.httpMethod = :httpMethod
          and e.endpoint = :endpoint
          and e.clientKey = :clientKey
        """,
    )
    fun markCompleted(
        @Param("merchantApiKey") merchantApiKey: String,
        @Param("httpMethod") httpMethod: String,
        @Param("endpoint") endpoint: String,
        @Param("clientKey") clientKey: String,
        @Param("responseBody") responseBody: String,
    ): Int
}
