package com.kontenery.controller

import com.kontenery.data.utils.errors.InvoiceErrorMessage
import com.kontenery.ksef.dto.KsefInvoiceRegisteredResponse
import com.kontenery.ksef.dto.KsefSendInvoiceResponse
import com.kontenery.ksef.dto.KsefSessionInvoiceStatusResponse
import com.kontenery.ksef.dto.KsefStatusInfo
import com.kontenery.ksef.exception.KsefException
import com.kontenery.ksef.service.KsefService
import com.kontenery.service.InvoiceService
import com.kontenery.data.utils.now
import com.kontenery.testfixtures.sampleNonVatInvoice
import com.kontenery.testfixtures.sampleVatInvoice
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class InvoiceSendSupportTest {

    private fun mockInvoiceService(): InvoiceService = mockk<InvoiceService>().also {
        coEvery { it.getInvoiceByNumber(any()) } returns null
        coEvery { it.hasPeriodicDocumentForClient(any(), any(), any()) } returns false
        coEvery { it.updateKsefNumber(any(), any(), any()) } returns true
        coEvery { it.saveInvoice(any()) } answers { firstArg() }
        coEvery { it.saveInvoiceWithErrors(any(), any(), any()) } answers { secondArg() }
    }

    @Test
    fun `saves non-VAT invoice without calling KSeF`() = runBlocking {
        val invoice = sampleNonVatInvoice()
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceService.saveInvoiceWithErrors(false, invoice, any()) } returns invoice

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertEquals(invoice, saved)
        coVerify(exactly = 0) { ksefService.sendInvoiceToKsef(any()) }
    }

    @Test
    fun `VAT invoice sends to KSeF then saves with ksef number and send date from permanent storage`() = runBlocking {
        val invoice = sampleVatInvoice()
        val expectedSendDate = LocalDate(2025, 5, 15)
        val sessionStatus = KsefSessionInvoiceStatusResponse(
            ksefNumber = "KSeF-99",
            invoiceNumber = invoice.invoiceNumber,
            status = KsefStatusInfo(code = 200, description = "OK"),
            permanentStorageDate = "2025-05-15T10:01:00Z",
        )
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { ksefService.persistSessionStatus(any(), any()) } returns Unit
        coEvery { ksefService.sendInvoiceToKsef(invoice) } returns KsefSendInvoiceResponse(
            sessionReferenceNumber = "sess-1",
            invoiceReferenceNumber = "inv-ref-1",
            ksefNumber = "KSeF-99",
            invoiceNumber = invoice.invoiceNumber,
            sessionStatus = sessionStatus,
        )
        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertEquals("KSeF-99", saved?.ksefNumber)
        assertEquals(expectedSendDate, saved?.invoiceSendToClient)
        coVerify(exactly = 1) { invoiceService.saveInvoiceWithErrors(true, invoice, any()) }
        coVerify(exactly = 1) { invoiceService.updateKsefNumber(invoice.invoiceNumber!!, "KSeF-99", expectedSendDate) }
        coVerify { ksefService.persistSessionStatus(invoice.invoiceNumber!!, sessionStatus) }
    }

    @Test
    fun `VAT invoice uses today as send date when KSeF has no permanent storage date`() = runBlocking {
        val invoice = sampleVatInvoice()
        val today = LocalDate.now()
        val sessionStatus = KsefSessionInvoiceStatusResponse(
            ksefNumber = "KSeF-99",
            invoiceNumber = invoice.invoiceNumber,
            status = KsefStatusInfo(code = 200, description = "OK"),
            permanentStorageDate = null,
        )
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { ksefService.persistSessionStatus(any(), any()) } returns Unit
        coEvery { ksefService.sendInvoiceToKsef(invoice) } returns KsefSendInvoiceResponse(
            sessionReferenceNumber = "sess-1",
            invoiceReferenceNumber = "inv-ref-1",
            ksefNumber = "KSeF-99",
            invoiceNumber = invoice.invoiceNumber,
            sessionStatus = sessionStatus,
        )
        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertEquals(today, saved?.invoiceSendToClient)
        coVerify(exactly = 1) { invoiceService.updateKsefNumber(invoice.invoiceNumber!!, "KSeF-99", today) }
    }

    @ParameterizedTest
    @CsvSource(
        "2025-05-15T10:01:00Z, 2025-05-15",
        "2025-12-31, 2025-12-31",
    )
    fun `parseKsefPermanentStorageDate extracts local date from KSeF timestamp`(
        ksefDate: String,
        expected: String,
    ) {
        assertEquals(LocalDate.parse(expected), parseKsefPermanentStorageDate(ksefDate))
    }

    @Test
    fun `KSeF failure keeps the saved invoice and does not attach a ksef number`() = runBlocking {
        val invoice = sampleVatInvoice()
        val errors = mutableListOf<com.kontenery.data.utils.errors.ErrorMessage>()
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { ksefService.sendInvoiceToKsef(invoice) } throws KsefException("KSeF invoice processing failed: 450")

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, errors)

        assertNull(saved)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is InvoiceErrorMessage)
        coVerify(exactly = 1) { invoiceService.saveInvoiceWithErrors(true, invoice, any()) }
        coVerify(exactly = 0) { invoiceService.updateKsefNumber(any(), any(), any()) }
    }

    @Test
    fun `KSeF failure propagates when error list is null`() {
        val invoice = sampleVatInvoice()
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { ksefService.sendInvoiceToKsef(invoice) } throws KsefException("processing failed")

        assertThrows(KsefException::class.java) {
            runBlocking { saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, null) }
        }
    }

    @Test
    fun `returns null when save fails`() = runBlocking {
        val invoice = sampleNonVatInvoice()
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceService.saveInvoiceWithErrors(false, invoice, any()) } returns null

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertNull(saved)
    }

    @Test
    fun `PERIODIC with client skips KSeF when document already exists`() = runBlocking {
        val client = com.kontenery.data.Client(id = 65L, isActive = true)
        val base = sampleVatInvoice()
        val invoice = base.copy(
            type = com.kontenery.data.utils.InvoiceType.PERIODIC.name,
            customer = (base.customer as com.kontenery.data.invoice.Subject.Customer).copy(client = client),
        )
        val errors = mutableListOf<com.kontenery.data.utils.errors.ErrorMessage>()
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery {
            invoiceService.hasPeriodicDocumentForClient(65L, invoice.invoiceDate!!, true)
        } returns true

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, errors)

        assertNull(saved)
        assertEquals(1, errors.size)
        assertTrue(errors.single() is InvoiceErrorMessage)
        coVerify(exactly = 0) { ksefService.sendInvoiceToKsef(any()) }
        coVerify(exactly = 0) { invoiceService.saveInvoiceWithErrors(any(), any(), any()) }
    }

    @Test
    fun `already persisted PERIODIC invoice is not blocked by duplicate check`() = runBlocking {
        val client = com.kontenery.data.Client(id = 65L, isActive = true)
        val base = sampleVatInvoice()
        val invoice = base.copy(
            type = com.kontenery.data.utils.InvoiceType.PERIODIC.name,
            customer = (base.customer as com.kontenery.data.invoice.Subject.Customer).copy(client = client),
        )
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceService.getInvoiceByNumber(invoice.invoiceNumber!!) } returns invoice
        coEvery { ksefService.isInvoiceRegisteredInKsef(invoice.invoiceNumber!!) } returns KsefInvoiceRegisteredResponse(
            invoiceNumber = invoice.invoiceNumber!!,
            registered = false,
        )
        coEvery { ksefService.sendInvoiceToKsef(invoice) } returns KsefSendInvoiceResponse(
            sessionReferenceNumber = "sess-1",
            invoiceReferenceNumber = "inv-ref-1",
            ksefNumber = "KSeF-1",
            invoiceNumber = invoice.invoiceNumber,
            sessionStatus = KsefSessionInvoiceStatusResponse(
                ksefNumber = "KSeF-1",
                invoiceNumber = invoice.invoiceNumber,
                status = KsefStatusInfo(code = 200, description = "OK"),
                permanentStorageDate = "2025-05-15T10:01:00Z",
            ),
        )
        coEvery { ksefService.persistSessionStatus(any(), any()) } returns Unit

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertEquals("KSeF-1", saved?.ksefNumber)
        coVerify(exactly = 0) { invoiceService.hasPeriodicDocumentForClient(any(), any(), any()) }
        coVerify(exactly = 0) { invoiceService.saveInvoiceWithErrors(any(), any(), any()) }
        coVerify(exactly = 1) { ksefService.sendInvoiceToKsef(invoice) }
        coVerify(exactly = 1) { invoiceService.updateKsefNumber(invoice.invoiceNumber!!, "KSeF-1", any()) }
    }

    @Test
    fun `OTHER VAT invoice is saved even when a periodic document already exists for that date`() = runBlocking {
        val client = com.kontenery.data.Client(id = 5L, isActive = true)
        val base = sampleVatInvoice()
        val invoice = base.copy(
            invoiceNumber = "1/1/2027",
            invoiceDate = LocalDate(2026, 12, 31),
            type = com.kontenery.data.utils.InvoiceType.OTHER.name,
            customer = (base.customer as com.kontenery.data.invoice.Subject.Customer).copy(client = client),
        )
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery {
            invoiceService.hasPeriodicDocumentForClient(5L, LocalDate(2026, 12, 31), true)
        } returns true
        coEvery { ksefService.sendInvoiceToKsef(invoice) } returns KsefSendInvoiceResponse(
            sessionReferenceNumber = "sess-other",
            invoiceReferenceNumber = "inv-ref-other",
            ksefNumber = "KSeF-OTHER",
            invoiceNumber = invoice.invoiceNumber,
            sessionStatus = KsefSessionInvoiceStatusResponse(
                ksefNumber = "KSeF-OTHER",
                invoiceNumber = invoice.invoiceNumber,
                status = KsefStatusInfo(code = 200, description = "OK"),
                permanentStorageDate = "2027-01-01T10:01:00Z",
            ),
        )
        coEvery { ksefService.persistSessionStatus(any(), any()) } returns Unit

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertEquals("KSeF-OTHER", saved?.ksefNumber)
        coVerify(exactly = 0) { invoiceService.hasPeriodicDocumentForClient(any(), any(), any()) }
        coVerify(exactly = 1) { invoiceService.saveInvoiceWithErrors(true, invoice, any()) }
        coVerify(exactly = 1) { ksefService.sendInvoiceToKsef(invoice) }
    }

    @Test
    fun `already persisted invoice found in KSeF is not sent again`() = runBlocking {
        val invoice = sampleVatInvoice()
        val invoiceService = mockInvoiceService()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceService.getInvoiceByNumber(invoice.invoiceNumber!!) } returns invoice
        coEvery { ksefService.isInvoiceRegisteredInKsef(invoice.invoiceNumber!!) } returns KsefInvoiceRegisteredResponse(
            invoiceNumber = invoice.invoiceNumber!!,
            registered = true,
            ksefNumber = "KSeF-EXISTING",
            permanentStorageDate = "2025-05-15T10:01:00Z",
        )

        val saved = saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf())

        assertEquals("KSeF-EXISTING", saved?.ksefNumber)
        coVerify(exactly = 0) { ksefService.sendInvoiceToKsef(any()) }
        coVerify(exactly = 0) { invoiceService.saveInvoiceWithErrors(any(), any(), any()) }
        coVerify(exactly = 1) {
            invoiceService.updateKsefNumber(invoice.invoiceNumber!!, "KSeF-EXISTING", LocalDate(2025, 5, 15))
        }
    }
}
