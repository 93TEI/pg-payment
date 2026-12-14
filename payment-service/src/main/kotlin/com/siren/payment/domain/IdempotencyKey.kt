package com.siren.payment.domain

/**
 * Identifies one logical client request for idempotency purposes.
 * Matches Toss Payments' pattern of combining the merchant's API key, the HTTP
 * method, the endpoint and the client-supplied idempotency key — not the
 * client key alone — so the same key reused against a different endpoint or
 * by a different merchant is never treated as the same request.
 */
data class IdempotencyKey(
    val merchantApiKey: String,
    val httpMethod: String,
    val endpoint: String,
    val clientKey: String,
)
