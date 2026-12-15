package com.siren.payment.infrastructure.settlement

import com.siren.payment.application.DistributedLock
import com.siren.payment.application.RunSettlementBatchUseCase
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * The current, local trigger for [RunSettlementBatchUseCase] — a plain
 * stand-in, the same role [com.siren.payment.infrastructure.outbox.OutboxRelay]'s
 * `@Scheduled` plays for outbox publishing. The use case itself knows
 * nothing about cron or this class; swapping this trigger for an AWS
 * EventBridge Scheduler/AWS Batch adapter later means replacing only this
 * file, never [RunSettlementBatchUseCase].
 *
 * Wrapped in one coarse, cluster-wide lock rather than a per-merchant lock:
 * the batch runs at most once a day, so the contention cost of a single
 * lock is negligible, and a single key is far simpler to reason about than
 * per-merchant locking would be for a job that is not merchant-partitioned
 * to begin with.
 */
@Component
class SettlementBatchScheduler(
    private val runSettlementBatchUseCase: RunSettlementBatchUseCase,
    private val distributedLock: DistributedLock,
    private val now: () -> Instant = Instant::now,
) {
    private val log = LoggerFactory.getLogger(SettlementBatchScheduler::class.java)

    @Scheduled(cron = "\${payment.settlement.cron:0 0 2 * * *}")
    fun runDailySettlement() {
        val periodEnd = now().truncatedTo(ChronoUnit.DAYS)
        try {
            distributedLock.withLock(SETTLEMENT_BATCH_LOCK_KEY, SETTLEMENT_BATCH_LOCK_WAIT_TIME, SETTLEMENT_BATCH_LOCK_LEASE_TIME) {
                runSettlementBatchUseCase.run(periodEnd)
            }
        } catch (e: Exception) {
            log.error("settlement_batch_run_failed period_end={}", periodEnd, e)
        }
    }
}

private val SETTLEMENT_BATCH_LOCK_KEY = "settlement:batch-run"
private val SETTLEMENT_BATCH_LOCK_WAIT_TIME: Duration = Duration.ofSeconds(5)
private val SETTLEMENT_BATCH_LOCK_LEASE_TIME: Duration = Duration.ofMinutes(30)
