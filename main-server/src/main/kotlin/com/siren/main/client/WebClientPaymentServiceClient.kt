package com.siren.main.client

import io.github.resilience4j.bulkhead.annotation.Bulkhead
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker
import io.github.resilience4j.retry.annotation.Retry
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono
import java.time.Duration

private const val RESILIENCE_INSTANCE = "payment-service"
private val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(3)

/**
 * `@CircuitBreaker`/`@Bulkhead`/`@Retry` only ever see payment-service
 * *being unavailable* (connection failure, 5xx, timeout) — never a 4xx
 * business outcome like "duplicate in progress" or "payment not found".
 * [exchangeToMono] maps every recognized 4xx straight to a normal return
 * value with no exception at all, so those never get counted as failures
 * or retried; only an unrecognized status or a genuine transport error
 * reaches [authorizeFallback]/[captureFallback]/[cancelFallback].
 *
 * `fallbackMethod` is declared on `@Retry`, not `@CircuitBreaker`: Resilience4j's
 * default Spring aspect nesting is Retry (outermost) wrapping CircuitBreaker
 * wrapping Bulkhead (innermost). A fallback on the inner `@CircuitBreaker`
 * would swallow each failure into a normal return value immediately, so the
 * outer `@Retry` would see a "successful" call and never retry at all.
 */
@Component
class WebClientPaymentServiceClient(
    webClientBuilder: WebClient.Builder,
    @Value("\${payment-service.base-url}") baseUrl: String,
) : PaymentServiceClient {

    private val webClient = webClientBuilder.baseUrl(baseUrl).build()

    @CircuitBreaker(name = RESILIENCE_INSTANCE)
    @Bulkhead(name = RESILIENCE_INSTANCE)
    @Retry(name = RESILIENCE_INSTANCE, fallbackMethod = "authorizeFallback")
    override fun authorize(request: AuthorizePaymentRequest, merchantApiKey: String, idempotencyKey: String): PaymentAuthorizationResponse =
        webClient.post()
            .uri("/v1/payments")
            .header("X-Merchant-Api-Key", merchantApiKey)
            .header("X-Idempotency-Key", idempotencyKey)
            .bodyValue(request)
            .exchangeToMono { response ->
                when (response.statusCode()) {
                    HttpStatus.OK -> response.bodyToMono(PaymentResponseDto::class.java).map { toAuthorizationResponse(it) }
                    HttpStatus.CONFLICT -> response.releaseBody().thenReturn(PaymentAuthorizationResponse.DuplicateInProgress)
                    HttpStatus.UNPROCESSABLE_ENTITY -> response.releaseBody().thenReturn(PaymentAuthorizationResponse.PayloadMismatch)
                    HttpStatus.BAD_REQUEST ->
                        response.bodyToMono(ErrorResponseDto::class.java).map { PaymentAuthorizationResponse.InvalidRequest(it.message) }
                    else -> response.createException().flatMap { Mono.error(it) }
                }
            }
            .timeout(REQUEST_TIMEOUT)
            .block()!!

    @Suppress("UNUSED_PARAMETER")
    fun authorizeFallback(request: AuthorizePaymentRequest, merchantApiKey: String, idempotencyKey: String, ex: Exception): PaymentAuthorizationResponse =
        PaymentAuthorizationResponse.ServiceUnavailable

    @CircuitBreaker(name = RESILIENCE_INSTANCE)
    @Bulkhead(name = RESILIENCE_INSTANCE)
    @Retry(name = RESILIENCE_INSTANCE, fallbackMethod = "captureFallback")
    override fun capture(paymentId: String): PaymentOperationResponse =
        webClient.post()
            .uri("/v1/payments/{paymentId}/capture", paymentId)
            .exchangeToMono { response -> toOperationResponse(response) }
            .timeout(REQUEST_TIMEOUT)
            .block()!!

    @Suppress("UNUSED_PARAMETER")
    fun captureFallback(paymentId: String, ex: Exception): PaymentOperationResponse = PaymentOperationResponse.ServiceUnavailable

    @CircuitBreaker(name = RESILIENCE_INSTANCE)
    @Bulkhead(name = RESILIENCE_INSTANCE)
    @Retry(name = RESILIENCE_INSTANCE, fallbackMethod = "cancelFallback")
    override fun cancel(paymentId: String): PaymentOperationResponse =
        webClient.post()
            .uri("/v1/payments/{paymentId}/cancel", paymentId)
            .exchangeToMono { response -> toOperationResponse(response) }
            .timeout(REQUEST_TIMEOUT)
            .block()!!

    @Suppress("UNUSED_PARAMETER")
    fun cancelFallback(paymentId: String, ex: Exception): PaymentOperationResponse = PaymentOperationResponse.ServiceUnavailable

    private fun toOperationResponse(response: ClientResponse): Mono<PaymentOperationResponse> =
        when (response.statusCode()) {
            HttpStatus.OK -> response.bodyToMono(PaymentResponseDto::class.java).map { PaymentOperationResponse.Success(it.paymentId, it.status) }
            HttpStatus.NOT_FOUND -> response.releaseBody().thenReturn(PaymentOperationResponse.NotFound)
            HttpStatus.CONFLICT -> response.bodyToMono(ErrorResponseDto::class.java).map { PaymentOperationResponse.InvalidState(it.message) }
            else -> response.createException().flatMap { Mono.error(it) }
        }

    private fun toAuthorizationResponse(dto: PaymentResponseDto): PaymentAuthorizationResponse =
        if (dto.status == "DECLINED") {
            PaymentAuthorizationResponse.Declined(dto.paymentId, dto.reason ?: "declined")
        } else {
            PaymentAuthorizationResponse.Authorized(dto.paymentId, dto.status)
        }

    private data class PaymentResponseDto(val paymentId: String, val status: String, val reason: String? = null)
    private data class ErrorResponseDto(val code: String, val message: String)
}
