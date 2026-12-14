package com.siren.payment.presentation

import com.siren.payment.application.AuthorizePaymentCommand
import com.siren.payment.application.AuthorizePaymentResult
import com.siren.payment.application.AuthorizePaymentUseCase
import com.siren.payment.application.CancelPaymentResult
import com.siren.payment.application.CancelPaymentUseCase
import com.siren.payment.application.CapturePaymentResult
import com.siren.payment.application.CapturePaymentUseCase
import com.siren.payment.application.PaymentAuthorizationOutcome
import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.security.MessageDigest

private const val AUTHORIZE_ENDPOINT = "/v1/payments"
private const val AUTHORIZE_HTTP_METHOD = "POST"

/**
 * SHA-256 hex digest (64 chars) to fit the idempotency_records.request_fingerprint VARCHAR(64) column exactly.
 * Hashes [AuthorizePaymentRequest]'s data-class `toString()`, which covers every field that affects the
 * business outcome (merchantId/amountMinorUnits/currency) since it includes all primary-constructor
 * properties. That representation is implicitly load-bearing: changing the DTO's field order, names, or
 * `toString()` format would change the hash for an otherwise-identical request across a deploy.
 */
internal fun fingerprintOf(request: AuthorizePaymentRequest): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(request.toString().toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
}

/**
 * This API is called by main-server only (an internal service boundary),
 * not directly by merchants — so `X-Merchant-Api-Key` identifies which
 * merchant main-server is acting on behalf of for idempotency scoping, not
 * an externally-issued, independently-authenticated credential. A real
 * merchant-facing public API, with its own key issuance/validation, is a
 * separate, not-yet-built concern.
 */
@RestController
@RequestMapping("/v1/payments")
class PaymentController(
    private val authorizePaymentUseCase: AuthorizePaymentUseCase,
    private val capturePaymentUseCase: CapturePaymentUseCase,
    private val cancelPaymentUseCase: CancelPaymentUseCase,
) {
    @PostMapping
    fun authorize(
        @RequestHeader("X-Merchant-Api-Key") merchantApiKey: String,
        @RequestHeader("X-Idempotency-Key") idempotencyKey: String,
        @RequestBody request: AuthorizePaymentRequest,
    ): ResponseEntity<Any> {
        val command = AuthorizePaymentCommand(
            merchantId = request.merchantId,
            merchantApiKey = merchantApiKey,
            httpMethod = AUTHORIZE_HTTP_METHOD,
            endpoint = AUTHORIZE_ENDPOINT,
            clientIdempotencyKey = idempotencyKey,
            amount = Money(request.amountMinorUnits, Currency.valueOf(request.currency)),
            requestFingerprint = fingerprintOf(request),
        )

        return when (val result = authorizePaymentUseCase.handle(command)) {
            is AuthorizePaymentResult.Completed -> ResponseEntity.ok(toResponse(result.outcome))
            AuthorizePaymentResult.DuplicateInProgress ->
                ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ErrorResponse("DUPLICATE_IN_PROGRESS", "an authorization for this idempotency key is already in progress"))
            AuthorizePaymentResult.PayloadMismatch ->
                ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(ErrorResponse("PAYLOAD_MISMATCH", "this idempotency key was already used with a different request"))
        }
    }

    @PostMapping("/{paymentId}/capture")
    fun capture(@PathVariable paymentId: String): ResponseEntity<Any> =
        when (val result = capturePaymentUseCase.handle(PaymentId(paymentId))) {
            is CapturePaymentResult.Captured -> ResponseEntity.ok(PaymentResponse(result.paymentId.value, result.status.name))
            CapturePaymentResult.NotFound -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(notFoundBody(paymentId))
            CapturePaymentResult.AlreadyCaptured -> ResponseEntity.ok(PaymentResponse(paymentId, "CAPTURED"))
            is CapturePaymentResult.InvalidState ->
                ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ErrorResponse("INVALID_STATE", "cannot capture a payment in status ${result.currentStatus}"))
        }

    @PostMapping("/{paymentId}/cancel")
    fun cancel(@PathVariable paymentId: String): ResponseEntity<Any> =
        when (val result = cancelPaymentUseCase.handle(PaymentId(paymentId))) {
            is CancelPaymentResult.Cancelled -> ResponseEntity.ok(PaymentResponse(result.paymentId.value, result.status.name))
            CancelPaymentResult.NotFound -> ResponseEntity.status(HttpStatus.NOT_FOUND).body(notFoundBody(paymentId))
            CancelPaymentResult.AlreadyCancelled -> ResponseEntity.ok(PaymentResponse(paymentId, "CANCELLED"))
            is CancelPaymentResult.InvalidState ->
                ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ErrorResponse("INVALID_STATE", "cannot cancel a payment in status ${result.currentStatus}"))
            CancelPaymentResult.CaptureLedgerRecordMissing ->
                ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ErrorResponse("CAPTURE_LEDGER_RECORD_MISSING", "payment is captured but its capture ledger entry is missing"))
        }

    private fun toResponse(outcome: PaymentAuthorizationOutcome): PaymentResponse = when (outcome) {
        is PaymentAuthorizationOutcome.Authorized -> PaymentResponse(outcome.paymentId.value, outcome.status.name)
        is PaymentAuthorizationOutcome.Declined -> PaymentResponse(outcome.paymentId.value, "DECLINED", outcome.reason)
    }

    private fun notFoundBody(paymentId: String): ErrorResponse = ErrorResponse("NOT_FOUND", "no payment found for id $paymentId")

    /**
     * An invalid request body (e.g. `Currency.valueOf` on an unknown code) is a caller bug, not a
     * payment-service outage — it must come back as 400, not an unhandled 500. Letting it fall through to
     * a generic 500 would make main-server's client retry it three times and eventually report
     * ServiceUnavailable, masking a deterministic bug as a transient infrastructure failure.
     */
    @ExceptionHandler(IllegalArgumentException::class)
    fun handleInvalidRequest(ex: IllegalArgumentException): ResponseEntity<ErrorResponse> =
        ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ErrorResponse("INVALID_REQUEST", ex.message ?: "invalid request"))
}
