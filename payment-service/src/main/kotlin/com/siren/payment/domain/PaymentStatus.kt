package com.siren.payment.domain

enum class PaymentStatus {
    REQUESTED,
    AUTHORIZED,
    CAPTURED,
    CANCELLED,
    FAILED,
}
