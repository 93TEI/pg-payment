package com.siren.payment.infrastructure.lock

import com.siren.payment.application.DistributedLock
import com.siren.payment.application.LockAcquisitionException
import org.redisson.api.RedissonClient
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.TimeUnit

@Component
class RedissonDistributedLock(
    private val redissonClient: RedissonClient,
) : DistributedLock {

    override fun <T> withLock(key: String, waitTime: Duration, leaseTime: Duration, action: () -> T): T {
        val lock = redissonClient.getLock(key)
        val acquired = try {
            lock.tryLock(waitTime.toMillis(), leaseTime.toMillis(), TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw interrupted
        }
        if (!acquired) {
            throw LockAcquisitionException(key)
        }
        return try {
            action()
        } finally {
            if (lock.isHeldByCurrentThread) {
                lock.unlock()
            }
        }
    }
}
