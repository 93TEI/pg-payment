package com.siren.main.client

sealed interface PaymentAuthorizationResponse {
    data class Authorized(val paymentId: String, val status: String) : PaymentAuthorizationResponse
    data class Declined(val paymentId: String, val reason: String) : PaymentAuthorizationResponse
    data object DuplicateInProgress : PaymentAuthorizationResponse
    data object PayloadMismatch : PaymentAuthorizationResponse

    /** The request itself was invalid (e.g. an unknown currency code) — a caller bug, never retried or counted against the circuit breaker. */
    data class InvalidRequest(val message: String) : PaymentAuthorizationResponse

    /** The circuit is open, the call timed out, or retries were exhausted — payment-service's availability, not a business outcome. */
    data object ServiceUnavailable : PaymentAuthorizationResponse
}

sealed interface PaymentOperationResponse {
    data class Success(val paymentId: String, val status: String) : PaymentOperationResponse
    data object NotFound : PaymentOperationResponse
    data class InvalidState(val message: String) : PaymentOperationResponse
    data object ServiceUnavailable : PaymentOperationResponse
}

data class AuthorizePaymentRequest(
    val merchantId: String,
    val amountMinorUnits: Long,
    val currency: String,
)

/**
 * The main-server-side seam onto payment-service's REST API, wrapped with
 * Resilience4j fault isolation (see [com.siren.main.client.WebClientPaymentServiceClient]):
 * a payment-service outage must degrade main-server gracefully
 * ([PaymentAuthorizationResponse.ServiceUnavailable] / [PaymentOperationResponse.ServiceUnavailable]),
 * never cascade into it.
 */
interface PaymentServiceClient {
    fun authorize(request: AuthorizePaymentRequest, merchantApiKey: String, idempotencyKey: String): PaymentAuthorizationResponse
    fun capture(paymentId: String): PaymentOperationResponse
    fun cancel(paymentId: String): PaymentOperationResponse
}
