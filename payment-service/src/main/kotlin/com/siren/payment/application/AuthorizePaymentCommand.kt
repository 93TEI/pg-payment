package com.siren.payment.application

import com.siren.payment.domain.Money

/**
 * [requestFingerprint] is computed by the caller (the HTTP layer, from the
 * raw request body) rather than reconstructed here, so this use case never
 * needs to know what "the same request" means at the wire level — it only
 * needs *a* stable fingerprint to hand to [IdempotencyGuard].
 */
data class AuthorizePaymentCommand(
    val merchantId: String,
    val merchantApiKey: String,
    val httpMethod: String,
    val endpoint: String,
    val clientIdempotencyKey: String,
    val amount: Money,
    val requestFingerprint: String,
)
