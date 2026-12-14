package com.siren.payment.domain

/**
 * An amount in a currency's smallest unit (e.g. won for KRW, cents for USD),
 * never a floating-point decimal, to avoid rounding drift in money math.
 * This is the only place payment amounts are validated and combined —
 * every arithmetic path (authorize, capture, refund, ledger entries) must
 * go through here rather than re-implement these invariants.
 *
 * The invariant lives in `init`, not a factory function, so it cannot be
 * bypassed via Kotlin's generated `copy()`.
 */
data class Money(
    val minorUnits: Long,
    val currency: Currency,
) : Comparable<Money> {

    init {
        require(minorUnits >= 0) { "money amount cannot be negative: $minorUnits" }
    }

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(minorUnits + other.minorUnits, currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(minorUnits - other.minorUnits, currency)
    }

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return minorUnits.compareTo(other.minorUnits)
    }

    private fun requireSameCurrency(other: Money) {
        require(currency == other.currency) {
            "cannot operate on different currencies: $currency vs ${other.currency}"
        }
    }

    companion object {
        fun zero(currency: Currency): Money = Money(0, currency)
    }
}
