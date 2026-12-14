package com.siren.payment.infrastructure.outbox

import com.siren.payment.domain.OutboxMessage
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
import java.time.Instant
import java.util.UUID

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaOutboxRepository::class)
@Testcontainers
class JpaOutboxRepositoryIntegrationTest {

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
    private lateinit var repository: JpaOutboxRepository

    @Autowired
    private lateinit var jpaRepository: OutboxMessageJpaRepository

    private fun uniqueAggregateId(): String = "pay_${UUID.randomUUID()}"

    @Test
    fun `saves a message so it shows up as unpublished`() {
        val aggregateId = uniqueAggregateId()
        val message = OutboxMessage(
            aggregateType = "Payment",
            aggregateId = aggregateId,
            eventType = "PaymentAuthorized",
            payload = """{"paymentId":"$aggregateId"}""",
            occurredAt = Instant.now(),
        )

        repository.save(message)

        val unpublished = jpaRepository.findByPublishedAtIsNullOrderById()
        assertThat(unpublished.map { it.toDomain() }).contains(message)
    }

    @Test
    fun `a message saved twice with the same content is stored as two separate rows`() {
        val aggregateId = uniqueAggregateId()
        val message = OutboxMessage(
            aggregateType = "Payment",
            aggregateId = aggregateId,
            eventType = "PaymentAuthorized",
            payload = """{"paymentId":"$aggregateId"}""",
            occurredAt = Instant.now(),
        )

        repository.save(message)
        repository.save(message)

        val matching = jpaRepository.findByPublishedAtIsNullOrderById().filter { it.aggregateId == aggregateId }
        assertThat(matching).hasSize(2)
    }
}
