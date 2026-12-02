package com.kontenery.service

import com.kontenery.data.dto.InvoiceDeliveryReport
import kotlinx.datetime.LocalDate

interface InvoiceDeliveryStatusService {
    /**
     * VAT invoices are matched to KSeF. A missing or different KSeF number is written to the database.
     * Documents that do not go to KSeF (bills) stay as stored. If such a document has no send date,
     * this sends the outgoing email and treats the mail callback date as confirmation.
     */
    suspend fun reconcile(period: LocalDate): InvoiceDeliveryReport
}
