package com.siren.payment.presentation

import com.siren.payment.application.AcquirerDecision
import com.siren.payment.application.AcquirerGateway
import com.siren.payment.application.AuthorizePaymentUseCase
import com.siren.payment.application.CancelPaymentUseCase
import com.siren.payment.application.CapturePaymentUseCase
import com.siren.payment.application.DistributedLock
import com.siren.payment.application.IdempotencyGuard
import com.siren.payment.application.IdempotencyRecordRepository
import com.siren.payment.application.IdempotencyService
import com.siren.payment.application.LedgerRepository
import com.siren.payment.application.OutboxRepository
import com.siren.payment.application.PaymentAuthorizationOutcome
import com.siren.payment.application.PaymentAuthorizationOutcomeCodec
import com.siren.payment.application.PaymentRepository
import com.siren.payment.application.TransactionRunner
import com.siren.payment.domain.Currency
import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.IdempotencyRecord
import com.siren.payment.domain.IdempotencyStatus
import com.siren.payment.domain.LedgerTransaction
import com.siren.payment.domain.LedgerTransactionType
import com.siren.payment.domain.Money
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import com.siren.payment.domain.PaymentStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class PaymentControllerTest {

    private val paymentRepository = WebFakePaymentRepository()
    private val ledgerRepository = WebFakeLedgerRepository()
    private val fixedNow = Instant.parse("2026-01-01T00:00:00Z")
    private val idCounter = AtomicInteger(0)

    private fun controller(acquirer: AcquirerGateway = ApprovingAcquirer()) = PaymentController(
        AuthorizePaymentUseCase(
            IdempotencyService(WebFakeIdempotencyRecordRepository(), IdempotencyGuard()),
            paymentRepository,
            WebFakeOutboxRepository(),
            WebFakeTransactionRunner(),
            acquirer,
            { PaymentId("pay_${idCounter.incrementAndGet()}") },
            WebFakeOutcomeCodec(),
        ) { fixedNow },
        CapturePaymentUseCase(
            paymentRepository, ledgerRepository, WebFakeTransactionRunner(), WebFakeDistributedLock(),
            { Money(300, it.currency) },
        ) { fixedNow },
        CancelPaymentUseCase(paymentRepository, ledgerRepository, WebFakeTransactionRunner(), WebFakeDistributedLock()) { fixedNow },
    )

    @Test
    fun `authorizes a payment and returns 200 with the authorized status`() {
        val response = controller().authorize(
            "merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).isEqualTo(PaymentResponse("pay_1", "AUTHORIZED"))
    }

    @Test
    fun `returns 200 with DECLINED when the acquirer declines`() {
        val response = controller(DecliningAcquirer("insufficient funds")).authorize(
            "merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"),
        )

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).isEqualTo(PaymentResponse("pay_1", "DECLINED", "insufficient funds"))
    }

    @Test
    fun `returns 409 when a duplicate request is still in progress`() {
        val idempotencyRepository = WebFakeIdempotencyRecordRepository()
        val key = IdempotencyKey("merchant-api-key-1", "POST", "/v1/payments", "idem-key-1")
        idempotencyRepository.insertIfAbsent(key, fingerprintOf(AuthorizePaymentRequest("merchant-1", 10_000, "KRW")))
        val ctrl = PaymentController(
            AuthorizePaymentUseCase(
                IdempotencyService(idempotencyRepository, IdempotencyGuard()), paymentRepository,
                WebFakeOutboxRepository(), WebFakeTransactionRunner(), ApprovingAcquirer(),
                { PaymentId("pay_1") }, WebFakeOutcomeCodec(),
            ) { fixedNow },
            CapturePaymentUseCase(paymentRepository, ledgerRepository, WebFakeTransactionRunner(), WebFakeDistributedLock(), { Money.zero(it.currency) }) { fixedNow },
            CancelPaymentUseCase(paymentRepository, ledgerRepository, WebFakeTransactionRunner(), WebFakeDistributedLock()) { fixedNow },
        )

        val response = ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))

        assertThat(response.statusCode).isEqualTo(HttpStatus.CONFLICT)
        assertThat((response.body as ErrorResponse).code).isEqualTo("DUPLICATE_IN_PROGRESS")
    }

    @Test
    fun `returns 422 when the same idempotency key is reused with a different payload`() {
        val ctrl = controller()
        ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))

        val response = ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 20_000, "KRW"))

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY)
        assertThat((response.body as ErrorResponse).code).isEqualTo("PAYLOAD_MISMATCH")
    }

    @Test
    fun `handleInvalidRequest maps an IllegalArgumentException to 400 with an INVALID_REQUEST code`() {
        val response = controller().handleInvalidRequest(IllegalArgumentException("No enum constant com.siren.payment.domain.Currency.XXX"))

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body?.code).isEqualTo("INVALID_REQUEST")
        assertThat(response.body?.message).contains("XXX")
    }

    @Test
    fun `computes a fingerprint that fits the idempotency table's VARCHAR(64) column`() {
        val fingerprint = fingerprintOf(AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))

        assertThat(fingerprint).hasSize(64)
    }

    @Test
    fun `captures an authorized payment and returns 200`() {
        val ctrl = controller()
        ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))

        val response = ctrl.capture("pay_1")

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).isEqualTo(PaymentResponse("pay_1", "CAPTURED"))
    }

    @Test
    fun `returns 404 when capturing a payment that does not exist`() {
        val response = controller().capture("missing")

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat((response.body as ErrorResponse).code).isEqualTo("NOT_FOUND")
    }

    @Test
    fun `cancels an authorized payment and returns 200`() {
        val ctrl = controller()
        ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))

        val response = ctrl.cancel("pay_1")

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).isEqualTo(PaymentResponse("pay_1", "CANCELLED"))
    }

    @Test
    fun `returns 200 for AlreadyCancelled rather than erroring on a repeated cancel call`() {
        val ctrl = controller()
        ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))
        ctrl.cancel("pay_1")

        val response = ctrl.cancel("pay_1")

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).isEqualTo(PaymentResponse("pay_1", "CANCELLED"))
    }

    @Test
    fun `returns 409 when cancelling a payment that was declined, not cancellable`() {
        val ctrl = controller(DecliningAcquirer("insufficient funds"))
        ctrl.authorize("merchant-api-key-1", "idem-key-1", AuthorizePaymentRequest("merchant-1", 10_000, "KRW"))

        val response = ctrl.cancel("pay_1")

        assertThat(response.statusCode).isEqualTo(HttpStatus.CONFLICT)
        assertThat((response.body as ErrorResponse).code).isEqualTo("INVALID_STATE")
    }
}

