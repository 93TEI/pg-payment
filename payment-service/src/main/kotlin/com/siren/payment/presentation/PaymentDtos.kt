package com.siren.payment.presentation

data class AuthorizePaymentRequest(
    val merchantId: String,
    val amountMinorUnits: Long,
    val currency: String,
)

data class PaymentResponse(
    val paymentId: String,
    val status: String,
    val reason: String? = null,
)

data class ErrorResponse(
    val code: String,
    val message: String,
)
