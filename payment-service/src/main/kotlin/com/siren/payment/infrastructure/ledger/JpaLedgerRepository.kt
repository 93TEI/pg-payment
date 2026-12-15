package com.siren.payment.infrastructure.ledger

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.siren.payment.application.LedgerRepository
import com.siren.payment.domain.Currency
import com.siren.payment.domain.EntryDirection
import com.siren.payment.domain.LedgerAccount
import com.siren.payment.domain.LedgerEntry
import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class JpaLedgerRepository(
    private val jpaRepository: LedgerTransactionJpaRepository,
    private val objectMapper: ObjectMapper,
) : LedgerRepository {

    override fun save(transaction: LedgerTransaction) {
        jpaRepository.save(
            LedgerTransactionEntity(
                paymentId = transaction.paymentId.value,
                merchantId = transaction.merchantId,
                type = transaction.type,
                entries = objectMapper.writeValueAsString(transaction.entries.map(::toDto)),
                recordedAt = transaction.recordedAt,
                settledAt = transaction.settledAt,
            ),
        )
    }

    override fun findByPaymentIdAndType(paymentId: PaymentId, type: LedgerTransactionType): LedgerTransaction? {
        val entity = jpaRepository.findByPaymentIdAndType(paymentId.value, type) ?: return null
        return toDomain(entity)
    }

    override fun findUnsettledTransactions(merchantId: String, asOf: Instant): List<LedgerTransaction> =
        jpaRepository.findByMerchantIdAndSettledAtIsNullAndRecordedAtLessThanEqual(merchantId, asOf).map(::toDomain)

    override fun markSettled(paymentId: PaymentId, type: LedgerTransactionType, settledAt: Instant) {
        jpaRepository.markSettled(paymentId.value, type, settledAt)
    }

    override fun findMerchantIdsWithUnsettledTransactions(asOf: Instant): List<String> =
        jpaRepository.findDistinctMerchantIdsWithUnsettledTransactions(asOf)

    private fun toDomain(entity: LedgerTransactionEntity): LedgerTransaction {
        val entries: List<LedgerEntryDto> = objectMapper.readValue(entity.entries)
        return LedgerTransaction(
            paymentId = PaymentId(entity.paymentId),
            merchantId = entity.merchantId,
            type = entity.type,
            entries = entries.map(::toDomain),
            recordedAt = entity.recordedAt,
            settledAt = entity.settledAt,
        )
    }

    private fun toDto(entry: LedgerEntry): LedgerEntryDto = LedgerEntryDto(
        account = entry.account.name,
        direction = entry.direction.name,
        amountMinorUnits = entry.amount.minorUnits,
        currency = entry.amount.currency.name,
    )

    private fun toDomain(dto: LedgerEntryDto): LedgerEntry = LedgerEntry(
        account = LedgerAccount.valueOf(dto.account),
        direction = EntryDirection.valueOf(dto.direction),
        amount = Money(dto.amountMinorUnits, Currency.valueOf(dto.currency)),
    )

    private data class LedgerEntryDto(
        val account: String,
        val direction: String,
        val amountMinorUnits: Long,
        val currency: String,
    )
}