private class ApprovingAcquirer : AcquirerGateway {
    override fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision =
        AcquirerDecision.Approved("acq_${paymentId.value}")
}

private class DecliningAcquirer(private val reason: String) : AcquirerGateway {
    override fun authorize(paymentId: PaymentId, amount: Money): AcquirerDecision = AcquirerDecision.Declined(reason)
}

private class WebFakePaymentRepository : PaymentRepository {
    private val store = mutableMapOf<PaymentId, Payment>()
    override fun save(payment: Payment) { store[payment.id] = payment }
    override fun findById(id: PaymentId): Payment? = store[id]
}

private class WebFakeLedgerRepository : LedgerRepository {
    private val store = mutableListOf<LedgerTransaction>()
    override fun save(transaction: LedgerTransaction) { store.add(transaction) }
    override fun findByPaymentIdAndType(paymentId: PaymentId, type: LedgerTransactionType): LedgerTransaction? =
        store.lastOrNull { it.paymentId == paymentId && it.type == type }

    override fun findUnsettledTransactions(merchantId: String, asOf: Instant): List<LedgerTransaction> =
        store.filter { it.merchantId == merchantId && it.settledAt == null && !it.recordedAt.isAfter(asOf) }

    override fun markSettled(paymentId: PaymentId, type: LedgerTransactionType, settledAt: Instant) {
        val index = store.indexOfLast { it.paymentId == paymentId && it.type == type }
        if (index >= 0) store[index] = store[index].copy(settledAt = settledAt)
    }

    override fun findMerchantIdsWithUnsettledTransactions(asOf: Instant): List<String> =
        store.filter { it.settledAt == null && !it.recordedAt.isAfter(asOf) }.map { it.merchantId }.distinct()
}

private class WebFakeOutboxRepository : OutboxRepository {
    override fun save(message: com.siren.payment.domain.OutboxMessage) {}
}

private class WebFakeTransactionRunner : TransactionRunner {
    override fun <T : Any> runInNewTransaction(action: () -> T): T = action()
}

private class WebFakeDistributedLock : DistributedLock {
    override fun <T> withLock(key: String, waitTime: Duration, leaseTime: Duration, action: () -> T): T = action()
}

private class WebFakeOutcomeCodec : PaymentAuthorizationOutcomeCodec {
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

private class WebFakeIdempotencyRecordRepository : IdempotencyRecordRepository {
    private val store = mutableMapOf<IdempotencyKey, IdempotencyRecord>()

    override fun insertIfAbsent(key: IdempotencyKey, requestFingerprint: String): IdempotencyRecord? {
        store[key]?.let { return it }
        store[key] = IdempotencyRecord(key, requestFingerprint, IdempotencyStatus.IN_PROGRESS, null, Instant.now())
        return null
    }

    override fun markCompleted(key: IdempotencyKey, responseBody: String) {
        val existing = store[key] ?: error("cannot complete a reservation that was never made for $key")
        store[key] = existing.copy(status = IdempotencyStatus.COMPLETED, responseBody = responseBody)
    }
}
