package com.kontenery.service

import com.kontenery.data.settlement.SettlementOperationsResponse

interface SettlementService {
    suspend fun operationsForClient(clientId: Long, currentYear: Int): SettlementOperationsResponse
    suspend fun previewHtml(clientId: Long, currentYear: Int): String
}
