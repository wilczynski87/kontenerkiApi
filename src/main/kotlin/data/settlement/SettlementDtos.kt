package com.kontenery.data.settlement

import kotlinx.serialization.Serializable

@Serializable
data class SettlementPreviewRequest(
    val currentYear: Int? = null,
    val asOf: String? = null,
    val firstName: String? = null,
    val companyName: String? = null,
    val salutation: String? = null,
    val female: Boolean? = null,
    val operations: List<SettlementOperationDto> = emptyList(),
)

@Serializable
data class SettlementSendRequest(
    val recipient: String? = null,
    val currentYear: Int? = null,
    val asOf: String? = null,
    val firstName: String? = null,
    val companyName: String? = null,
    val salutation: String? = null,
    val female: Boolean? = null,
    val operations: List<SettlementOperationDto> = emptyList(),
)

@Serializable
data class SettlementEmailSendResponse(
    val sentAt: String,
    val recipient: String,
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
    val salutation: String? = null,
    val female: Boolean? = null,
    val lastSentAt: String? = null,
    val operations: List<SettlementOperationDto>,
)

@Serializable
data class SettlementLastSendResponse(
    val clientId: Long,
    val lastSentAt: String? = null,
)

@Serializable
data class SettlementSendClientResponse(
    val clientId: Long,
    val lastSentAt: String,
    val recipient: String,
)
