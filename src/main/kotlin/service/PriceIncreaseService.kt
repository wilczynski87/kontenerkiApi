package com.kontenery.service

import com.kontenery.data.dto.PriceIncreasePreviewResponse
import com.kontenery.data.dto.PriceIncreaseSendResponse

interface PriceIncreaseService {
    suspend fun preview(clientId: Long, percent: String, inflationUrl: String): PriceIncreasePreviewResponse
    suspend fun send(clientId: Long, percent: String, inflationUrl: String): PriceIncreaseSendResponse
}
