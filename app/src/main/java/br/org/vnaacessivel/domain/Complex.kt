package br.org.vnaacessivel.domain

import kotlin.math.hypot

data class Complex(val re: Double, val im: Double) {

    fun abs(): Double = hypot(re, im)

    operator fun plus(other: Complex) = Complex(re + other.re, im + other.im)

    operator fun minus(other: Complex) = Complex(re - other.re, im - other.im)

    operator fun times(factor: Double) = Complex(re * factor, im * factor)

    operator fun div(other: Complex): Complex {
        val denominator = other.re * other.re + other.im * other.im
        return Complex(
            (re * other.re + im * other.im) / denominator,
            (im * other.re - re * other.im) / denominator,
        )
    }

    companion object {
        val ZERO = Complex(0.0, 0.0)
    }
}
