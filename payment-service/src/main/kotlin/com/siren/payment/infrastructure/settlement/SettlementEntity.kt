package com.siren.payment.infrastructure.settlement

import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import com.siren.payment.domain.Settlement
import com.siren.payment.domain.SettlementId
import com.siren.payment.domain.SettlementStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "settlements")
class SettlementEntity(
    @Id
    @Column(nullable = false)
    val id: String,

    @Column(name = "merchant_id", nullable = false)
    val merchantId: String,

    @Column(name = "amount_minor_units", nullable = false)
    val amountMinorUnits: Long,

    @Column(nullable = false)
    val currency: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    val status: SettlementStatus,

    @Column(name = "payout_reference")
    val payoutReference: String? = null,

    @Column(name = "failure_reason")
    val failureReason: String? = null,

    @Column(name = "period_end", nullable = false)
    val periodEnd: Instant,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    fun toDomain(): Settlement = Settlement(
        id = SettlementId(id),
        merchantId = merchantId,
        amount = Money(amountMinorUnits, Currency.valueOf(currency)),
        periodEnd = periodEnd,
        status = status,
        payoutReference = payoutReference,
        failureReason = failureReason,
        createdAt = createdAt,
    )

    companion object {
        fun fromDomain(settlement: Settlement): SettlementEntity = SettlementEntity(
            id = settlement.id.value,
            merchantId = settlement.merchantId,
            amountMinorUnits = settlement.amount.minorUnits,
            currency = settlement.amount.currency.name,
            status = settlement.status,
            payoutReference = settlement.payoutReference,
            failureReason = settlement.failureReason,
            periodEnd = settlement.periodEnd,
            createdAt = settlement.createdAt,
        )
    }
}
