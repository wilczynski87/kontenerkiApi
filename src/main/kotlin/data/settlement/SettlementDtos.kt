package com.kontenery.data.settlement

import kotlinx.serialization.Serializable

@Serializable
data class SettlementPreviewRequest(
    val currentYear: Int? = null,
    val asOf: String? = null,
    val firstName: String? = null,
    val companyName: String? = null,
    val operations: List<SettlementOperationDto> = emptyList(),
)

@Serializable
data class SettlementOperationDto(
    val date: String,
    val kind: String,
    val description: String,
    val invoiceAmount: String? = null,
    val paymentAmount: String? = null,
    val paymentDueDate: String? = null,
)

@Serializable
data class SettlementOperationsResponse(
    val clientId: Long,
    val currentYear: Int,
    val asOf: String,
    val firstName: String? = null,
    val companyName: String? = null,
    val operations: List<SettlementOperationDto>,
)
