package com.siren.payment.infrastructure.payment

import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "payments")
class PaymentEntity(
    @Id
    @Column(nullable = false)
    val id: String,

    @Column(name = "merchant_id", nullable = false)
    val merchantId: String,

    @Column(name = "amount_minor_units", nullable = false)
    val amountMinorUnits: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val currency: Currency,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val status: PaymentStatus,
) {
    fun toDomain(): Payment =
        Payment.reconstitute(PaymentId(id), merchantId, Money(amountMinorUnits, currency), status)

    companion object {
        fun fromDomain(payment: Payment): PaymentEntity = PaymentEntity(
            id = payment.id.value,
            merchantId = payment.merchantId,
            amountMinorUnits = payment.amount.minorUnits,
            currency = payment.amount.currency,
            status = payment.status,
        )
    }
}
