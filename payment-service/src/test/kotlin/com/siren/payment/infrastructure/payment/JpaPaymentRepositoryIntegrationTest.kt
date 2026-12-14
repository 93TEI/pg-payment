package com.siren.payment.infrastructure.payment

import com.siren.payment.domain.Currency
import com.siren.payment.domain.Money
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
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
import java.util.UUID

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaPaymentRepository::class)
@Testcontainers
class JpaPaymentRepositoryIntegrationTest {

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
    private lateinit var repository: JpaPaymentRepository

    @Test
    fun `returns null for a payment id that was never saved`() {
        assertThat(repository.findById(PaymentId(uniqueId()))).isNull()
    }

    @Test
    fun `finds a saved payment with its amount and status intact`() {
        val payment = Payment.request(PaymentId(uniqueId()), "merchant-1", Money(10_000, Currency.KRW))
        repository.save(payment)

        val found = repository.findById(payment.id)

        assertThat(found).isEqualTo(payment)
    }

    @Test
    fun `persists a later status transition as an update to the same row, not a new row`() {
        val id = PaymentId(uniqueId())
        val requested = Payment.request(id, "merchant-1", Money(10_000, Currency.KRW))
        repository.save(requested)

        repository.save(requested.authorize())

        val found = repository.findById(id)
        assertThat(found?.status).isEqualTo(PaymentStatus.AUTHORIZED)
    }

    private fun uniqueId(): String = "pay_${UUID.randomUUID()}"
}
