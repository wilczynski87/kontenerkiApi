package com.kontenery.service

import com.kontenery.data.settlement.SettlementLastSendResponse
import com.kontenery.data.settlement.SettlementOperationsResponse
import com.kontenery.data.settlement.SettlementSendClientResponse

interface SettlementService {
    suspend fun operationsForClient(clientId: Long, currentYear: Int): SettlementOperationsResponse
    suspend fun previewHtml(clientId: Long, currentYear: Int): String
    suspend fun lastSend(clientId: Long): SettlementLastSendResponse
    suspend fun sendMail(clientId: Long, currentYear: Int): SettlementSendClientResponse
}
