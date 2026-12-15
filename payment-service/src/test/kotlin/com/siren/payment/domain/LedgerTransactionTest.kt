package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class LedgerTransactionTest {

    private val now = Instant.parse("2026-01-01T00:00:00Z")
    private val paymentId = PaymentId("pay_1")
    private val merchantId = "merchant_1"

    @Test
    fun `refuses an empty set of entries`() {
        assertThatThrownBy { LedgerTransaction(paymentId, merchantId, LedgerTransactionType.CAPTURE, emptyList(), now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses entries whose debits and credits do not balance`() {
        val entries = listOf(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(9_000, Currency.KRW)),
        )

        assertThatThrownBy { LedgerTransaction(paymentId, merchantId, LedgerTransactionType.CAPTURE, entries, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses entries that mix currencies`() {
        val entries = listOf(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(10_000, Currency.USD)),
        )

        assertThatThrownBy { LedgerTransaction(paymentId, merchantId, LedgerTransactionType.CAPTURE, entries, now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `accepts entries whose debits and credits balance across more than two entries`() {
        val entries = listOf(
            LedgerEntry(LedgerAccount.CUSTOMER_RECEIVABLE, EntryDirection.DEBIT, Money(10_000, Currency.KRW)),
            LedgerEntry(LedgerAccount.MERCHANT_PAYABLE, EntryDirection.CREDIT, Money(9_700, Currency.KRW)),
            LedgerEntry(LedgerAccount.PLATFORM_REVENUE, EntryDirection.CREDIT, Money(300, Currency.KRW)),
        )

        val transaction = LedgerTransaction(paymentId, merchantId, LedgerTransactionType.CAPTURE, entries, now)

        assertThat(transaction.entries).isEqualTo(entries)
    }

    @Test
    fun `defaults settledAt to null for a newly recorded transaction`() {
        val transaction = LedgerTransaction.forCapture(
            paymentId = paymentId,
            merchantId = merchantId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )

        assertThat(transaction.settledAt).isNull()
    }

    @Test
    fun `splits a captured payment into merchant payable net of a platform fee`() {
        val transaction = LedgerTransaction.forCapture(
            paymentId = paymentId,
            merchantId = merchantId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )

        assertThat(transaction.merchantId).isEqualTo(merchantId)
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
            merchantId = merchantId,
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
            merchantId = merchantId,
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
                merchantId = merchantId,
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
                merchantId = merchantId,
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
            merchantId = merchantId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )

        val refund = LedgerTransaction.forRefund(capture, recordedAt = now)

        assertThat(refund.type).isEqualTo(LedgerTransactionType.REFUND)
        assertThat(refund.merchantId).isEqualTo(merchantId)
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
            merchantId = merchantId,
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
            merchantId = merchantId,
            amount = Money(10_000, Currency.KRW),
            platformFee = Money(300, Currency.KRW),
            recordedAt = now,
        )
        val refund = LedgerTransaction.forRefund(capture, recordedAt = now)

        assertThatThrownBy { LedgerTransaction.forRefund(refund, recordedAt = now) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `netMerchantPayable sums merchant payable credits across multiple captures`() {
        val first = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), now)
        val second = LedgerTransaction.forCapture(PaymentId("pay_2"), merchantId, Money(5_000, Currency.KRW), Money(0, Currency.KRW), now)

        val net = LedgerTransaction.netMerchantPayable(listOf(first, second))

        assertThat(net).isEqualTo(NetMerchantPayable.Payable(Money(14_700, Currency.KRW)))
    }

    @Test
    fun `netMerchantPayable subtracts a refund's debit from its capture's credit`() {
        val capture = LedgerTransaction.forCapture(paymentId, merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), now)
        val refund = LedgerTransaction.forRefund(capture, now)

        val net = LedgerTransaction.netMerchantPayable(listOf(capture, refund))

        assertThat(net).isEqualTo(NetMerchantPayable.Settled)
    }

    @Test
    fun `netMerchantPayable treats a transaction with no merchant payable entry as contributing zero`() {
        val fullFeeCapture = LedgerTransaction.forCapture(paymentId, merchantId, Money(10_000, Currency.KRW), Money(10_000, Currency.KRW), now)

        val net = LedgerTransaction.netMerchantPayable(listOf(fullFeeCapture))

        assertThat(net).isEqualTo(NetMerchantPayable.Settled)
    }

    @Test
    fun `netMerchantPayable reports Overpaid when a refund exceeds the merchant payable in the given transactions`() {
        val capture = LedgerTransaction.forCapture(paymentId, merchantId, Money(10_000, Currency.KRW), Money(300, Currency.KRW), now)
        val refund = LedgerTransaction.forRefund(capture, now)

        val net = LedgerTransaction.netMerchantPayable(listOf(refund))

        assertThat(net).isEqualTo(NetMerchantPayable.Overpaid(Money(9_700, Currency.KRW)))
    }

    @Test
    fun `netMerchantPayable refuses an empty transaction list`() {
        assertThatThrownBy { LedgerTransaction.netMerchantPayable(emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `netMerchantPayable refuses transactions that mix currencies`() {
        val krw = LedgerTransaction.forCapture(PaymentId("pay_1"), merchantId, Money(10_000, Currency.KRW), Money(0, Currency.KRW), now)
        val usd = LedgerTransaction.forCapture(PaymentId("pay_2"), merchantId, Money(10_000, Currency.USD), Money(0, Currency.USD), now)

        assertThatThrownBy { LedgerTransaction.netMerchantPayable(listOf(krw, usd)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
