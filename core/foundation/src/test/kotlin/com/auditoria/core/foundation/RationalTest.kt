package com.auditoria.core.foundation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RationalTest {

    @Test
    fun of_reducesFraction() {
        assertEquals(Rational(1L, 2L), Rational.of(2L, 4L))
    }

    @Test
    fun of_movesSignToNumerator() {
        assertEquals(Rational(-1L, 2L), Rational.of(1L, -2L))
    }

    @Test
    fun times_multipliesExactly() {
        assertEquals(
            Rational(1L, 2L),
            Rational(2L, 3L) * Rational(3L, 4L),
        )
    }

    @Test
    fun times_reducesBeforeMultiplication() {
        assertEquals(Rational(1L, 4L), Rational.of(1_000_000L, 2L) * Rational(1L, 2_000_000L))
    }

    @Test
    fun toDouble_returnsApproximation() {
        assertEquals(1.5, Rational(3L, 2L).toDouble(), 0.0)
    }

    @Test
    fun inverse_swapsTerms() {
        assertEquals(Rational(2L, 3L), Rational(3L, 2L).inverse())
    }

    @Test
    fun zeroDenominator_isRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            Rational(1L, 0L)
        }
    }
}