package com.siren.payment.infrastructure.lock

import com.siren.payment.application.LockAcquisitionException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.redisson.Redisson
import org.redisson.api.RedissonClient
import org.redisson.config.Config
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerImageName
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RedissonDistributedLockTest {

    companion object {
        private lateinit var redisContainer: GenericContainer<*>
        private lateinit var redissonClient: RedissonClient

        @JvmStatic
        @BeforeAll
        fun startRedis() {
            redisContainer = GenericContainer(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379)
            redisContainer.start()

            val config = Config()
            config.useSingleServer().address = "redis://${redisContainer.host}:${redisContainer.getMappedPort(6379)}"
            redissonClient = Redisson.create(config)
        }

        @JvmStatic
        @AfterAll
        fun stopRedis() {
            redissonClient.shutdown()
            redisContainer.stop()
        }
    }

    private val lock = RedissonDistributedLock(redissonClient)

    private fun uniqueKey(): String = "lock_${UUID.randomUUID()}"

    @Test
    fun `runs the action and returns its result`() {
        val result = lock.withLock(uniqueKey(), Duration.ofSeconds(1), Duration.ofSeconds(5)) { "done" }

        assertThat(result).isEqualTo("done")
    }

    @Test
    fun `releases the lock after the action completes so a later caller can acquire it`() {
        val key = uniqueKey()

        lock.withLock(key, Duration.ofSeconds(1), Duration.ofSeconds(5)) { "first" }
        val second = lock.withLock(key, Duration.ofSeconds(1), Duration.ofSeconds(5)) { "second" }

        assertThat(second).isEqualTo("second")
    }

    @Test
    fun `serializes concurrent callers on the same key so a non-atomic read-modify-write never loses an update`() {
        val key = uniqueKey()
        val counter = AtomicInteger(0)
        val threadCount = 20
        val latch = CountDownLatch(threadCount)
        val executor = Executors.newFixedThreadPool(threadCount)

        try {
            repeat(threadCount) {
                executor.submit {
                    try {
                        lock.withLock(key, Duration.ofSeconds(5), Duration.ofSeconds(5)) {
                            val current = counter.get()
                            Thread.sleep(5)
                            counter.set(current + 1)
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdown()
        }

        assertThat(counter.get()).isEqualTo(threadCount)
    }

    @Test
    fun `throws when the lock cannot be acquired before the wait time elapses`() {
        val key = uniqueKey()
        val holderAcquired = CountDownLatch(1)
        val releaseHolder = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()

        try {
            executor.submit {
                lock.withLock(key, Duration.ofSeconds(1), Duration.ofSeconds(10)) {
                    holderAcquired.countDown()
                    releaseHolder.await(10, TimeUnit.SECONDS)
                }
            }
            holderAcquired.await(5, TimeUnit.SECONDS)

            assertThatThrownBy {
                lock.withLock(key, Duration.ofMillis(200), Duration.ofSeconds(5)) { "never runs" }
            }.isInstanceOf(LockAcquisitionException::class.java)

            releaseHolder.countDown()
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `propagates the action's exception and still releases the lock for the next caller`() {
        val key = uniqueKey()

        assertThatThrownBy {
            lock.withLock(key, Duration.ofSeconds(1), Duration.ofSeconds(5)) {
                throw IllegalStateException("boom")
            }
        }.isInstanceOf(IllegalStateException::class.java).hasMessage("boom")

        val afterFailure = lock.withLock(key, Duration.ofSeconds(1), Duration.ofSeconds(5)) { "released" }
        assertThat(afterFailure).isEqualTo("released")
    }

    @Test
    fun `a second caller acquires the lock once the first holder's lease expires without unlocking`() {
        val key = uniqueKey()
        val executor = Executors.newSingleThreadExecutor()

        try {
            val holderStarted = CountDownLatch(1)
            executor.submit {
                lock.withLock(key, Duration.ofSeconds(1), Duration.ofMillis(300)) {
                    holderStarted.countDown()
                    // Never unlocks explicitly; simulates a crashed holder. The short
                    // lease, not an unlock() call, is what frees the lock.
                    Thread.sleep(5_000)
                }
            }
            holderStarted.await(5, TimeUnit.SECONDS)

            val afterLeaseExpiry = lock.withLock(key, Duration.ofSeconds(5), Duration.ofSeconds(5)) { "acquired" }

            assertThat(afterLeaseExpiry).isEqualTo("acquired")
        } finally {
            executor.shutdown()
        }
    }
}
