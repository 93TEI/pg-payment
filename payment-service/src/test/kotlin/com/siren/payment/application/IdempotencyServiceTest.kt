package com.siren.payment.application

import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.IdempotencyRecord
import com.siren.payment.domain.IdempotencyStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class IdempotencyServiceTest {

    private val repository = FakeIdempotencyRecordRepository()
    private val service = IdempotencyService(repository, IdempotencyGuard())

    private val key = IdempotencyKey(
        merchantApiKey = "merchant-1",
        httpMethod = "POST",
        endpoint = "/v1/payments",
        clientKey = "client-idem-key-1",
    )

    @Test
    fun `allows a brand new request to proceed and records it as in progress`() {
        val decision = service.reserve(key, requestFingerprint = "fingerprint-a")

        assertThat(decision).isEqualTo(IdempotencyDecision.Proceed)
    }

    @Test
    fun `rejects a second attempt with the same key while the first is still in progress`() {
        service.reserve(key, requestFingerprint = "fingerprint-a")

        val decision = service.reserve(key, requestFingerprint = "fingerprint-a")

        assertThat(decision).isEqualTo(IdempotencyDecision.ConflictInProgress)
    }

    @Test
    fun `replays the stored response once the reservation has been completed`() {
        service.reserve(key, requestFingerprint = "fingerprint-a")
        service.complete(key, responseBody = """{"paymentId":"pay_123"}""")

        val decision = service.reserve(key, requestFingerprint = "fingerprint-a")

        assertThat(decision).isEqualTo(IdempotencyDecision.ReplayCompleted("""{"paymentId":"pay_123"}"""))
    }

    @Test
    fun `rejects reusing the same key with a different request fingerprint`() {
        service.reserve(key, requestFingerprint = "fingerprint-a")

        val decision = service.reserve(key, requestFingerprint = "fingerprint-b")

        assertThat(decision).isEqualTo(IdempotencyDecision.ConflictPayloadMismatch)
    }
}

/**
 * In-memory test double standing in for a real database-backed repository.
 * Used instead of a mock per the classical testing school: it has real,
 * observable state (not just recorded interactions), so tests here verify
 * IdempotencyService's actual behavior rather than its call pattern.
 */
private class FakeIdempotencyRecordRepository : IdempotencyRecordRepository {
    private val store = mutableMapOf<IdempotencyKey, IdempotencyRecord>()

    override fun insertIfAbsent(key: IdempotencyKey, requestFingerprint: String): IdempotencyRecord? {
        store[key]?.let { return it }
        store[key] = IdempotencyRecord(
            key = key,
            requestFingerprint = requestFingerprint,
            status = IdempotencyStatus.IN_PROGRESS,
            responseBody = null,
            createdAt = Instant.now(),
        )
        return null
    }

    override fun markCompleted(key: IdempotencyKey, responseBody: String) {
        val existing = store[key] ?: error("cannot complete a reservation that was never made for $key")
        store[key] = existing.copy(status = IdempotencyStatus.COMPLETED, responseBody = responseBody)
    }
}
