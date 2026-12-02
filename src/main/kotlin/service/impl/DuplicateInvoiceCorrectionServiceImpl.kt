package com.kontenery.service.impl

import com.kontenery.data.dto.DuplicateCorrectionReport
import com.kontenery.data.dto.InvoiceCorrectionResult
import com.kontenery.data.dto.IssuedCopy
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.utils.InvoiceType
import com.kontenery.data.utils.now
import com.kontenery.ksef.exception.KsefException
import com.kontenery.ksef.mapper.InvoiceToKsefFa3Mapper
import com.kontenery.ksef.service.KsefService
import com.kontenery.repository.BillRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.service.DuplicateInvoiceCorrectionService
import com.kontenery.service.PrintService
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.slf4j.LoggerFactory
import java.math.RoundingMode

private val logger = LoggerFactory.getLogger("DuplicateInvoiceCorrection")

private const val CORRECTION_REASON = "Błędne podwójne wystawienie faktury. Korekta do zera."

class DuplicateInvoiceCorrectionServiceImpl(
    private val invoiceRepo: InvoiceRepo,
    private val billRepo: BillRepo,
    private val ksefService: KsefService,
    private val printService: PrintService,
) : DuplicateInvoiceCorrectionService {

    override suspend fun correctDuplicates(period: LocalDate): DuplicateCorrectionReport {
        val from = LocalDate(period.year, period.monthNumber, 1)
        val to = from.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
        val issueDate = LocalDate.now()

        val invoiceResults = surplusCopies(invoiceRepo.listIssuedInvoices(from, to)) { it.priceWithVatSum }
            .map { copy -> correctVatDuplicate(copy.invoice, issueDate) }

        val removedBills = surplusCopies(billRepo.listIssuedBills(from, to)) { it.priceSum }
            .mapNotNull { copy ->
                val number = copy.invoice.invoiceNumber ?: return@mapNotNull null
                if (billRepo.deleteBill(number)) number else null
            }

        return DuplicateCorrectionReport(
            invoiceCorrections = invoiceResults,
            removedBills = removedBills,
        )
    }

    private suspend fun correctVatDuplicate(original: Invoice, issueDate: LocalDate): InvoiceCorrectionResult {
        val duplicateNumber = original.invoiceNumber?.trim().orEmpty()
        if (duplicateNumber.isEmpty()) {
            return InvoiceCorrectionResult(duplicateNumber = "", status = "failed", detail = "Brak numeru faktury")
        }
        val title = correctionTitle(duplicateNumber)
        val existing = invoiceRepo.findInvoiceByTitle(title)
        if (existing != null && !existing.ksefNumber.isNullOrBlank()) {
            return InvoiceCorrectionResult(
                duplicateNumber = duplicateNumber,
                correctionNumber = existing.invoiceNumber,
                ksefNumber = existing.ksefNumber,
                status = "alreadyCorrected",
            )
        }
        if (original.ksefNumber.isNullOrBlank()) {
            return InvoiceCorrectionResult(
                duplicateNumber = duplicateNumber,
                status = "failed",
                detail = "Duplikat nie ma numeru KSeF",
            )
        }

        return try {
            val correctionNumber = existing?.invoiceNumber ?: nextCorrectionNumber(issueDate)
            val stored = existing ?: invoiceRepo.saveInvoice(
                zeroingDocument(original, correctionNumber, issueDate),
            ) ?: return InvoiceCorrectionResult(
                duplicateNumber = duplicateNumber,
                correctionNumber = correctionNumber,
                status = "failed",
                detail = "Nie zapisano korekty",
            )
            val xml = InvoiceToKsefFa3Mapper.toZeroingCorrectionXml(
                original = original,
                correctionNumber = stored.invoiceNumber ?: correctionNumber,
                correctionDate = stored.invoiceDate ?: issueDate,
                reason = CORRECTION_REASON,
            )
            val sent = ksefService.sendFa3Xml(stored.invoiceNumber ?: correctionNumber, xml)
            val ksefNumber = sent.ksefNumber?.trim().orEmpty()
            if (ksefNumber.isEmpty()) {
                return InvoiceCorrectionResult(
                    duplicateNumber = duplicateNumber,
                    correctionNumber = stored.invoiceNumber,
                    status = "failed",
                    detail = "KSeF nie nadał numeru korekty",
                )
            }
            invoiceRepo.updateKsefNumber(stored.invoiceNumber ?: correctionNumber, ksefNumber)
            val mailError = runCatching {
                printService.sendInvoiceAgain(stored.copy(ksefNumber = ksefNumber))
            }.exceptionOrNull()?.message
            InvoiceCorrectionResult(
                duplicateNumber = duplicateNumber,
                correctionNumber = stored.invoiceNumber,
                ksefNumber = ksefNumber,
                status = "sent",
                detail = mailError,
            )
        } catch (e: KsefException) {
            logger.error("KSeF correction failed for {}", duplicateNumber, e)
            InvoiceCorrectionResult(
                duplicateNumber = duplicateNumber,
                status = "failed",
                detail = e.message,
            )
        } catch (e: Exception) {
            logger.error("Correction failed for {}", duplicateNumber, e)
            InvoiceCorrectionResult(
                duplicateNumber = duplicateNumber,
                status = "failed",
                detail = e.message,
            )
        }
    }

    private suspend fun nextCorrectionNumber(issueDate: LocalDate): String {
        for (seq in 1..99) {
            val number = "K$seq/${issueDate.monthNumber}/${issueDate.year}"
            require(number.length <= 12) { "Correction number does not fit the subject invoice number column" }
            if (invoiceRepo.getInvoiceByNumber(number) == null) return number
        }
        error("No free correction number for ${issueDate.monthNumber}/${issueDate.year}")
    }
}

internal fun correctionTitle(duplicateNumber: String): String = "Korekta do zera $duplicateNumber"

internal fun surplusCopies(
    copies: List<IssuedCopy>,
    grossOf: (Invoice) -> String?,
): List<IssuedCopy> = copies
    .filter { it.invoice.type == InvoiceType.PERIODIC.name && it.clientId != null }
    .groupBy {
        val date = it.invoice.invoiceDate
        Triple(it.clientId, date?.year to date?.monthNumber, grossOf(it.invoice)?.trim())
    }
    .filter { (key, group) -> !key.third.isNullOrEmpty() && group.size > 1 }
    .flatMap { (_, group) -> group.sortedBy { it.id }.drop(1) }

private fun zeroingDocument(original: Invoice, number: String, issueDate: LocalDate): Invoice = original.copy(
    invoiceNumber = number,
    invoiceTitle = correctionTitle(original.invoiceNumber!!.trim()),
    invoiceDate = issueDate,
    products = original.products.map { position ->
        position.copy(
            price = negateAmount(position.price),
            vatAmount = negateAmount(position.vatAmount),
            priceWithVat = negateAmount(position.priceWithVat),
        )
    },
    vatAmountSum = negateAmount(original.vatAmountSum),
    priceSum = negateAmount(original.priceSum),
    priceWithVatSum = negateAmount(original.priceWithVatSum),
    invoiceSendToClient = null,
    type = "CORRECTION",
    vatApply = true,
    ksefNumber = null,
)

private fun negateAmount(value: String?): String? {
    val decimal = value?.trim()?.replace(',', '.')?.toBigDecimalOrNull() ?: return value
    return decimal.negate().setScale(2, RoundingMode.HALF_UP).toPlainString()
}
