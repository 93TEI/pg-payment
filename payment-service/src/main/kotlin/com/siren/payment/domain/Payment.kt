package com.siren.payment.domain

import com.siren.payment.domain.PaymentStatus.AUTHORIZED
import com.siren.payment.domain.PaymentStatus.CANCELLED
import com.siren.payment.domain.PaymentStatus.CAPTURED
import com.siren.payment.domain.PaymentStatus.FAILED
import com.siren.payment.domain.PaymentStatus.REQUESTED

/**
 * The payment lifecycle state machine. This is the single place that decides
 * which status transitions are legal — every transition method below
 * (authorize/fail/capture/cancel) funnels through [transitionTo], so a rule
 * can never drift between two call sites.
 *
 * Deliberately NOT a `data class`: Kotlin's generated `copy()` stays public
 * even on a class with a private constructor (KT-11914), which would let
 * callers construct an invalid status transition directly. A plain class
 * with hand-written `equals`/`hashCode` closes that hole.
 */
class Payment private constructor(
    val id: PaymentId,
    val merchantId: String,
    val amount: Money,
    val status: PaymentStatus,
) {

    fun authorize(): Payment = transitionTo(AUTHORIZED)

    fun fail(): Payment = transitionTo(FAILED)

    fun capture(): Payment = transitionTo(CAPTURED)

    fun cancel(): Payment = transitionTo(CANCELLED)

    private fun transitionTo(next: PaymentStatus): Payment {
        val allowed = ALLOWED_TRANSITIONS.getValue(status)
        require(next in allowed) {
            "cannot transition payment ${id.value} from $status to $next"
        }
        return Payment(id, merchantId, amount, next)
    }

    override fun equals(other: Any?): Boolean =
        other is Payment &&
            id == other.id &&
            merchantId == other.merchantId &&
            amount == other.amount &&
            status == other.status

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + merchantId.hashCode()
        result = 31 * result + amount.hashCode()
        result = 31 * result + status.hashCode()
        return result
    }

    companion object {
        private val ALLOWED_TRANSITIONS: Map<PaymentStatus, Set<PaymentStatus>> = mapOf(
            REQUESTED to setOf(AUTHORIZED, FAILED),
            AUTHORIZED to setOf(CAPTURED, CANCELLED),
            CAPTURED to setOf(CANCELLED),
            CANCELLED to emptySet(),
            FAILED to emptySet(),
        )

        fun request(id: PaymentId, merchantId: String, amount: Money): Payment =
            Payment(id, merchantId, amount, REQUESTED)

        /**
         * Rehydrates a [Payment] directly into any status, bypassing
         * [ALLOWED_TRANSITIONS]. For infrastructure repositories loading
         * already-valid, previously-persisted state only — never for
         * performing a new business transition.
         *
         * `internal` keeps this out of other Gradle modules (main-server,
         * llm-service), but Kotlin's `internal` is module-scoped, not
         * package-scoped: any class inside payment-service, not only the
         * repository adapter, can technically call this. Treat "repository
         * rehydration only" as a code-review convention within this module,
         * not a compiler-enforced guarantee.
         */
        internal fun reconstitute(id: PaymentId, merchantId: String, amount: Money, status: PaymentStatus): Payment =
            Payment(id, merchantId, amount, status)
    }
}
