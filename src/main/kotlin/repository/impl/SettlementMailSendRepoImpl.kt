package com.kontenery.repository.impl

import com.kontenery.repository.SettlementMailSendRepo
import com.kontenery.repository.entity.ClientTable
import com.kontenery.repository.entity.SettlementMailSendTable
import com.kontenery.repository.entity.suspendTransaction
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update

class SettlementMailSendRepoImpl : SettlementMailSendRepo {

    override suspend fun lastSentAt(clientId: Long): String? = suspendTransaction {
        SettlementMailSendTable
            .selectAll()
            .where { SettlementMailSendTable.clientId eq EntityID(clientId, ClientTable) }
            .singleOrNull()
            ?.get(SettlementMailSendTable.lastSentAt)
    }

    override suspend fun saveLastSentAt(clientId: Long, lastSentAt: String): Unit = suspendTransaction {
        val id = EntityID(clientId, ClientTable)
        val updated = SettlementMailSendTable.update({ SettlementMailSendTable.clientId eq id }) {
            it[SettlementMailSendTable.lastSentAt] = lastSentAt
        }
        if (updated == 0) {
            SettlementMailSendTable.insert {
                it[SettlementMailSendTable.clientId] = id
                it[SettlementMailSendTable.lastSentAt] = lastSentAt
            }
        }
    }
}
