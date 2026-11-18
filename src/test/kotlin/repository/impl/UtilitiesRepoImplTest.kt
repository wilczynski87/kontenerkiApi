package com.kontenery.repository.impl

import com.kontenery.data.Reading
import com.kontenery.data.Submeter
import com.kontenery.data.utils.UtilityType
import com.kontenery.repository.entity.AddressTable
import com.kontenery.repository.entity.ClientCompanyDataTable
import com.kontenery.repository.entity.ClientEntity
import com.kontenery.repository.entity.ClientPersonalDataTable
import com.kontenery.repository.entity.ClientTable
import com.kontenery.repository.entity.ReadingTable
import com.kontenery.repository.entity.SubmeterTable
import com.kontenery.service.impl.UtilitiesServiceImpl
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class UtilitiesRepoImplTest {

    @BeforeEach
    fun setUp() {
        Database.connect(
            url = "jdbc:h2:mem:utilities_media;MODE=PostgreSQL;DB_CLOSE_DELAY=-1;",
            driver = "org.h2.Driver",
        )
        transaction {
            SchemaUtils.create(
                AddressTable,
                ClientPersonalDataTable,
                ClientCompanyDataTable,
                ClientTable,
                SubmeterTable,
                ReadingTable,
            )
        }
    }

    @AfterEach
    fun tearDown() {
        transaction {
            SchemaUtils.drop(
                ReadingTable,
                SubmeterTable,
                ClientTable,
                ClientCompanyDataTable,
                ClientPersonalDataTable,
                AddressTable,
            )
        }
    }

    @Test
    fun `stored water reading becomes a position and stays on that client`() = runBlocking {
        val repo = UtilitiesRepoImpl()
        val service = UtilitiesServiceImpl(repo)
        val ownerId = transaction { ClientEntity.new { isActive = true }.id.value }
        val otherId = transaction { ClientEntity.new { isActive = true }.id.value }

        val water = repo.createSubmeter(
            Submeter(
                clientId = ownerId,
                location = "plac",
                number = "W1",
                utilityType = UtilityType.WATER,
            ),
        )
        repo.createSubmeter(
            Submeter(
                clientId = otherId,
                location = "drugi plac",
                number = "W9",
                utilityType = UtilityType.WATER,
            ),
        )
        repo.createReading(
            Reading(
                submeterId = water.id,
                utilityType = UtilityType.WATER,
                reading = BigDecimal("100"),
                date = LocalDate(2026, 5, 1),
                currentUnitPriceNet = BigDecimal("2.00"),
            ),
        )

        val position = service.createPosition(
            Reading(
                submeterId = water.id,
                utilityType = UtilityType.WATER,
                reading = BigDecimal("115"),
                date = LocalDate(2026, 11, 1),
                currentUnitPriceNet = BigDecimal("2.00"),
            ),
        )
        val forOwner = repo.getAllSubmetersForClient(ownerId)

        assertEquals("Woda", position.productName)
        assertEquals("15", position.quantity)
        assertEquals("30.00", position.price)
        assertEquals("2.40", position.vatAmount)
        assertEquals("32.40", position.priceWithVat)
        assertEquals(listOf("W1"), forOwner.map { it.number })
        assertEquals(listOf(BigDecimal("100")), forOwner.single().readings.map { it.reading })
    }
}
