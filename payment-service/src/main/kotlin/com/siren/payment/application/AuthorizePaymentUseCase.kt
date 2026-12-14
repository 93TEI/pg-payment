package com.siren.payment.application

import com.siren.payment.domain.IdempotencyKey
import com.siren.payment.domain.OutboxMessage
import com.siren.payment.domain.Payment
import com.siren.payment.domain.PaymentId
import java.time.Instant

/**
 * Orchestrates a payment authorization request: reserves the idempotency
 * key, and only on a brand-new request does it create a [Payment], ask the
 * [AcquirerGateway] to authorize it, and persist the outcome. A repeated
 * request with the same key replays the stored outcome instead of calling
 * the acquirer (and therefore the card network) a second time — the actual
 * fix for the double-charge risk this whole idempotency chain exists for.
 *
 * The final payment state (AUTHORIZED/FAILED) and the [OutboxMessage]
 * announcing it are written together via [transactionRunner], so a crash
 * can never leave one without the other — the Transactional Outbox pattern.
 * A separate relay process (not part of this use case) later reads
 * unpublished messages and delivers them to the broker.
 *
 * Known gap, accepted for this iteration: there is still no crash-
 * consistency story between "payment+outbox transaction committed" and
 * "idempotency record marked COMPLETED" — those remain two separate
 * transactions. If the process dies in between, the payment (and its
 * outbox message) are durably recorded while the idempotency record stays
 * IN_PROGRESS forever, so every retry returns
 * [AuthorizePaymentResult.DuplicateInProgress] with no way to recover the
 * real outcome. Fixing this needs a reconciliation sweep (e.g. an
 * IN_PROGRESS TTL plus a job that re-derives the outcome from the
 * [Payment]'s persisted status) — not built yet.
 */
class AuthorizePaymentUseCase(
    private val idempotencyService: IdempotencyService,
    private val paymentRepository: PaymentRepository,
    private val outboxRepository: OutboxRepository,
    private val transactionRunner: TransactionRunner,
    private val acquirerGateway: AcquirerGateway,
    private val nextPaymentId: () -> PaymentId,
    private val outcomeCodec: PaymentAuthorizationOutcomeCodec,
    private val now: () -> Instant = Instant::now,
) {

    fun handle(command: AuthorizePaymentCommand): AuthorizePaymentResult {
        val idempotencyKey = IdempotencyKey(
            merchantApiKey = command.merchantApiKey,
            httpMethod = command.httpMethod,
            endpoint = command.endpoint,
            clientKey = command.clientIdempotencyKey,
        )

        return when (val decision = idempotencyService.reserve(idempotencyKey, command.requestFingerprint)) {
            IdempotencyDecision.Proceed -> authorizeNewPayment(command, idempotencyKey)
            is IdempotencyDecision.ReplayCompleted ->
                AuthorizePaymentResult.Completed(outcomeCodec.deserialize(decision.responseBody))
            IdempotencyDecision.ConflictInProgress -> AuthorizePaymentResult.DuplicateInProgress
            IdempotencyDecision.ConflictPayloadMismatch -> AuthorizePaymentResult.PayloadMismatch
        }
    }

    private fun authorizeNewPayment(command: AuthorizePaymentCommand, idempotencyKey: IdempotencyKey): AuthorizePaymentResult {
        val requested = Payment.request(nextPaymentId(), command.merchantId, command.amount)
        paymentRepository.save(requested)

        val outcome = when (val decision = acquirerGateway.authorize(requested.id, requested.amount)) {
            is AcquirerDecision.Approved -> {
                val authorized = requested.authorize()
                val outcome = PaymentAuthorizationOutcome.Authorized(authorized.id, authorized.status)
                persistWithOutboxMessage(authorized, "PaymentAuthorized", outcome)
                outcome
            }
            is AcquirerDecision.Declined -> {
                val failed = requested.fail()
                val outcome = PaymentAuthorizationOutcome.Declined(failed.id, decision.reason)
                persistWithOutboxMessage(failed, "PaymentDeclined", outcome)
                outcome
            }
        }

        idempotencyService.complete(idempotencyKey, outcomeCodec.serialize(outcome))
        return AuthorizePaymentResult.Completed(outcome)
    }

    private fun persistWithOutboxMessage(payment: Payment, eventType: String, outcome: PaymentAuthorizationOutcome) {
        val message = OutboxMessage(
            aggregateType = "Payment",
            aggregateId = payment.id.value,
            eventType = eventType,
            payload = outcomeCodec.serialize(outcome),
            occurredAt = now(),
        )
        transactionRunner.runInNewTransaction {
            paymentRepository.save(payment)
            outboxRepository.save(message)
        }
    }
}
