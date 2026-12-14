package com.siren.payment.infrastructure.idempotency

import com.siren.payment.application.IdempotencyRecordRepository
import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.IdempotencyRecord
import com.siren.payment.domain.IdempotencyStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * Adapts the atomic-reservation port onto Postgres: the insert attempt and
 * the unique constraint (uq_idempotency_key, V1__create_idempotency_records.sql)
 * are the actual concurrency guard — under a race, exactly one transaction's
 * insert commits and every other one hits [DataIntegrityViolationException].
 *
 * Each operation runs in its own REQUIRES_NEW transaction via
 * [TransactionTemplate] rather than a `@Transactional` method, because a
 * failed insert aborts its Postgres transaction — any further statement in
 * that same transaction (e.g. looking up the row that won the race) would
 * fail with "current transaction is aborted". TransactionTemplate commits or
 * rolls back the insert attempt *before* control returns to the catch block,
 * so the follow-up lookup always runs in a clean transaction. A
 * `@Transactional` method calling a sibling `@Transactional(REQUIRES_NEW)`
 * method on `this` would not even get a new transaction in the first place —
 * Spring's proxy-based AOP does not intercept self-invocation.
 */
@Repository
class JpaIdempotencyRecordRepository(
    private val jpaRepository: IdempotencyRecordJpaRepository,
    transactionManager: PlatformTransactionManager,
) : IdempotencyRecordRepository {

    private val requiresNewTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    override fun insertIfAbsent(key: IdempotencyKey, requestFingerprint: String): IdempotencyRecord? {
        return try {
            requiresNewTransaction.executeWithoutResult {
                jpaRepository.saveAndFlush(
                    IdempotencyRecordEntity(
                        merchantApiKey = key.merchantApiKey,
                        httpMethod = key.httpMethod,
                        endpoint = key.endpoint,
                        clientKey = key.clientKey,
                        requestFingerprint = requestFingerprint,
                        status = IdempotencyStatus.IN_PROGRESS,
                        responseBody = null,
                        createdAt = Instant.now(),
                    ),
                )
            }
            null
        } catch (ex: DataIntegrityViolationException) {
            findEntity(key)?.toDomain()
                ?: throw IllegalStateException("insert for $key was rejected as duplicate but no row was found", ex)
        }
    }

    override fun markCompleted(key: IdempotencyKey, responseBody: String) {
        requiresNewTransaction.executeWithoutResult {
            val updated = jpaRepository.markCompleted(
                merchantApiKey = key.merchantApiKey,
                httpMethod = key.httpMethod,
                endpoint = key.endpoint,
                clientKey = key.clientKey,
                responseBody = responseBody,
            )
            check(updated == 1) { "cannot complete a reservation that does not exist for $key" }
        }
    }

    private fun findEntity(key: IdempotencyKey): IdempotencyRecordEntity? =
        jpaRepository.findByMerchantApiKeyAndHttpMethodAndEndpointAndClientKey(
            key.merchantApiKey,
            key.httpMethod,
            key.endpoint,
            key.clientKey,
        )
}
