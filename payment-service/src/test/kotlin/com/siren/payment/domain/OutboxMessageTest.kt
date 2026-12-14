package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class OutboxMessageTest {

    private val now = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun `builds a message with all fields intact`() {
        val message = OutboxMessage(
            aggregateType = "Payment",
            aggregateId = "pay_1",
            eventType = "PaymentAuthorized",
            payload = """{"paymentId":"pay_1"}""",
            occurredAt = now,
        )

        assertThat(message.aggregateType).isEqualTo("Payment")
        assertThat(message.aggregateId).isEqualTo("pay_1")
        assertThat(message.eventType).isEqualTo("PaymentAuthorized")
        assertThat(message.payload).isEqualTo("""{"paymentId":"pay_1"}""")
        assertThat(message.occurredAt).isEqualTo(now)
    }

    @Test
    fun `refuses a blank aggregate type`() {
        assertThatThrownBy {
            OutboxMessage(aggregateType = " ", aggregateId = "pay_1", eventType = "PaymentAuthorized", payload = "{}", occurredAt = now)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a blank aggregate id`() {
        assertThatThrownBy {
            OutboxMessage(aggregateType = "Payment", aggregateId = " ", eventType = "PaymentAuthorized", payload = "{}", occurredAt = now)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a blank event type`() {
        assertThatThrownBy {
            OutboxMessage(aggregateType = "Payment", aggregateId = "pay_1", eventType = " ", payload = "{}", occurredAt = now)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a blank payload`() {
        assertThatThrownBy {
            OutboxMessage(aggregateType = "Payment", aggregateId = "pay_1", eventType = "PaymentAuthorized", payload = " ", occurredAt = now)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }
}
