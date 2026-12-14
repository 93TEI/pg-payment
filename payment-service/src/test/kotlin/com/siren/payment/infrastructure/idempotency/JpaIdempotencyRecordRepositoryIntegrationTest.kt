package com.siren.payment.infrastructure.idempotency

import com.siren.payment.domain.IdempotencyKey
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Exercises the real Postgres unique constraint, not a fake, because the
 * thing under test IS the atomicity guarantee that constraint provides —
 * a fake map would not reproduce the race this class exists to resolve.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaIdempotencyRecordRepository::class)
@Testcontainers
class JpaIdempotencyRecordRepositoryIntegrationTest {

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:16-alpine")

        @JvmStatic
        @DynamicPropertySource
        fun registerDataSource(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }
    }

    @Autowired
    private lateinit var repository: JpaIdempotencyRecordRepository

    private val key = IdempotencyKey(
        merchantApiKey = "merchant-1",
        httpMethod = "POST",
        endpoint = "/v1/payments",
        clientKey = "client-idem-key-1",
    )

    @Test
    fun `reserves a brand new key and returns null to signal the caller won the race`() {
        val result = repository.insertIfAbsent(uniqueKey(), requestFingerprint = "fingerprint-a")

        assertThat(result).isNull()
    }

    @Test
    fun `returns the existing record when the key was already reserved`() {
        val freshKey = uniqueKey()
        repository.insertIfAbsent(freshKey, requestFingerprint = "fingerprint-a")

        val result = repository.insertIfAbsent(freshKey, requestFingerprint = "fingerprint-a")

        assertThat(result).isNotNull
        assertThat(result!!.key).isEqualTo(freshKey)
        assertThat(result.requestFingerprint).isEqualTo("fingerprint-a")
    }

    @Test
    fun `marking a reservation completed makes the stored response visible on the next lookup`() {
        val freshKey = uniqueKey()
        repository.insertIfAbsent(freshKey, requestFingerprint = "fingerprint-a")

        repository.markCompleted(freshKey, responseBody = """{"paymentId":"pay_123"}""")
        val result = repository.insertIfAbsent(freshKey, requestFingerprint = "fingerprint-a")

        assertThat(result!!.responseBody).isEqualTo("""{"paymentId":"pay_123"}""")
    }

    @Test
    fun `under concurrent reservation attempts for the same key, exactly one caller wins the race`() {
        val freshKey = uniqueKey()
        val threadCount = 20
        val executor = Executors.newFixedThreadPool(threadCount)
        val readyLatch = CountDownLatch(threadCount)
        val startLatch = CountDownLatch(1)
        val results = CopyOnWriteArrayList<Boolean>() // true == this caller won (got null)

        repeat(threadCount) {
            executor.submit {
                readyLatch.countDown()
                startLatch.await()
                val result = repository.insertIfAbsent(freshKey, requestFingerprint = "fingerprint-a")
                results.add(result == null)
            }
        }

        readyLatch.await()
        startLatch.countDown()
        executor.shutdown()
        executor.awaitTermination(30, TimeUnit.SECONDS)

        assertThat(results).hasSize(threadCount)
        assertThat(results.count { it }).isEqualTo(1)
    }

    /**
     * REQUIRES_NEW writes commit independently of @DataJpaTest's per-method
     * transaction rollback, and this container (and its data) is shared
     * across every test method. A per-instance counter would reset to the
     * same values each time JUnit creates a fresh test instance per method,
     * silently colliding with rows a different test already committed —
     * a random UUID is the only safe way to guarantee a never-before-seen key.
     */
    private fun uniqueKey(): IdempotencyKey =
        key.copy(clientKey = "${key.clientKey}-${java.util.UUID.randomUUID()}")
}
