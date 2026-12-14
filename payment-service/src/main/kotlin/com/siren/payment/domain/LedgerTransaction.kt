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
    val type: LedgerTransactionType,
    val entries: List<LedgerEntry>,
    val recordedAt: Instant,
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
        fun forCapture(paymentId: PaymentId, amount: Money, platformFee: Money, recordedAt: Instant): LedgerTransaction {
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

            return LedgerTransaction(paymentId = paymentId, type = LedgerTransactionType.CAPTURE, entries = entries, recordedAt = recordedAt)
        }

        /** Exactly reverses [capture]'s entries; flipping every direction keeps the result balanced for free. */
        fun forRefund(capture: LedgerTransaction, recordedAt: Instant): LedgerTransaction {
            require(capture.type == LedgerTransactionType.CAPTURE) {
                "a refund must reverse a CAPTURE transaction, not a ${capture.type}"
            }
            return LedgerTransaction(
                paymentId = capture.paymentId,
                type = LedgerTransactionType.REFUND,
                entries = capture.entries.map { it.copy(direction = it.direction.opposite()) },
                recordedAt = recordedAt,
            )
        }
    }
}

private fun EntryDirection.opposite(): EntryDirection = when (this) {
    EntryDirection.DEBIT -> EntryDirection.CREDIT
    EntryDirection.CREDIT -> EntryDirection.DEBIT
}
