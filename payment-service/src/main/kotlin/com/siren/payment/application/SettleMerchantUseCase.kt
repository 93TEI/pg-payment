package com.siren.payment.application

import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.NetMerchantPayable
import com.siren.payment.domain.OutboxMessage
import com.siren.payment.domain.Settlement
import com.siren.payment.domain.SettlementId
import com.siren.payment.domain.SettlementStatus
import java.time.Instant

sealed interface SettleMerchantResult {
    data class Settled(val settlement: Settlement) : SettleMerchantResult
    data object NothingToSettle : SettleMerchantResult
}

/**
 * Totals up a merchant's unsettled MERCHANT_PAYABLE balance as of [periodEnd]
 * via [LedgerTransaction.netMerchantPayable] and pays it out through
 * [payoutGateway] — the same "call the external party first, persist only
 * once the outcome is known" shape as [AuthorizePaymentUseCase]. A failed
 * payout leaves every transaction unsettled, so the next batch run retries
 * the same amount automatically; no separate retry bookkeeping is needed.
 *
 * A net-zero balance (e.g. a capture fully refunded within the same period)
 * is marked settled without ever calling the payout gateway or creating a
 * [Settlement] record — there is nothing to pay, so there is nothing to
 * record, but the transactions still must not be reconsidered forever.
 *
 * An [NetMerchantPayable.Overpaid] balance (a refund, in a later period, for
 * a capture that was already settled and paid out) is deliberately left
 * unsettled rather than marked settled: the debt is real, and marking it
 * settled would forgive it. It carries forward unsettled so it nets against
 * the merchant's next capture instead.
 */
class SettleMerchantUseCase(
    private val ledgerRepository: LedgerRepository,
    private val settlementRepository: SettlementRepository,
    private val outboxRepository: OutboxRepository,
    private val transactionRunner: TransactionRunner,
    private val payoutGateway: PayoutGateway,
    private val nextSettlementId: () -> SettlementId,
    private val now: () -> Instant = Instant::now,
) {
    fun handle(merchantId: String, periodEnd: Instant): SettleMerchantResult {
        val unsettled = ledgerRepository.findUnsettledTransactions(merchantId, periodEnd)
        if (unsettled.isEmpty()) return SettleMerchantResult.NothingToSettle

        val amount = when (val net = LedgerTransaction.netMerchantPayable(unsettled)) {
            is NetMerchantPayable.Settled -> {
                transactionRunner.runInNewTransaction { markAllSettled(unsettled) }
                return SettleMerchantResult.NothingToSettle
            }
            is NetMerchantPayable.Overpaid -> return SettleMerchantResult.NothingToSettle
            is NetMerchantPayable.Payable -> net.amount
        }

        val settlement = when (val decision = payoutGateway.payout(merchantId, amount)) {
            is PayoutDecision.Completed ->
                Settlement.paid(nextSettlementId(), merchantId, amount, periodEnd, decision.payoutReference, now())
            is PayoutDecision.Failed ->
                Settlement.failed(nextSettlementId(), merchantId, amount, periodEnd, decision.reason, now())
        }

        persist(settlement, unsettled)
        return SettleMerchantResult.Settled(settlement)
    }

    private fun persist(settlement: Settlement, unsettled: List<LedgerTransaction>) {
        val eventType = if (settlement.status == SettlementStatus.PAID) "SettlementPaid" else "SettlementFailed"
        val message = OutboxMessage(
            aggregateType = "Settlement",
            aggregateId = settlement.id.value,
            eventType = eventType,
            payload = "merchantId=${settlement.merchantId};amountMinorUnits=${settlement.amount.minorUnits};" +
                "currency=${settlement.amount.currency};status=${settlement.status}",
            occurredAt = now(),
        )

        transactionRunner.runInNewTransaction {
            settlementRepository.save(settlement)
            if (settlement.status == SettlementStatus.PAID) {
                markAllSettled(unsettled)
            }
            outboxRepository.save(message)
        }
    }

    private fun markAllSettled(unsettled: List<LedgerTransaction>) {
        unsettled.forEach { ledgerRepository.markSettled(it.paymentId, it.type, now()) }
    }
}
