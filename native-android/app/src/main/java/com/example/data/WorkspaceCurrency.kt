package com.example.data

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Currencies a workspace can use for money amounts. Amounts are stored in thousandths; each currency
 * shows its own number of decimals (KWD and the other 3-decimal currencies use fils).
 */
object WorkspaceCurrency {
    const val DEFAULT = "KWD"

    private val DECIMALS = linkedMapOf(
        "KWD" to 3, "BHD" to 3, "OMR" to 3, "JOD" to 3,
        "USD" to 2, "EUR" to 2, "GBP" to 2, "SAR" to 2, "AED" to 2, "QAR" to 2, "EGP" to 2
    )

    val codes: List<String> get() = DECIMALS.keys.toList()

    /** Upper-cased code if supported, otherwise null. */
    fun normalize(code: String?): String? = code?.trim()?.uppercase()?.takeIf { it in DECIMALS }

    fun decimals(code: String): Int = DECIMALS[normalize(code) ?: DEFAULT] ?: 3

    /** Thousandths shown with the currency's decimals and code, e.g. "12.500 KWD" or "12.50 USD". */
    fun format(milli: Long, code: String): String {
        val normalized = normalize(code) ?: DEFAULT
        val amount = BigDecimal.valueOf(milli, 3).setScale(decimals(normalized), RoundingMode.HALF_UP)
        return "${amount.toPlainString()} $normalized"
    }
}
