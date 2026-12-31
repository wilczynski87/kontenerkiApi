package com.kontenery.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class PriceIncreaseCalculatorTest {

    @Test
    fun `increases net price by percent with half up rounding`() {
        val result = PriceIncreaseCalculator.increasedNet(BigDecimal("100.00"), BigDecimal("3.5"))
        assertEquals(BigDecimal("103.50"), result)
        assertEquals("103,50", PriceIncreaseCalculator.formatMoney(result))
    }

    @Test
    fun `parses comma percent`() {
        assertEquals(BigDecimal("3.5"), PriceIncreaseCalculator.parsePercent("3,5%"))
    }

    @Test
    fun `rejects empty inflation url`() {
        assertThrows<IllegalArgumentException> {
            PriceIncreaseCalculator.requireInflationUrl("stat.gov.pl")
        }
    }
}
