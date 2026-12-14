package com.siren.payment.infrastructure.payment

import com.fasterxml.jackson.databind.ObjectMapper
import com.siren.payment.application.PaymentAuthorizationOutcome
import com.siren.payment.application.PaymentAuthorizationOutcomeCodec
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import org.springframework.stereotype.Component

@Component
class JacksonPaymentAuthorizationOutcomeCodec(
    private val objectMapper: ObjectMapper,
) : PaymentAuthorizationOutcomeCodec {

    override fun serialize(outcome: PaymentAuthorizationOutcome): String =
        objectMapper.writeValueAsString(toDto(outcome))

    override fun deserialize(encoded: String): PaymentAuthorizationOutcome =
        toDomain(objectMapper.readValue(encoded, OutcomeDto::class.java))

    private fun toDto(outcome: PaymentAuthorizationOutcome): OutcomeDto = when (outcome) {
        is PaymentAuthorizationOutcome.Authorized ->
            OutcomeDto(kind = "AUTHORIZED", paymentId = outcome.paymentId.value, status = outcome.status.name, reason = null)
        is PaymentAuthorizationOutcome.Declined ->
            OutcomeDto(kind = "DECLINED", paymentId = outcome.paymentId.value, status = null, reason = outcome.reason)
    }

    private fun toDomain(dto: OutcomeDto): PaymentAuthorizationOutcome = when (dto.kind) {
        "AUTHORIZED" -> PaymentAuthorizationOutcome.Authorized(
            PaymentId(dto.paymentId),
            PaymentStatus.valueOf(requireNotNull(dto.status) { "AUTHORIZED outcome missing status" }),
        )
        "DECLINED" -> PaymentAuthorizationOutcome.Declined(
            PaymentId(dto.paymentId),
            requireNotNull(dto.reason) { "DECLINED outcome missing reason" },
        )
        else -> error("unknown outcome kind: ${dto.kind}")
    }

    private data class OutcomeDto(
        val kind: String,
        val paymentId: String,
        val status: String?,
        val reason: String?,
    )
}
