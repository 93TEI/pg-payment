package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class IdempotencyRecordTest {

    private val key = IdempotencyKey(
        merchantApiKey = "merchant-1",
        httpMethod = "POST",
        endpoint = "/v1/payments",
        clientKey = "client-idem-key-1",
    )

    @Test
    fun `refuses to represent a completed record with no stored response`() {
        assertThatThrownBy {
            IdempotencyRecord(
                key = key,
                requestFingerprint = "fingerprint-a",
                status = IdempotencyStatus.COMPLETED,
                responseBody = null,
                createdAt = Instant.parse("2026-01-01T00:00:00Z"),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
