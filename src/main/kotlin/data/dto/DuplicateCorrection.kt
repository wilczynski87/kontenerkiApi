package com.kontenery.data.dto

import com.kontenery.data.invoice.Invoice
import kotlinx.serialization.Serializable

data class IssuedCopy(
    val id: Long,
    val clientId: Long?,
    val invoice: Invoice,
)

@Serializable
data class DuplicateCorrectionReport(
    val invoiceCorrections: List<InvoiceCorrectionResult>,
    val removedBills: List<String>,
)

@Serializable
data class InvoiceCorrectionResult(
    val duplicateNumber: String,
    val correctionNumber: String? = null,
    val ksefNumber: String? = null,
    val status: String,
    val detail: String? = null,
)
