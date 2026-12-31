package com.kontenery.service

import java.math.BigDecimal
import java.math.RoundingMode

object PriceIncreaseCalculator {
    fun parsePercent(raw: String): BigDecimal {
        val normalized = raw.trim().replace(',', '.').removeSuffix("%").trim()
        val value = normalized.toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Podaj procent podwyżki, np. 3,5")
        if (value <= BigDecimal.ZERO) {
            throw IllegalArgumentException("Procent podwyżki musi być większy od zera")
        }
        if (value > BigDecimal("100")) {
            throw IllegalArgumentException("Procent podwyżki nie może być większy niż 100")
        }
        return value
    }

    fun requireInflationUrl(raw: String): String {
        val url = raw.trim()
        if (!(url.startsWith("http://") || url.startsWith("https://"))) {
            throw IllegalArgumentException("Podaj link do strony o prognozowanej inflacji (http:// albo https://)")
        }
        return url
    }

    fun increasedNet(oldNet: BigDecimal, percent: BigDecimal): BigDecimal {
        val factor = BigDecimal.ONE.add(percent.divide(BigDecimal("100"), 6, RoundingMode.HALF_UP))
        return oldNet.multiply(factor).setScale(2, RoundingMode.HALF_UP)
    }

    fun formatMoney(value: BigDecimal): String =
        value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',')

    fun formatPercent(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString().replace('.', ',')
}
