package com.siren.payment.application

import org.slf4j.LoggerFactory
import java.time.Instant

/**
 * The trigger-agnostic settlement batch: finds every merchant with an
 * unsettled balance as of [periodEnd] and settles each independently, so one
 * merchant's failure (e.g. a [PayoutGateway] error) never blocks the rest —
 * the same per-item isolation [com.siren.payment.infrastructure.outbox.OutboxRelay]
 * uses for its own per-message loop.
 *
 * This class knows nothing about *how* it gets invoked — a local cron, a
 * manual admin call, or eventually an AWS EventBridge Scheduler/Batch
 * trigger calling it from a different entry point. That is entirely the
 * caller's concern, not this one's.
 */
class RunSettlementBatchUseCase(
    private val ledgerRepository: LedgerRepository,
    private val settleMerchantUseCase: SettleMerchantUseCase,
) {
    private val log = LoggerFactory.getLogger(RunSettlementBatchUseCase::class.java)

    fun run(periodEnd: Instant) {
        val merchantIds = ledgerRepository.findMerchantIdsWithUnsettledTransactions(periodEnd)
        merchantIds.forEach { merchantId ->
            try {
                settleMerchantUseCase.handle(merchantId, periodEnd)
            } catch (e: Exception) {
                log.error("settlement_batch_merchant_failed merchant_id={} period_end={}", merchantId, periodEnd, e)
            }
        }
    }
}
