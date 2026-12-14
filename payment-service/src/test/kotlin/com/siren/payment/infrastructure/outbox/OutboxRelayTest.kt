package com.siren.payment.infrastructure.outbox

import com.siren.payment.domain.OutboxMessage
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.amqp.AmqpException
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.aop.support.AopUtils
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant
import java.util.UUID

/**
 * RabbitTemplate is mocked (an unmanaged dependency we only care to verify
 * interactions with); the outbox table is real Postgres via Testcontainers
 * (a managed, stateful dependency, same reasoning used throughout this
 * codebase for repository tests).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(OutboxRelay::class, OutboxRelayTest.MockRabbitTemplateConfig::class)
// The main application class carries @EnableScheduling, which a slice test picks up too
// (Spring Boot resolves it as the nearest @SpringBootConfiguration). Pushing the real
// background trigger an hour out keeps it from auto-running during the test and racing
// other test methods' fixtures in this same shared Testcontainers-backed context.
@TestPropertySource(properties = ["payment.outbox.relay-interval-ms=3600000"])
@Testcontainers
class OutboxRelayTest {

    @TestConfiguration
    class MockRabbitTemplateConfig {
        @Bean
        fun rabbitTemplate(): RabbitTemplate = mockk(relaxed = true)
    }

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
    private lateinit var jpaRepository: OutboxMessageJpaRepository

    @Autowired
    private lateinit var springManagedRelay: OutboxRelay

    @Autowired
    private lateinit var springManagedRabbitTemplate: RabbitTemplate

    private val fixedNow = Instant.parse("2026-01-01T00:00:00Z")

    private fun pendingMessage(): OutboxMessageEntity {
        val aggregateId = "pay_${UUID.randomUUID()}"
        val entity = OutboxMessageEntity.fromDomain(
            OutboxMessage(
                aggregateType = "Payment",
                aggregateId = aggregateId,
                eventType = "PaymentAuthorized",
                payload = """{"paymentId":"$aggregateId"}""",
                occurredAt = fixedNow,
            ),
        )
        return jpaRepository.save(entity)
    }

    @Test
    fun `publishes an unpublished message and marks it published`() {
        val saved = pendingMessage()
        val rabbitTemplate = mockk<RabbitTemplate>(relaxed = true)
        val relay = OutboxRelay(jpaRepository, rabbitTemplate, "payment.events") { fixedNow }

        relay.relayUnpublishedMessages()

        verify(exactly = 1) { rabbitTemplate.convertAndSend("payment.events", saved.eventType, saved.payload) }
        val reloaded = jpaRepository.findById(requireNotNull(saved.id)).orElseThrow()
        assertThat(reloaded.publishedAt).isEqualTo(fixedNow)
    }

    @Test
    fun `never republishes a message that is already marked published`() {
        val saved = pendingMessage()
        val rabbitTemplate = mockk<RabbitTemplate>(relaxed = true)
        val relay = OutboxRelay(jpaRepository, rabbitTemplate, "payment.events") { fixedNow }
        relay.relayUnpublishedMessages()

        relay.relayUnpublishedMessages()

        verify(exactly = 1) { rabbitTemplate.convertAndSend("payment.events", saved.eventType, saved.payload) }
    }

    @Test
    fun `leaves a message unpublished when the broker send fails, so a later run retries it`() {
        val saved = pendingMessage()
        val rabbitTemplate = mockk<RabbitTemplate>()
        every { rabbitTemplate.convertAndSend(any<String>(), any<String>(), any<String>()) } throws AmqpException("broker unreachable")
        val relay = OutboxRelay(jpaRepository, rabbitTemplate, "payment.events") { fixedNow }

        relay.relayUnpublishedMessages()

        val reloaded = jpaRepository.findById(requireNotNull(saved.id)).orElseThrow()
        assertThat(reloaded.publishedAt).isNull()
        assertThat(jpaRepository.findByPublishedAtIsNullOrderById().map { it.id }).contains(saved.id)
    }

    @Test
    fun `publishes multiple unpublished messages in a single run`() {
        val first = pendingMessage()
        val second = pendingMessage()
        val rabbitTemplate = mockk<RabbitTemplate>(relaxed = true)
        val relay = OutboxRelay(jpaRepository, rabbitTemplate, "payment.events") { fixedNow }

        relay.relayUnpublishedMessages()

        verify(exactly = 1) { rabbitTemplate.convertAndSend("payment.events", first.eventType, first.payload) }
        verify(exactly = 1) { rabbitTemplate.convertAndSend("payment.events", second.eventType, second.payload) }
    }

    @Test
    fun `marks the successfully-sent message published even when a later message in the same batch fails to send`() {
        val succeeds = pendingMessage()
        val fails = pendingMessage()
        val rabbitTemplate = mockk<RabbitTemplate>()
        every { rabbitTemplate.convertAndSend("payment.events", succeeds.eventType, succeeds.payload) } just Runs
        every { rabbitTemplate.convertAndSend("payment.events", fails.eventType, fails.payload) } throws AmqpException("broker unreachable")
        val relay = OutboxRelay(jpaRepository, rabbitTemplate, "payment.events") { fixedNow }

        relay.relayUnpublishedMessages()

        assertThat(jpaRepository.findById(requireNotNull(succeeds.id)).orElseThrow().publishedAt).isEqualTo(fixedNow)
        assertThat(jpaRepository.findById(requireNotNull(fails.id)).orElseThrow().publishedAt).isNull()
    }

    @Test
    fun `is a Spring-managed bean whose scheduled method actually runs behind a transactional proxy`() {
        assertThat(AopUtils.isAopProxy(springManagedRelay)).isTrue()

        val saved = pendingMessage()
        springManagedRelay.relayUnpublishedMessages()

        verify(exactly = 1) {
            springManagedRabbitTemplate.convertAndSend("payment.events", saved.eventType, saved.payload)
        }
        val reloaded = jpaRepository.findById(requireNotNull(saved.id)).orElseThrow()
        assertThat(reloaded.publishedAt).isNotNull()
    }
}
