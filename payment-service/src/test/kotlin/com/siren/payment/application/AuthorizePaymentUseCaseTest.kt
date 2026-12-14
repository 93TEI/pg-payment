package com.siren.payment.application

import com.siren.payment.domain.Currency
import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.Money
import com.siren.payment.domain.OutboxMessage
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class AuthorizePaymentUseCaseTest {

    private val idempotencyRepository = InMemoryIdempotencyRecordRepository()
    private val idempotencyService = IdempotencyService(idempotencyRepository, IdempotencyGuard())
    private val paymentRepository = InMemoryPaymentRepository()
    private val outboxRepository = InMemoryOutboxRepository()
    private val transactionRunner = ImmediateTransactionRunner()
    private val codec = FakePaymentAuthorizationOutcomeCodec()
    private val fixedNow = Instant.parse("2026-01-01T00:00:00Z")

    private fun useCase(acquirer: AcquirerGateway, nextId: PaymentId = PaymentId("pay_1")) =
        AuthorizePaymentUseCase(
            idempotencyService,
            paymentRepository,
            outboxRepository,
            transactionRunner,
            acquirer,
            { nextId },
            codec,
            { fixedNow },
        )

    private fun command(clientKey: String = "client-key-1", amount: Money = Money(10_000, Currency.KRW)) =
        AuthorizePaymentCommand(
            merchantId = "merchant-1",
            merchantApiKey = "merchant-api-key-1",
            httpMethod = "POST",
            endpoint = "/v1/payments",
            clientIdempotencyKey = clientKey,
            amount = amount,
            requestFingerprint = "fingerprint-for-$clientKey-${amount.minorUnits}",
        )

    @Test
    fun `authorizes and persists a payment when the acquirer approves`() {
        val result = useCase(ApprovingAcquirer()).handle(command())

        assertThat(result).isEqualTo(
            AuthorizePaymentResult.Completed(
                PaymentAuthorizationOutcome.Authorized(PaymentId("pay_1"), PaymentStatus.AUTHORIZED),
            ),
        )
        assertThat(paymentRepository.findById(PaymentId("pay_1"))?.status).isEqualTo(PaymentStatus.AUTHORIZED)
        assertThat(outboxRepository.messages).containsExactly(
            OutboxMessage(
                aggregateType = "Payment",
                aggregateId = "pay_1",
                eventType = "PaymentAuthorized",
                payload = codec.serialize(PaymentAuthorizationOutcome.Authorized(PaymentId("pay_1"), PaymentStatus.AUTHORIZED)),
                occurredAt = fixedNow,
            ),
        )
    }

    @Test
    fun `fails and persists a payment when the acquirer declines`() {
        val result = useCase(DecliningAcquirer("insufficient funds")).handle(command())

        assertThat(result).isEqualTo(
            AuthorizePaymentResult.Completed(
                PaymentAuthorizationOutcome.Declined(PaymentId("pay_1"), "insufficient funds"),
            ),
        )
        assertThat(paymentRepository.findById(PaymentId("pay_1"))?.status).isEqualTo(PaymentStatus.FAILED)
        assertThat(outboxRepository.messages).containsExactly(
            OutboxMessage(
                aggregateType = "Payment",
                aggregateId = "pay_1",
                eventType = "PaymentDeclined",
                payload = codec.serialize(PaymentAuthorizationOutcome.Declined(PaymentId("pay_1"), "insufficient funds")),
                occurredAt = fixedNow,
            ),
        )
    }

    @Test
    fun `replays the stored outcome instead of calling the acquirer again for a repeated request`() {
        val acquirer = CountingAcquirer(ApprovingAcquirer())
        val useCaseUnderTest = useCase(acquirer)
        useCaseUnderTest.handle(command())

        val secondResult = useCaseUnderTest.handle(command())

        assertThat(secondResult).isEqualTo(
            AuthorizePaymentResult.Completed(
                PaymentAuthorizationOutcome.Authorized(PaymentId("pay_1"), PaymentStatus.AUTHORIZED),
            ),
        )
        assertThat(acquirer.callCount).isEqualTo(1)
        assertThat(outboxRepository.messages).hasSize(1)
    }

    @Test
    fun `rejects a concurrent duplicate while the first attempt is still being processed`() {
        val pendingCommand = command()
        val key = IdempotencyKey(
            pendingCommand.merchantApiKey,
            pendingCommand.httpMethod,
            pendingCommand.endpoint,
            pendingCommand.clientIdempotencyKey,
        )
        idempotencyRepository.insertIfAbsent(key, pendingCommand.requestFingerprint)

        val result = useCase(ApprovingAcquirer()).handle(pendingCommand)

        assertThat(result).isEqualTo(AuthorizePaymentResult.DuplicateInProgress)
        assertThat(paymentRepository.findById(PaymentId("pay_1"))).isNull()
    }

    @Test
    fun `rejects reuse of the same idempotency key with a different request payload`() {
        val useCaseUnderTest = useCase(ApprovingAcquirer())
        useCaseUnderTest.handle(command(amount = Money(10_000, Currency.KRW)))

        val result = useCaseUnderTest.handle(command(amount = Money(20_000, Currency.KRW)))

        assertThat(result).isEqualTo(AuthorizePaymentResult.PayloadMismatch)
        assertThat(paymentRepository.findById(PaymentId("pay_1"))?.amount).isEqualTo(Money(10_000, Currency.KRW))
    }

    @Test
    fun `propagates the failure and leaves the idempotency record stuck in progress when the payment-plus-outbox transaction fails`() {
        val useCaseUnderTest = AuthorizePaymentUseCase(
            idempotencyService,
            paymentRepository,
            outboxRepository,
            FailingTransactionRunner(),
            ApprovingAcquirer(),
            { PaymentId("pay_1") },
            codec,
            { fixedNow },
        )

        assertThatThrownBy { useCaseUnderTest.handle(command()) }.isInstanceOf(IllegalStateException::class.java)

        // The REQUESTED save happened before the failing transaction and is unaffected by it;
        // the final AUTHORIZED save was inside that transaction and never took effect.
        assertThat(paymentRepository.findById(PaymentId("pay_1"))?.status).isEqualTo(PaymentStatus.REQUESTED)
        assertThat(outboxRepository.messages).isEmpty()

        // Pins the documented gap: a retry can never recover the real outcome once this happens.
        val retryResult = useCaseUnderTest.handle(command())
        assertThat(retryResult).isEqualTo(AuthorizePaymentResult.DuplicateInProgress)
    }

    @Test
    fun `replays a stored decline without calling the acquirer again for a repeated request`() {
        val acquirer = CountingAcquirer(DecliningAcquirer("insufficient funds"))
        val useCaseUnderTest = useCase(acquirer)
        useCaseUnderTest.handle(command())

        val secondResult = useCaseUnderTest.handle(command())

        assertThat(secondResult).isEqualTo(
            AuthorizePaymentResult.Completed(
                PaymentAuthorizationOutcome.Declined(PaymentId("pay_1"), "insufficient funds"),
            ),
        )
        assertThat(acquirer.callCount).isEqualTo(1)
    }
}

