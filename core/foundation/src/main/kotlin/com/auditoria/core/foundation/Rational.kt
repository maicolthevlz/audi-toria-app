package com.auditoria.core.foundation

import kotlin.math.abs

/**
 * Número racional inmutable representado por numerador y denominador enteros.
 *
 * Base de timebase y medidas de media (ADR-013): los µs enteros son la base
 * canónica, pero las tasas (fps, sample rate) requieren racionales exactos
 * en las fronteras.
 *
 * Invariantes:
 * - denominador distinto de cero;
 * - la fracción queda reducida (numerador/denominador coprimos);
 * - el signo vive en el numerador (denominador siempre positivo).
 */
data class Rational(
    val numerator: Long,
    val denominator: Long,
) {

    init {
        require(denominator != 0L) { "denominator must not be zero" }
    }

    val isZero: Boolean get() = numerator == 0L

    fun inverse(): Rational = Rational(numerator = denominator, denominator = numerator)

    fun toDouble(): Double = numerator.toDouble() / denominator.toDouble()

    /** Multiplicación exacta con reducción intermedia para evitar overflow. */
    operator fun times(other: Rational): Rational {
        val g1 = gcd(abs(numerator), abs(other.denominator))
        val g2 = gcd(abs(other.numerator), abs(denominator))
        return Rational(
            numerator = (numerator / g1) * (other.numerator / g2),
            denominator = (denominator / g2) * (other.denominator / g1),
        )
    }

    companion object {
        val ZERO = Rational(0L, 1L)
        val ONE = Rational(1L, 1L)

        /** Construye a partir de un par que puede no estar reducido. */
        fun of(numerator: Long, denominator: Long): Rational {
            require(denominator != 0L) { "denominator must not be zero" }
            val sign = if (denominator < 0L) -1L else 1L
            val n = abs(numerator)
            val d = abs(denominator)
            val g = gcd(n, d)
            return Rational(numerator = sign * (n / g), denominator = d / g)
        }

        private fun gcd(a: Long, b: Long): Long {
            var x = a
            var y = b
            while (y != 0L) {
                val t = y
                y = x % y
                x = t
            }
            return x
        }
    }
}