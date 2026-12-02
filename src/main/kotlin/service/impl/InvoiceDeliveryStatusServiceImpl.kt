package com.kontenery.service.impl

import com.kontenery.data.dto.InvoiceDeliveryItem
import com.kontenery.data.dto.InvoiceDeliveryReport
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.utils.endOfCurrentMonth
import com.kontenery.data.utils.startOfCurrentMonth
import com.kontenery.ksef.dto.KsefInvoiceMetadata
import com.kontenery.ksef.dto.KsefSessionInvoiceStatusResponse
import com.kontenery.ksef.service.KsefService
import com.kontenery.repository.BillRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.repository.KsefSessionInvoiceStatusRepo
import com.kontenery.service.InvoiceDeliveryStatusService
import com.kontenery.service.PrintService
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import org.slf4j.LoggerFactory

class InvoiceDeliveryStatusServiceImpl(
    private val invoiceRepo: InvoiceRepo,
    private val billRepo: BillRepo,
    private val ksefService: KsefService,
    private val ksefSessionInvoiceStatusRepo: KsefSessionInvoiceStatusRepo,
    private val printService: PrintService,
    private val mailConfirmAttempts: Int = 20,
    private val mailConfirmDelayMs: Long = 500,
) : InvoiceDeliveryStatusService {

    private val log = LoggerFactory.getLogger(InvoiceDeliveryStatusServiceImpl::class.java)

    override suspend fun reconcile(period: LocalDate): InvoiceDeliveryReport {
        val from = LocalDate.startOfCurrentMonth(period)
        val to = LocalDate.endOfCurrentMonth(period)
        val invoices = loadPages { page, size -> invoiceRepo.getInvoicesForDate(page, size, from, to) }
        val bills = loadPages { page, size -> billRepo.getBillForDate(page, size, from, to) }
        val ksefByNumber = indexKsef(
            ksefService.listInvoiceMetadataForMonth(period.year, period.monthNumber),
        ).toMutableMap()

        val items = mutableListOf<InvoiceDeliveryItem>()
        for (invoice in invoices) {
            val number = invoice.invoiceNumber?.trim().orEmpty()
            if (number.isEmpty()) continue
            items += vatItem(invoice, number, ksefByNumber.remove(number))
        }
        for (bill in bills) {
            val number = bill.invoiceNumber?.trim().orEmpty()
            if (number.isEmpty()) continue
            items += if (bill.invoiceSendToClient == null) {
                confirmBillByOutgoingMail(bill, number)
            } else {
                storedItem(bill, number, ksefApplicable = false, metadata = null, ksefNumberUpdated = false)
            }
        }
        for ((number, metadata) in ksefByNumber) {
            items += InvoiceDeliveryItem(
                invoiceNumber = number,
                inDatabase = false,
                ksefApplicable = true,
                inKsef = true,
                ksefNumber = metadata.ksefNumber?.trim(),
                sentToClient = false,
            )
        }

        val sorted = items.sortedBy { it.invoiceNumber }
        val report = InvoiceDeliveryReport(
            year = period.year,
            month = period.monthNumber,
            inDatabase = sorted.count { it.inDatabase },
            inKsef = sorted.count { it.inKsef },
            ksefNumberUpdated = sorted.count { it.ksefNumberUpdated },
            missingInKsef = sorted.count { it.inDatabase && it.ksefApplicable && !it.inKsef },
            missingInDatabase = sorted.count { !it.inDatabase && it.inKsef },
            sentToClient = sorted.count { it.inDatabase && it.sentToClient },
            notSentToClient = sorted.count { it.inDatabase && !it.sentToClient },
            items = sorted,
        )
        log.info(
            "Invoice delivery reconcile {}-{}: db={}, ksef={}, updated={}, missingInKsef={}, missingInDb={}, sentToClient={}",
            report.year,
            report.month,
            report.inDatabase,
            report.inKsef,
            report.ksefNumberUpdated,
            report.missingInKsef,
            report.missingInDatabase,
            report.sentToClient,
        )
        return report
    }

    private suspend fun vatItem(
        invoice: Invoice,
        number: String,
        metadata: KsefInvoiceMetadata?,
    ): InvoiceDeliveryItem {
        val ksefFromApi = metadata?.ksefNumber?.trim()?.takeIf { it.isNotEmpty() }
        val stored = invoice.ksefNumber?.trim()?.takeIf { it.isNotEmpty() }
        val updated = if (ksefFromApi != null && stored != ksefFromApi) {
            val written = invoiceRepo.updateKsefNumber(number, ksefFromApi)
            if (written) {
                ksefSessionInvoiceStatusRepo.save(
                    number,
                    KsefSessionInvoiceStatusResponse(
                        invoiceNumber = number,
                        ksefNumber = ksefFromApi,
                        permanentStorageDate = metadata.permanentStorageDate,
                    ),
                )
            }
            written
        } else {
            false
        }
        return storedItem(
            invoice = invoice,
            number = number,
            ksefApplicable = true,
            metadata = metadata,
            ksefNumberUpdated = updated,
            ksefNumber = ksefFromApi ?: stored,
        )
    }

    private suspend fun confirmBillByOutgoingMail(bill: Invoice, number: String): InvoiceDeliveryItem {
        val base = storedItem(bill, number, ksefApplicable = false, metadata = null, ksefNumberUpdated = false)
        val email = bill.customer?.email?.trim().orEmpty()
        if (email.isEmpty()) {
            return base.copy(mailError = "Brak adresu e-mail klienta")
        }
        try {
            printService.sendInvoiceAgain(bill)
        } catch (e: Exception) {
            log.error("Outgoing mail failed for {}", number, e)
            return base.copy(mailError = e.message ?: "Nie udało się wysłać maila")
        }
        val confirmedOn = awaitBillSendDate(number)
        return base.copy(
            mailDispatched = true,
            sentToClient = confirmedOn != null,
            sentToClientOn = confirmedOn,
        )
    }

    private suspend fun awaitBillSendDate(number: String): LocalDate? {
        repeat(mailConfirmAttempts) { attempt ->
            billRepo.getBillByNumber(number)?.invoiceSendToClient?.let { return it }
            if (attempt < mailConfirmAttempts - 1 && mailConfirmDelayMs > 0) {
                delay(mailConfirmDelayMs)
            }
        }
        return null
    }

    private fun storedItem(
        invoice: Invoice,
        number: String,
        ksefApplicable: Boolean,
        metadata: KsefInvoiceMetadata?,
        ksefNumberUpdated: Boolean,
        ksefNumber: String? = invoice.ksefNumber?.trim()?.takeIf { it.isNotEmpty() },
    ): InvoiceDeliveryItem {
        val sentOn = invoice.invoiceSendToClient
        return InvoiceDeliveryItem(
            invoiceNumber = number,
            clientName = invoice.customer?.name,
            inDatabase = true,
            ksefApplicable = ksefApplicable,
            inKsef = ksefApplicable && metadata?.ksefNumber?.trim()?.isNotEmpty() == true,
            ksefNumber = ksefNumber,
            ksefNumberUpdated = ksefNumberUpdated,
            sentToClient = sentOn != null,
            sentToClientOn = sentOn,
        )
    }

    private fun indexKsef(metadata: List<KsefInvoiceMetadata>): Map<String, KsefInvoiceMetadata> {
        val byNumber = linkedMapOf<String, KsefInvoiceMetadata>()
        for (item in metadata) {
            val number = item.invoiceNumber?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val ksef = item.ksefNumber?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            byNumber.putIfAbsent(number, item)
        }
        return byNumber
    }

    private suspend fun loadPages(
        load: suspend (page: Int, size: Int) -> List<Invoice>,
    ): List<Invoice> {
        val all = mutableListOf<Invoice>()
        var page = 0
        while (page < MAX_PAGES) {
            val chunk = load(page, PAGE_SIZE)
            all += chunk
            if (chunk.size < PAGE_SIZE) break
            page++
        }
        return all
    }

    private companion object {
        const val PAGE_SIZE = 200
        const val MAX_PAGES = 50
    }
}
