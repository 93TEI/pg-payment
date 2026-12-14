package com.siren.payment.application

import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId

interface PaymentRepository {
    fun save(payment: Payment)
    fun findById(id: PaymentId): Payment?
}
