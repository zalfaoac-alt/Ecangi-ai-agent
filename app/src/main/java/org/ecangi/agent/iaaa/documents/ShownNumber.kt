package org.ecangi.agent.iaaa.documents

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** VIS-06, 13, 18: a number as he reads it. Rounding may shorten it, never turn something into nothing. */
internal object ShownNumber {
    private const val SIGNIFICANT = 3
    private const val LONGEST = 15

    /** [decimals] places when they are exact or the number is 1 or more; a smaller one keeps three meaningful digits. */
    fun rounded(value: BigDecimal, decimals: Int): BigDecimal {
        val usual = value.setScale(decimals, RoundingMode.HALF_UP)
        return if (usual.compareTo(value) == 0 || value.abs() >= BigDecimal.ONE) usual
            else value.setScale(maxOf(decimals, SIGNIFICANT - (value.precision() - value.scale())), RoundingMode.HALF_UP)
    }

    /** A number too long to be read digit by digit is written with a power of ten. */
    fun text(value: BigDecimal, decimals: Int): String = when {
        value.signum() == 0 || value.precision() - value.scale() in -LONGEST..LONGEST ->
            rounded(value, decimals).toPlainString()
        else -> value.round(MathContext(SIGNIFICANT)).stripTrailingZeros().let { short ->
            val power = short.precision() - short.scale() - 1
            short.movePointLeft(power).stripTrailingZeros().toPlainString() + "×10^" + power
        }
    }
}
