package com.siren.payment.infrastructure.payment

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.siren.payment.application.PaymentAuthorizationOutcome
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class JacksonPaymentAuthorizationOutcomeCodecTest {

    private val codec = JacksonPaymentAuthorizationOutcomeCodec(ObjectMapper().registerKotlinModule())

    @Test
    fun `round-trips an authorized outcome through serialize and deserialize`() {
        val outcome = PaymentAuthorizationOutcome.Authorized(PaymentId("pay_1"), PaymentStatus.AUTHORIZED)

        val roundTripped = codec.deserialize(codec.serialize(outcome))

        assertThat(roundTripped).isEqualTo(outcome)
    }

    @Test
    fun `round-trips a declined outcome through serialize and deserialize`() {
        val outcome = PaymentAuthorizationOutcome.Declined(PaymentId("pay_1"), "insufficient funds")

        val roundTripped = codec.deserialize(codec.serialize(outcome))

        assertThat(roundTripped).isEqualTo(outcome)
    }

    @Test
    fun `refuses to decode a string that is not JSON at all`() {
        assertThatThrownBy { codec.deserialize("not json") }
            .isInstanceOf(JsonProcessingException::class.java)
    }

    @Test
    fun `refuses to decode an AUTHORIZED outcome that is missing its status`() {
        assertThatThrownBy {
            codec.deserialize("""{"kind":"AUTHORIZED","paymentId":"pay_1","status":null,"reason":null}""")
        }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("status")
    }

    @Test
    fun `refuses to decode a DECLINED outcome that is missing its reason`() {
        assertThatThrownBy {
            codec.deserialize("""{"kind":"DECLINED","paymentId":"pay_1","status":null,"reason":null}""")
        }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("reason")
    }

    @Test
    fun `refuses to decode an outcome with an unrecognized kind`() {
        assertThatThrownBy {
            codec.deserialize("""{"kind":"UNKNOWN","paymentId":"pay_1","status":null,"reason":null}""")
        }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("UNKNOWN")
    }
}
