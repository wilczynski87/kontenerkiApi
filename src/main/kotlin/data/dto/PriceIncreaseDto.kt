package com.kontenery.data.dto

import kotlinx.serialization.Serializable

@Serializable
data class PriceIncreaseRequest(
    val percent: String,
    val inflationUrl: String,
)

@Serializable
data class PriceIncreaseContractChange(
    val contractId: Long,
    val label: String,
    val oldNet: String,
    val newNet: String,
    val updated: Boolean = false,
    val error: String? = null,
)

@Serializable
data class PriceIncreasePreviewResponse(
    val clientId: Long,
    val clientName: String,
    val greeting: String,
    val recipient: String,
    val year: Int,
    val percent: String,
    val inflationUrl: String,
    val html: String,
    val contracts: List<PriceIncreaseContractChange>,
)

@Serializable
data class PriceIncreaseSendResponse(
    val clientId: Long,
    val mailSent: Boolean,
    val recipient: String? = null,
    val greeting: String? = null,
    val year: Int,
    val percent: String,
    val contracts: List<PriceIncreaseContractChange>,
    val errors: List<String> = emptyList(),
)

@Serializable
data class PriceIncreaseMailRequest(
    val clientEmail: String,
    val firstName: String? = null,
    val pesel: String? = null,
    val salutation: String? = null,
    val companyName: String? = null,
    val percent: String,
    val inflationUrl: String,
    val year: Int,
    val contracts: List<PriceIncreaseMailContract>,
)

@Serializable
data class PriceIncreaseMailContract(
    val label: String,
    val oldNet: String,
    val newNet: String,
)

@Serializable
data class PriceIncreaseMailPreview(
    val greeting: String,
    val recipient: String,
    val subject: String,
    val html: String,
)

@Serializable
data class PriceIncreaseMailSendResponse(
    val sentAt: String,
    val recipient: String,
    val greeting: String,
)
