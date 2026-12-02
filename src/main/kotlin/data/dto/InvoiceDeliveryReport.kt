package com.kontenery.data.dto

import com.kontenery.data.serializers.LocalDateSerializer
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable

@Serializable
data class InvoiceDeliveryReport(
    val year: Int,
    val month: Int,
    val inDatabase: Int,
    val inKsef: Int,
    val ksefNumberUpdated: Int,
    val missingInKsef: Int,
    val missingInDatabase: Int,
    val sentToClient: Int,
    val notSentToClient: Int,
    val items: List<InvoiceDeliveryItem>,
)

@Serializable
data class InvoiceDeliveryItem(
    val invoiceNumber: String,
    val clientName: String? = null,
    val inDatabase: Boolean,
    /** VAT invoices are checked against KSeF. Bills are not. */
    val ksefApplicable: Boolean,
    val inKsef: Boolean,
    val ksefNumber: String? = null,
    val ksefNumberUpdated: Boolean = false,
    val sentToClient: Boolean,
    @Serializable(with = LocalDateSerializer::class)
    val sentToClientOn: LocalDate? = null,
    /** True when this run asked the mail service to send a non-KSeF document. */
    val mailDispatched: Boolean = false,
    val mailError: String? = null,
)