private class ApprovingAcquirer : AcquirerGateway {
    override fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision =
        AcquirerDecision.Approved(acquirerTransactionId = "acq_${paymentId.value}")
}

private class DecliningAcquirer(private val reason: String) : AcquirerGateway {
    override fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision =
        AcquirerDecision.Declined(reason)
}

private class CountingAcquirer(private val delegate: AcquirerGateway) : AcquirerGateway {
    var callCount = 0
        private set

    override fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision {
        callCount += 1
        return delegate.authorize(paymentId, amount)
    }
}

private class InMemoryPaymentRepository : PaymentRepository {
    private val store = mutableMapOf<PaymentId, Payment>()

    override fun save(payment: Payment) {
        store[payment.id] = payment
    }

    override fun findById(id: PaymentId): Payment? = store[id]
}

private class InMemoryOutboxRepository : OutboxRepository {
    val messages = mutableListOf<OutboxMessage>()

    override fun save(message: OutboxMessage) {
        messages.add(message)
    }
}

/** No real transaction needed for an in-memory test; just runs the action. */
private class ImmediateTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T = action()
}

/** Simulates a transaction that fails without applying any of the action's writes — a real rollback's effect. */
private class FailingTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T {
        throw IllegalStateException("simulated transaction failure")
    }
}

/**
 * A reversible in-memory encoding, not real JSON, because the use case only
 * needs *some* round-trippable string — the real Jackson-based codec is a
 * separate, separately-tested infrastructure adapter.
 */
private class FakePaymentAuthorizationOutcomeCodec : PaymentAuthorizationOutcomeCodec {
    override fun serialize(outcome: PaymentAuthorizationOutcome): String = when (outcome) {
        is PaymentAuthorizationOutcome.Authorized -> "AUTHORIZED|${outcome.paymentId.value}|${outcome.status}"
        is PaymentAuthorizationOutcome.Declined -> "DECLINED|${outcome.paymentId.value}|${outcome.reason}"
    }

    override fun deserialize(encoded: String): PaymentAuthorizationOutcome {
        val parts = encoded.split("|")
        return when (parts[0]) {
            "AUTHORIZED" -> PaymentAuthorizationOutcome.Authorized(PaymentId(parts[1]), PaymentStatus.valueOf(parts[2]))
            "DECLINED" -> PaymentAuthorizationOutcome.Declined(PaymentId(parts[1]), parts[2])
            else -> error("unknown encoded outcome: $encoded")
        }
    }
}

private class InMemoryIdempotencyRecordRepository : IdempotencyRecordRepository {
    private val store = mutableMapOf<IdempotencyKey, com.siren.payment.domain.IdempotencyRecord>()

    override fun insertIfAbsent(key: IdempotencyKey, requestFingerprint: String): com.siren.payment.domain.IdempotencyRecord? {
        store[key]?.let { return it }
        store[key] = com.siren.payment.domain.IdempotencyRecord(
            key = key,
            requestFingerprint = requestFingerprint,
            status = com.siren.payment.domain.IdempotencyStatus.IN_PROGRESS,
            responseBody = null,
            createdAt = java.time.Instant.now(),
        )
        return null
    }

    override fun markCompleted(key: IdempotencyKey, responseBody: String) {
        val existing = store[key] ?: error("cannot complete a reservation that was never made for $key")
        store[key] = existing.copy(status = com.siren.payment.domain.IdempotencyStatus.COMPLETED, responseBody = responseBody)
    }
}
