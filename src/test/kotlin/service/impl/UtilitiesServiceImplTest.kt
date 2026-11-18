package com.kontenery.service.impl

import com.kontenery.data.Reading
import com.kontenery.data.Submeter
import com.kontenery.data.utils.UtilityType
import com.kontenery.repository.UtilitiesRepo
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class UtilitiesServiceImplTest {

    @Test
    fun `water reading bills consumption at 8 percent vat`() = runBlocking {
        val service = UtilitiesServiceImpl(
            repoWith(
                waterSubmeter(
                    previous = reading("100", LocalDate(2026, 5, 1)),
                ),
            ),
        )

        val position = service.createPosition(
            reading("170.645", LocalDate(2026, 11, 1), unitPrice = "6.37"),
        )

        assertEquals("Woda", position.productName)
        assertEquals("70.645", position.quantity)
        assertEquals("6.37", position.unitPrice)
        assertEquals("8", position.vatRate)
        assertEquals("450.01", position.price)
        assertEquals("36.00", position.vatAmount)
        assertEquals("486.01", position.priceWithVat)
    }

    @Test
    fun `electricity reading bills consumption at 23 percent vat`() = runBlocking {
        val service = UtilitiesServiceImpl(
            repoWith(
                Submeter(
                    id = 5L,
                    clientId = 16L,
                    location = "plac",
                    number = "E1",
                    utilityType = UtilityType.ELECTRICITY,
                    readings = listOf(reading("1000", LocalDate(2026, 5, 1), UtilityType.ELECTRICITY)),
                ),
            ),
        )

        val position = service.createPosition(
            reading("1010", LocalDate(2026, 11, 1), UtilityType.ELECTRICITY, "1.50"),
        )

        assertEquals("Energia elektryczna", position.productName)
        assertEquals("10", position.quantity)
        assertEquals("23", position.vatRate)
        assertEquals("15.00", position.price)
        assertEquals("3.45", position.vatAmount)
        assertEquals("18.45", position.priceWithVat)
    }

    @Test
    fun `rejects reading lower than previous`() = runBlocking {
        val service = UtilitiesServiceImpl(repoWith(waterSubmeter(previous = reading("100", LocalDate(2026, 5, 1)))))

        val error = assertThrows<IllegalArgumentException> {
            service.createPosition(reading("90", LocalDate(2026, 11, 1)))
        }

        assertTrue(error.message!!.contains("mniejszy"))
    }

    @Test
    fun `rejects utility type that does not match the submeter`() = runBlocking {
        val service = UtilitiesServiceImpl(repoWith(waterSubmeter(previous = reading("100", LocalDate(2026, 5, 1)))))

        val error = assertThrows<IllegalArgumentException> {
            service.createPosition(reading("120", LocalDate(2026, 11, 1), UtilityType.ELECTRICITY))
        }

        assertTrue(error.message!!.contains("nie zgadza się"))
    }

    @Test
    fun `returns only submeters of the requested client`() = runBlocking {
        val water = waterSubmeter()
        val other = water.copy(id = 8L, clientId = 99L, number = "W2")
        val service = UtilitiesServiceImpl(repoWith(water, other))

        val result = service.getSubmetersForClient(16L)

        assertEquals(listOf("W1"), result.map { it.number })
    }

    private fun repoWith(vararg submeters: Submeter) = object : UtilitiesRepo {
        private val stored = submeters.toList()

        override suspend fun getSubmeter(id: Long) = stored.find { it.id == id }
        override suspend fun getAllSubmeters() = stored
        override suspend fun getAllSubmetersForClient(clientId: Long) = stored.filter { it.clientId == clientId }

        override suspend fun createSubmeter(submeter: Submeter) = error("unused")
        override suspend fun updateSubmeter(submeterId: Long, submeter: Submeter) = error("unused")
        override suspend fun deleteSubmeter(id: Long) = error("unused")
        override suspend fun createReading(reading: Reading) = error("unused")
        override suspend fun getReading(id: Long) = error("unused")
        override suspend fun getReadingsForSubmeter(submeterId: Long) = error("unused")
        override suspend fun updateReading(readingId: Long, reading: Reading) = error("unused")
        override suspend fun deleteReading(id: Long) = error("unused")
    }

    private fun waterSubmeter(previous: Reading? = null) = Submeter(
        id = 5L,
        clientId = 16L,
        location = "plac",
        number = "W1",
        utilityType = UtilityType.WATER,
        readings = listOfNotNull(previous),
    )

    private fun reading(
        value: String,
        date: LocalDate,
        type: UtilityType = UtilityType.WATER,
        unitPrice: String = "6.37",
    ) = Reading(
        submeterId = 5L,
        utilityType = type,
        reading = BigDecimal(value),
        date = date,
        currentUnitPriceNet = BigDecimal(unitPrice),
    )
}
