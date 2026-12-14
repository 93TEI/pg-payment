package com.siren.payment.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class MoneyTest {

    @Test
    fun `refuses to represent a negative amount`() {
        assertThatThrownBy { Money(minorUnits = -1, currency = Currency.KRW) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `adds two amounts of the same currency`() {
        val sum = Money(1_000, Currency.KRW) + Money(500, Currency.KRW)

        assertThat(sum).isEqualTo(Money(1_500, Currency.KRW))
    }

    @Test
    fun `refuses to add amounts of different currencies`() {
        assertThatThrownBy { Money(1_000, Currency.KRW) + Money(500, Currency.USD) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `subtracts a smaller amount of the same currency`() {
        val remainder = Money(1_000, Currency.KRW) - Money(300, Currency.KRW)

        assertThat(remainder).isEqualTo(Money(700, Currency.KRW))
    }

    @Test
    fun `refuses to subtract an amount larger than what is available`() {
        assertThatThrownBy { Money(300, Currency.KRW) - Money(1_000, Currency.KRW) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses to subtract an amount of a different currency`() {
        assertThatThrownBy { Money(1_000, Currency.KRW) - Money(300, Currency.USD) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `orders amounts of the same currency by magnitude`() {
        assertThat(Money(1_000, Currency.KRW) > Money(500, Currency.KRW)).isTrue()
        assertThat(Money(500, Currency.KRW) < Money(1_000, Currency.KRW)).isTrue()
    }

    @Test
    fun `refuses to compare amounts of different currencies`() {
        assertThatThrownBy { Money(1_000, Currency.KRW) > Money(1_000, Currency.USD) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `zero creates a zero amount in the given currency`() {
        assertThat(Money.zero(Currency.KRW)).isEqualTo(Money(0, Currency.KRW))
    }

    @Test
    fun `allows a zero amount, the boundary just above the rejected negative range`() {
        assertThat(Money(0, Currency.KRW).minorUnits).isEqualTo(0)
    }

    @Test
    fun `considers two equal amounts neither greater nor less than each other`() {
        assertThat(Money(1_000, Currency.KRW).compareTo(Money(1_000, Currency.KRW))).isZero()
    }

    @Test
    fun `considers a copy with the same amount and currency equal to the original`() {
        val original = Money(1_000, Currency.KRW)

        assertThat(original.copy()).isEqualTo(original)
        assertThat(Money.zero(Currency.KRW)).isEqualTo(Money(0, Currency.KRW))
    }
}
