package com.kontenery.service

import com.kontenery.data.invoice.Invoice
import com.kontenery.data.utils.InvoiceType
import com.kontenery.data.utils.errors.ErrorMessage
import com.kontenery.data.utils.errors.InvoiceErrorMessage
import com.kontenery.data.utils.now
import com.kontenery.ksef.exception.KsefErrorMessages
import com.kontenery.ksef.exception.KsefException
import com.kontenery.ksef.service.KsefService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

internal fun parseKsefPermanentStorageDate(date: String): LocalDate =
    LocalDate.parse(date.substringBefore('T'))

/** VAT document stored without a KSeF number still has to be sent, as the same invoice. */
internal fun Invoice.ksefStillRequired(): Boolean =
    vatApply && ksefNumber.isNullOrBlank()

private val periodicIssueGuard = Mutex()
private val periodicIssueLocks = mutableMapOf<String, Mutex>()

private suspend fun <T> withPeriodicIssueLock(invoice: Invoice, block: suspend () -> T): T {
    val clientId = invoice.customer?.client?.id
    val period = invoice.invoiceDate
    if (invoice.type != InvoiceType.PERIODIC.name || clientId == null || period == null) {
        return block()
    }
    val key = "$clientId:${period.year}:${period.monthNumber}:${invoice.vatApply}"
    val mutex = periodicIssueGuard.withLock {
        periodicIssueLocks.getOrPut(key) { Mutex() }
    }
    return mutex.withLock { block() }
}

/**
 * Stores the document before KSeF. A later retry updates that row and sends the same number
 * instead of allocating and issuing a second invoice.
 */
internal suspend fun saveInvoiceWithOptionalKsef(
    createdInvoice: Invoice,
    invoiceService: InvoiceService,
    ksefService: KsefService,
    errorList: MutableList<ErrorMessage>? = null,
): Invoice? = withPeriodicIssueLock(createdInvoice) {
    issueInvoiceOnce(createdInvoice, invoiceService, ksefService, errorList)
}

private suspend fun issueInvoiceOnce(
    createdInvoice: Invoice,
    invoiceService: InvoiceService,
    ksefService: KsefService,
    errorList: MutableList<ErrorMessage>?,
): Invoice? {
    val clientId = createdInvoice.customer?.client?.id
    val period = createdInvoice.invoiceDate ?: LocalDate.now()
    val invoiceNumber = createdInvoice.invoiceNumber?.trim()
    val alreadyPersisted = !invoiceNumber.isNullOrBlank() &&
        invoiceService.getInvoiceByNumber(invoiceNumber) != null
    if (
        !alreadyPersisted &&
        createdInvoice.type == InvoiceType.PERIODIC.name &&
        clientId != null &&
        invoiceService.hasPeriodicDocumentForClient(clientId, period, createdInvoice.vatApply)
    ) {
        val error = InvoiceErrorMessage(
            title = "periodic invoice already created",
            message = "periodic document already exists for client id=$clientId for period=$period; skipped KSeF/save",
            clientId = clientId,
            period = period,
        )
        if (errorList != null) {
            errorList.add(error)
            return null
        }
        throw IllegalStateException(error.message)
    }

    val stored = if (alreadyPersisted) {
        createdInvoice
    } else {
        val draft = createdInvoice.copy(ksefNumber = null, invoiceSendToClient = null)
        val saved = if (errorList != null) {
            invoiceService.saveInvoiceWithErrors(draft.vatApply, draft, errorList)
        } else {
            invoiceService.saveInvoice(draft)
        } ?: return null
        saved
    }

    if (!stored.ksefStillRequired()) {
        return stored
    }

    val number = stored.invoiceNumber?.trim().orEmpty()
    if (number.isEmpty()) return stored

    if (alreadyPersisted) {
        when (val known = lookupRegisteredKsefNumber(number, ksefService, errorList, stored)) {
            LookupKsef.Failed -> return null
            is LookupKsef.Found -> return attachKsefNumber(stored, known.ksefNumber, known.sentOn, invoiceService)
            LookupKsef.NotRegistered -> Unit
        }
    }

    val response = try {
        ksefService.sendInvoiceToKsef(stored)
    } catch (e: KsefException) {
        recordKsefError(errorList, stored, e)
        if (errorList != null) return null
        throw e
    }

    val sentOn = response.sessionStatus?.permanentStorageDate
        ?.let(::parseKsefPermanentStorageDate)
        ?: LocalDate.now()
    val ksefNumber = response.ksefNumber?.trim()?.takeIf { it.isNotEmpty() }
    val withKsef = if (ksefNumber != null) {
        attachKsefNumber(stored, ksefNumber, sentOn, invoiceService)
    } else {
        stored.copy(invoiceSendToClient = sentOn)
    }
    response.sessionStatus?.let { status ->
        ksefService.persistSessionStatus(number, status)
    }
    return withKsef
}

private sealed interface LookupKsef {
    data class Found(val ksefNumber: String, val sentOn: LocalDate?) : LookupKsef
    data object NotRegistered : LookupKsef
    data object Failed : LookupKsef
}

private suspend fun lookupRegisteredKsefNumber(
    invoiceNumber: String,
    ksefService: KsefService,
    errorList: MutableList<ErrorMessage>?,
    invoice: Invoice,
): LookupKsef {
    val registered = try {
        ksefService.isInvoiceRegisteredInKsef(invoiceNumber)
    } catch (e: KsefException) {
        recordKsefError(errorList, invoice, e)
        if (errorList != null) return LookupKsef.Failed
        throw e
    }
    val ksefNumber = registered.ksefNumber?.trim()?.takeIf { it.isNotEmpty() }
    if (!registered.registered || ksefNumber == null) return LookupKsef.NotRegistered
    val sentOn = registered.permanentStorageDate?.let(::parseKsefPermanentStorageDate)
    return LookupKsef.Found(ksefNumber, sentOn)
}

private suspend fun attachKsefNumber(
    invoice: Invoice,
    ksefNumber: String,
    sentOn: LocalDate?,
    invoiceService: InvoiceService,
): Invoice {
    val number = invoice.invoiceNumber?.trim().orEmpty()
    if (number.isNotEmpty()) {
        invoiceService.updateKsefNumber(number, ksefNumber, sentOn)
    }
    return invoice.copy(
        ksefNumber = ksefNumber,
        invoiceSendToClient = sentOn ?: invoice.invoiceSendToClient,
    )
}

private fun recordKsefError(
    errorList: MutableList<ErrorMessage>?,
    invoice: Invoice,
    error: KsefException,
) {
    errorList?.add(
        InvoiceErrorMessage(
            title = "Wysyłka do KSeF",
            message = "Nie udało się wysłać faktury do KSeF: ${KsefErrorMessages.userMessage(error)}",
            clientId = invoice.customer?.client?.id,
            period = invoice.invoiceDate,
        ),
    )
}
