package com.siren.payment.infrastructure.settlement

import com.siren.payment.application.DistributedLock
import com.siren.payment.application.LockAcquisitionException
import com.siren.payment.application.RunSettlementBatchUseCase
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class SettlementBatchSchedulerTest {

    private val useCase = mockk<RunSettlementBatchUseCase>(relaxed = true)
    private val fixedNow = Instant.parse("2026-01-15T02:00:00Z")

    @Test
    fun `runs the batch for the start of today under a cluster-wide lock`() {
        val lock = FakeDistributedLock()
        val scheduler = SettlementBatchScheduler(useCase, lock) { fixedNow }

        scheduler.runDailySettlement()

        verify(exactly = 1) { useCase.run(Instant.parse("2026-01-15T00:00:00Z")) }
        assertThatLockWasTakenWith(lock, "settlement:batch-run")
    }

    @Test
    fun `does not propagate when the lock cannot be acquired, so the scheduler is not torn down`() {
        val lock = mockk<DistributedLock>()
        every { lock.withLock(any(), any(), any(), any<() -> Unit>()) } throws LockAcquisitionException("settlement:batch-run")
        val scheduler = SettlementBatchScheduler(useCase, lock) { fixedNow }

        scheduler.runDailySettlement()
    }

    @Test
    fun `does not propagate when the batch itself throws`() {
        val lock = FakeDistributedLock()
        every { useCase.run(any()) } throws RuntimeException("boom")
        val scheduler = SettlementBatchScheduler(useCase, lock) { fixedNow }

        scheduler.runDailySettlement()
    }

    private fun assertThatLockWasTakenWith(lock: FakeDistributedLock, key: String) {
        org.assertj.core.api.Assertions.assertThat(lock.lockedKeys).containsExactly(key)
    }
}

private class FakeDistributedLock : DistributedLock {
    val lockedKeys = mutableListOf<String>()
    override fun <T> withLock(key: String, waitTime: Duration, leaseTime: Duration, action: () -> T): T {
        lockedKeys.add(key)
        return action()
    }
}
