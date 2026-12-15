package com.siren.payment.domain

import java.time.Instant

enum class LedgerAccount { CUSTOMER_RECEIVABLE, MERCHANT_PAYABLE, PLATFORM_REVENUE }

enum class EntryDirection { DEBIT, CREDIT }

/** Distinguishes a payment's capture transaction from its (at most one) refund, for lookup. */
enum class LedgerTransactionType { CAPTURE, REFUND }

data class LedgerEntry(
    val account: LedgerAccount,
    val direction: EntryDirection,
    val amount: Money,
) {
    init {
        require(amount.minorUnits > 0) { "a ledger entry must move a non-zero amount" }
    }
}

/**
 * A balanced double-entry record of one real money movement. Real funds
 * move at capture (and at a refund reversing it) — never at authorization,
 * which is only a hold — so this is created from [forCapture]/[forRefund],
 * not from every [Payment] status transition.
 *
 * The one rule a ledger exists to enforce — debits equal credits, in one
 * currency — lives only in `init`, so it holds regardless of which factory
 * (or a future one) builds the entries.
 */
data class LedgerTransaction(
    val paymentId: PaymentId,
    val merchantId: String,
    val type: LedgerTransactionType,
    val entries: List<LedgerEntry>,
    val recordedAt: Instant,
    val settledAt: Instant? = null,
) {
    init {
        require(entries.isNotEmpty()) { "a ledger transaction must have at least one entry" }

        val currencies = entries.map { it.amount.currency }.toSet()
        require(currencies.size == 1) {
            "a ledger transaction's entries must share one currency, found: $currencies"
        }
        val currency = currencies.first()

        val debitTotal = entries.filter { it.direction == EntryDirection.DEBIT }
            .fold(Money.zero(currency)) { total, entry -> total + entry.amount }
        val creditTotal = entries.filter { it.direction == EntryDirection.CREDIT }
            .fold(Money.zero(currency)) { total, entry -> total + entry.amount }
        require(debitTotal == creditTotal) {
            "a ledger transaction must balance: debits=$debitTotal credits=$creditTotal"
        }
    }

    companion object {
        /**
         * The merchant receives the captured amount net of [platformFee]; the
         * platform keeps the fee. `amount - platformFee` alone (via
         * [Money.minus]) rejects both a currency mismatch and a fee larger
         * than the amount — those invariants live only in [Money], not
         * duplicated here. A zero merchant share (100% fee) or a zero fee
         * (no fee) is valid; the corresponding entry is simply omitted,
         * since [LedgerEntry] refuses to represent a no-op, zero-amount
         * movement.
         */
        fun forCapture(paymentId: PaymentId, merchantId: String, amount: Money, platformFee: Money, recordedAt: Instant): LedgerTransaction {
            val merchantShare = amount - platformFee

            val entries = buildList {
                add(LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, amount))
                if (merchantShare.minorUnits > 0) {
                    add(LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, merchantShare))
                }
                if (platformFee.minorUnits > 0) {
                    add(LedgerEntry(LedgerAccount.PLATFORM_REVENUE, EntryDirection.CREDIT, platformFee))
                }
            }

            return LedgerTransaction(paymentId = paymentId, merchantId = merchantId, type = LedgerTransactionType.CAPTURE, entries = entries, recordedAt = recordedAt)
        }

        /** Exactly reverses [capture]'s entries; flipping every direction keeps the result balanced for free. */
        fun forRefund(capture: LedgerTransaction, recordedAt: Instant): LedgerTransaction {
            require(capture.type == LedgerTransactionType.CAPTURE) {
                "a refund must reverse a CAPTURE transaction, not a ${capture.type}"
            }
            return LedgerTransaction(
                paymentId = capture.paymentId,
                merchantId = capture.merchantId,
                type = LedgerTransactionType.REFUND,
                entries = capture.entries.map { it.copy(direction = it.direction.opposite()) },
                recordedAt = recordedAt,
            )
        }

        /**
         * The net amount still owed to a merchant across [transactions]: the sum of every
         * MERCHANT_PAYABLE CREDIT (from captures) minus every MERCHANT_PAYABLE DEBIT (from
         * refunds reversing an earlier capture). The one place a settlement run computes this,
         * so a merchant's payout total can never be calculated two different ways.
         *
         * A transaction with no MERCHANT_PAYABLE entry at all (e.g. a 100%-fee capture)
         * contributes zero, same as if it were excluded entirely — callers do not need to
         * filter for that case themselves.
         *
         * [Money] can never be negative, so a net that turns out negative — a merchant
         * refunded, in a later settlement period, more than they had still pending (the
         * original capture having already been settled and paid out) — cannot be returned
         * as a `Money`. [NetMerchantPayable.Overpaid] carries that case explicitly instead
         * of letting [Money]'s own invariant throw: the caller decides what "the merchant
         * owes the platform back" means (here, leaving the debt unsettled so it nets
         * against the merchant's next capture), not this function.
         */
        fun netMerchantPayable(transactions: List<LedgerTransaction>): NetMerchantPayable {
            require(transactions.isNotEmpty()) { "netMerchantPayable requires at least one transaction" }

            val currencies = transactions.flatMap { it.entries }.map { it.amount.currency }.toSet()
            require(currencies.size == 1) {
                "settling a merchant requires every transaction to share one currency, found: $currencies"
            }
            val currency = currencies.first()

            val merchantPayableEntries = transactions.flatMap { it.entries }
                .filter { it.account == LedgerAccount.MERCHANT_PAYABLE }

            val creditTotal = merchantPayableEntries.filter { it.direction == EntryDirection.CREDIT }
                .sumOf { it.amount.minorUnits }
            val debitTotal = merchantPayableEntries.filter { it.direction == EntryDirection.DEBIT }
                .sumOf { it.amount.minorUnits }

            val net = creditTotal - debitTotal
            return when {
                net > 0 -> NetMerchantPayable.Payable(Money(net, currency))
                net == 0L -> NetMerchantPayable.Settled
                else -> NetMerchantPayable.Overpaid(Money(-net, currency))
            }
        }
    }
}

/** The three possible outcomes of [LedgerTransaction.netMerchantPayable]. */
sealed interface NetMerchantPayable {
    /** There is a positive balance still owed to the merchant. */
    data class Payable(val amount: Money) : NetMerchantPayable

    /** Credits and debits cancel out exactly — nothing owed either way. */
    data object Settled : NetMerchantPayable

    /** The merchant was refunded more than they had pending; they owe the platform [owed] back. */
    data class Overpaid(val owed: Money) : NetMerchantPayable
}

private fun EntryDirection.opposite(): EntryDirection = when (this) {
    EntryDirection.DEBIT -> EntryDirection.CREDIT
    EntryDirection.CREDIT -> EntryDirection.DEBIT
}
