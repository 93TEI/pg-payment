package com.siren.payment.infrastructure.idempotency

import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.IdempotencyRecord
import com.siren.payment.domain.IdempotencyStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "idempotency_records")
class IdempotencyRecordEntity(
    @Column(name = "merchant_api_key", nullable = false)
    val merchantApiKey: String,

    @Column(name = "http_method", nullable = false)
    val httpMethod: String,

    @Column(nullable = false)
    val endpoint: String,

    @Column(name = "client_key", nullable = false)
    val clientKey: String,

    @Column(name = "request_fingerprint", nullable = false)
    val requestFingerprint: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    var status: IdempotencyStatus,

    @Column(name = "response_body")
    var responseBody: String?,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null

    fun toDomain(): IdempotencyRecord = IdempotencyRecord(
        key = IdempotencyKey(merchantApiKey, httpMethod, endpoint, clientKey),
        requestFingerprint = requestFingerprint,
        status = status,
        responseBody = responseBody,
        createdAt = createdAt,
    )
}
