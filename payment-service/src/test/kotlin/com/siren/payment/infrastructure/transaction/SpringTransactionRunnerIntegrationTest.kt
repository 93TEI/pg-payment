package com.siren.payment.infrastructure.transaction

import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import com.siren.payment.domain.OutboxMessage
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.infrastructure.outbox.JpaOutboxRepository
import com.siren.payment.infrastructure.outbox.OutboxMessageJpaRepository
import com.siren.payment.infrastructure.payment.JpaPaymentRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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

/**
 * Proves the one property that justifies having this type at all: a payment
 * save and its outbox message either both land or neither does, even though
 * [JpaPaymentRepository] and [JpaOutboxRepository] are otherwise two
 * independent repositories with no shared transaction of their own.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaPaymentRepository::class, JpaOutboxRepository::class, SpringTransactionRunner::class)
@Testcontainers
class SpringTransactionRunnerIntegrationTest {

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
    private lateinit var transactionRunner: SpringTransactionRunner

    @Autowired
    private lateinit var paymentRepository: JpaPaymentRepository

    @Autowired
    private lateinit var outboxMessageJpaRepository: OutboxMessageJpaRepository

    private fun uniquePaymentId(): PaymentId = PaymentId("pay_${UUID.randomUUID()}")

    @Test
    fun `returns the action's result`() {
        val result = transactionRunner.runInNewTransaction { "done" }

        assertThat(result).isEqualTo("done")
    }

    @Test
    fun `commits both the payment and its outbox message as one unit`() {
        val payment = Payment.request(uniquePaymentId(), "merchant-1", Money(10_000, Currency.KRW)).authorize()
        val message = OutboxMessage(
            aggregateType = "Payment",
            aggregateId = payment.id.value,
            eventType = "PaymentAuthorized",
            payload = """{"paymentId":"${payment.id.value}"}""",
            occurredAt = Instant.now(),
        )

        transactionRunner.runInNewTransaction {
            paymentRepository.save(payment)
            outboxMessageJpaRepository.save(com.siren.payment.infrastructure.outbox.OutboxMessageEntity.fromDomain(message))
        }

        assertThat(paymentRepository.findById(payment.id)).isEqualTo(payment)
        assertThat(outboxMessageJpaRepository.findByPublishedAtIsNullOrderById().map { it.aggregateId })
            .contains(payment.id.value)
    }

    @Test
    fun `rolls back the payment save too when the outbox write that follows it fails`() {
        val payment = Payment.request(uniquePaymentId(), "merchant-1", Money(10_000, Currency.KRW)).authorize()

        assertThatThrownBy {
            transactionRunner.runInNewTransaction<Unit> {
                paymentRepository.save(payment)
                throw IllegalStateException("simulated outbox failure")
            }
        }.isInstanceOf(IllegalStateException::class.java)

        assertThat(paymentRepository.findById(payment.id)).isNull()
    }
}
