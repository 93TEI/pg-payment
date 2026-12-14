package com.siren.payment.application

import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.IdempotencyRecord
import com.siren.payment.domain.IdempotencyStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class IdempotencyGuardTest {

    private val guard = IdempotencyGuard()

    private val key = IdempotencyKey(
        merchantApiKey = "merchant-1",
        httpMethod = "POST",
        endpoint = "/v1/payments",
        clientKey = "client-idem-key-1",
    )

    @Test
    fun `allows the request to proceed when no record exists for the key`() {
        val decision = guard.decide(existing = null, requestFingerprint = "fingerprint-a")

        assertThat(decision).isEqualTo(IdempotencyDecision.Proceed)
    }

    @Test
    fun `replays the stored response when a completed record matches the request fingerprint`() {
        val existing = IdempotencyRecord(
            key = key,
            requestFingerprint = "fingerprint-a",
            status = IdempotencyStatus.COMPLETED,
            responseBody = """{"paymentId":"pay_123"}""",
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        )

        val decision = guard.decide(existing = existing, requestFingerprint = "fingerprint-a")

        assertThat(decision).isEqualTo(IdempotencyDecision.ReplayCompleted("""{"paymentId":"pay_123"}"""))
    }

    @Test
    fun `rejects the request as a concurrent duplicate when a matching record is still in progress`() {
        val existing = IdempotencyRecord(
            key = key,
            requestFingerprint = "fingerprint-a",
            status = IdempotencyStatus.IN_PROGRESS,
            responseBody = null,
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        )

        val decision = guard.decide(existing = existing, requestFingerprint = "fingerprint-a")

        assertThat(decision).isEqualTo(IdempotencyDecision.ConflictInProgress)
    }

    @Test
    fun `rejects the request as a payload mismatch when the same key is reused with a different fingerprint, regardless of status`() {
        val existing = IdempotencyRecord(
            key = key,
            requestFingerprint = "fingerprint-a",
            status = IdempotencyStatus.COMPLETED,
            responseBody = """{"paymentId":"pay_123"}""",
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        )

        val decision = guard.decide(existing = existing, requestFingerprint = "fingerprint-b")

        assertThat(decision).isEqualTo(IdempotencyDecision.ConflictPayloadMismatch)
    }

    @Test
    fun `rejects the request as a payload mismatch even when the conflicting record is still in progress`() {
        val existing = IdempotencyRecord(
            key = key,
            requestFingerprint = "fingerprint-a",
            status = IdempotencyStatus.IN_PROGRESS,
            responseBody = null,
            createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        )

        val decision = guard.decide(existing = existing, requestFingerprint = "fingerprint-b")

        assertThat(decision).isEqualTo(IdempotencyDecision.ConflictPayloadMismatch)
    }
}
