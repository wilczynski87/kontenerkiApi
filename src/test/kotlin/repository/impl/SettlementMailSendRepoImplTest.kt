package com.kontenery.repository.impl

import com.kontenery.repository.entity.AddressTable
import com.kontenery.repository.entity.ClientCompanyDataTable
import com.kontenery.repository.entity.ClientPersonalDataTable
import com.kontenery.repository.entity.ClientTable
import com.kontenery.repository.entity.SettlementMailSendTable
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insertAndGetId
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SettlementMailSendRepoImplTest {

    private lateinit var repository: SettlementMailSendRepoImpl
    private var clientId: Long = 0

    @BeforeAll
    fun setupDb() {
        Database.connect("jdbc:h2:mem:settlement_mail_send;DB_CLOSE_DELAY=-1;", driver = "org.h2.Driver")
        transaction {
            SchemaUtils.create(
                AddressTable,
                ClientPersonalDataTable,
                ClientCompanyDataTable,
                ClientTable,
                SettlementMailSendTable,
            )
            clientId = ClientTable.insertAndGetId {
                it[isActive] = true
            }.value
        }
        repository = SettlementMailSendRepoImpl()
    }

    @AfterAll
    fun tearDownDb() {
        transaction {
            SchemaUtils.drop(
                SettlementMailSendTable,
                ClientTable,
                ClientCompanyDataTable,
                ClientPersonalDataTable,
                AddressTable,
            )
        }
    }

    @Test
    fun `saves and reads last settlement mail date`() = runBlocking {
        assertNull(repository.lastSentAt(clientId))

        repository.saveLastSentAt(clientId, "2026-12-29T16:50:00Z")
        assertEquals("2026-12-29T16:50:00Z", repository.lastSentAt(clientId))

        repository.saveLastSentAt(clientId, "2026-12-29T17:10:00Z")
        assertEquals("2026-12-29T17:10:00Z", repository.lastSentAt(clientId))
    }
}
