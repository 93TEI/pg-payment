package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class LedgerTransactionTest {

    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val paymentId = PaymentId("pay_1")

    @Test
    fun `refuses an empty set of entries`() {
        assertThatThrownBy { LedgerTransaction(paymentId, LedgerTransactionType.CAPTURE, emptyList(), now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses entries whose debits and credits do not balance`() {
        val entries = listOf(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(9_000, Currency.KRW)),
        )

        assertThatThrownBy { LedgerTransaction(paymentId, LedgerTransactionType.CAPTURE, entries, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses entries that mix currencies`() {
        val entries = listOf(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(10_000, Currency.USD)),
        )

        assertThatThrownBy { LedgerTransaction(paymentId, LedgerTransactionType.CAPTURE, entries, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `accepts entries whose debits and credits balance across more than two entries`() {
        val entries = listOf(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(9_700, Currency.KRW)),
            LedgerEntry(LedgerAccount.PLATFORM_REVENUE, EntryDirection.CREDIT, Money(300, Currency.KRW)),
        )

        val transaction = LedgerTransaction(paymentId, LedgerTransactionType.CAPTURE, entries, now)

        assertThat(transaction.entries).isEqualTo(entries)
    }

    @Test
    fun `splits a captured payment into merchant payable net of a platform fee`() {
        val transaction = LedgerTransaction.forCapture(
            paymentId = paymentId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )

        assertThat(transaction.entries).containsExactlyInAnyOrder(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(9_700, Currency.KRW)),
            LedgerEntry(LedgerAccount.PLATFORM_REVENUE, EntryDirection.CREDIT, Money(300, Currency.KRW)),
        )
    }

    @Test
    fun `omits the merchant payable entry when the platform fee equals the entire captured amount`() {
        val transaction = LedgerTransaction.forCapture(
            paymentId = paymentId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(10_000, Currency.KRW),
            recordedAt = now,
        )

        assertThat(transaction.entries).containsExactlyInAnyOrder(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.PLATFORM_REVENUE, EntryDirection.CREDIT, Money(10_000, Currency.KRW)),
        )
    }

    @Test
    fun `omits the platform revenue entry when there is no fee`() {
        val transaction = LedgerTransaction.forCapture(
            paymentId = paymentId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money.zero(Currency.KRW),
            recordedAt = now,
        )

        assertThat(transaction.entries).containsExactlyInAnyOrder(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(10_000, Currency.KRW)),
        )
    }

    @Test
    fun `refuses a platform fee in a different currency than the captured amount`() {
        assertThatThrownBy {
            LedgerTransaction.forCapture(
                paymentId = paymentId,
                amount = Money(10_000, Currency.KRW),
                platformFee = Money(1, Currency.USD),
                recordedAt = now,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a ledger entry carrying a zero amount`() {
        assertThatThrownBy {
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money.zero(Currency.KRW))
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a platform fee larger than the captured amount`() {
        assertThatThrownBy {
            LedgerTransaction.forCapture(
                paymentId = paymentId,
                amount = Money(10_000, Currency.KRW),
                platformFee = Money(10_001, Currency.KRW),
                recordedAt = now,
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `reverses a capture's entries exactly for a full refund`() {
        val capture = LedgerTransaction.forCapture(
            paymentId = paymentId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )

        val refund = LedgerTransaction.forRefund(capture, recordedAt = now)

        assertThat(refund.type).isEqualTo(LedgerTransactionType.REFUND)
        assertThat(refund.entries).containsExactlyInAnyOrder(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.CREDIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.DEBIT, Money(9_700, Currency.KRW)),
            LedgerEntry(LedgerAccount.PLATFORM_REVENUE, EntryDirection.DEBIT, Money(300, Currency.KRW)),
        )
    }

    @Test
    fun `tags a capture transaction with the CAPTURE type`() {
        val capture = LedgerTransaction.forCapture(
            paymentId = paymentId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )

        assertThat(capture.type).isEqualTo(LedgerTransactionType.CAPTURE)
    }

    @Test
    fun `refuses to build a refund from a transaction that is not itself a capture`() {
        val capture = LedgerTransaction.forCapture(
            paymentId = paymentId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )
        val refund = LedgerTransaction.forRefund(capture, recordedAt = now)

        assertThatThrownBy { LedgerTransaction.forRefund(refund, recordedAt = now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
