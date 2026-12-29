package com.kontenery.repository.entity

import org.jetbrains.exposed.sql.ReferenceOption
import org.jetbrains.exposed.sql.Table

object SettlementMailSendTable : Table("settlement_mail_send") {
    val clientId = reference("client_id", ClientTable, onDelete = ReferenceOption.CASCADE)
    val lastSentAt = varchar("last_sent_at", 40)

    override val primaryKey = PrimaryKey(clientId)
}
