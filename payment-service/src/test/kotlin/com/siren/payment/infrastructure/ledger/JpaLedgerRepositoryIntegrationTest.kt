package com.siren.payment.infrastructure.ledger

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.siren.payment.domain.Currency
import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Money
import com.siren.payment.domain.PaymentId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.dao.IncorrectResultSizeDataAccessException
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant
import java.util.UUID

/** No ObjectMapper bean exists in this slice test; built manually, same as JacksonPaymentAuthorizationOutcomeCodecTest. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class JpaLedgerRepositoryIntegrationTest {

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
    private lateinit var jpaRepository: LedgerTransactionJpaRepository

    private val repository: JpaLedgerRepository by lazy {
        JpaLedgerRepository(jpaRepository, ObjectMapper().registerKotlinModule())
    }

    private val now = Instant.parse("2026-01-01T00:00:00Z")

    private fun uniquePaymentId(): PaymentId = PaymentId("pay_${UUID.randomUUID()}")

    @Test
    fun `returns null when no capture transaction is on record for a payment`() {
        assertThat(repository.findByPaymentIdAndType(uniquePaymentId(), LedgerTransactionType.CAPTURE)).isNull()
    }

    @Test
    fun `saves a capture transaction and finds it back with entries intact`() {
        val paymentId = uniquePaymentId()
        val capture = LedgerTransaction.forCapture(paymentId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), now)

        repository.save(capture)

        val found = repository.findByPaymentIdAndType(paymentId, LedgerTransactionType.CAPTURE)
        assertThat(found).isEqualTo(capture)
    }

    @Test
    fun `distinguishes a capture from a refund for the same payment`() {
        val paymentId = uniquePaymentId()
        val capture = LedgerTransaction.forCapture(paymentId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), now)
        val refund = LedgerTransaction.forRefund(capture, now)

        repository.save(capture)
        repository.save(refund)

        assertThat(repository.findByPaymentIdAndType(paymentId, LedgerTransactionType.CAPTURE)).isEqualTo(capture)
        assertThat(repository.findByPaymentIdAndType(paymentId, LedgerTransactionType.REFUND)).isEqualTo(refund)
    }

    @Test
    fun `fails loudly instead of silently picking one row if more than one ever matches`() {
        val paymentId = uniquePaymentId()
        val first = LedgerTransaction.forCapture(paymentId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), now)
        val second = LedgerTransaction.forCapture(paymentId, Money(20_000, Currency.KRW), Money(600, Currency.KRW), now)
        repository.save(first)
        repository.save(second)

        assertThatThrownBy { repository.findByPaymentIdAndType(paymentId, LedgerTransactionType.CAPTURE) }
            .isInstanceOf(IncorrectResultSizeDataAccessException::class.java)
    }
}
