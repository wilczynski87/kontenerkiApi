package com.kontenery.service

import com.kontenery.data.dto.PriceIncreaseMailPreview
import com.kontenery.data.dto.PriceIncreaseMailRequest
import com.kontenery.data.dto.PriceIncreaseMailSendResponse
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.invoice.InvoiceSend

interface PrintService {

    suspend fun sendPeriodicInvoice(invoice:Invoice)

    suspend fun printInvoices(invoices: List<Invoice>)

    suspend fun sendUtilitiesInvoice(invoice:Invoice)

    suspend fun sendPeriodicBill(invoice: Invoice)

    suspend fun sendInvoiceAgain(invoice: Invoice): InvoiceSend

    suspend fun previewPriceIncreaseMail(request: PriceIncreaseMailRequest): PriceIncreaseMailPreview

    suspend fun sendPriceIncreaseMail(request: PriceIncreaseMailRequest): PriceIncreaseMailSendResponse
}