package com.kontenery.repository

interface SettlementMailSendRepo {
    suspend fun lastSentAt(clientId: Long): String?
    suspend fun saveLastSentAt(clientId: Long, lastSentAt: String)
}
