package com.kontenery.service.impl

import com.kontenery.data.ksef.KsefSessionInvoiceStatus
import com.kontenery.ksef.dto.KsefInvoiceMetadata
import com.kontenery.ksef.dto.KsefSessionInvoiceStatusResponse
import com.kontenery.ksef.service.KsefService
import com.kontenery.repository.BillRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.data.invoice.InvoiceSend
import com.kontenery.repository.KsefSessionInvoiceStatusRepo
import com.kontenery.service.PrintService
import com.kontenery.testfixtures.sampleVatInvoice
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InvoiceDeliveryStatusServiceImplTest {

    private val period = LocalDate(2026, 12, 2)

    @Test
    fun `writes ksef number when database invoice has none`() = runBlocking {
        val invoice = sampleVatInvoice(invoiceNumber = "1/12/2026").copy(
            invoiceDate = LocalDate(2026, 12, 1),
            ksefNumber = null,
            invoiceSendToClient = null,
        )
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()
        val statusSlot = slot<KsefSessionInvoiceStatusResponse>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns listOf(invoice)
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns listOf(
            KsefInvoiceMetadata(
                ksefNumber = "KSEF-1",
                invoiceNumber = "1/12/2026",
                permanentStorageDate = "2026-12-01T10:00:00Z",
            ),
        )
        coEvery { invoiceRepo.updateKsefNumber("1/12/2026", "KSEF-1") } returns true
        coEvery { statusRepo.save("1/12/2026", capture(statusSlot)) } returns KsefSessionInvoiceStatus(
            invoiceId = 1,
            invoiceNumber = "1/12/2026",
            ksefNumber = "KSEF-1",
        )

        val report = service(invoiceRepo, billRepo, ksefService, statusRepo).reconcile(period)
        val item = report.items.single()

        assertEquals(1, report.ksefNumberUpdated)
        assertEquals(1, report.inKsef)
        assertEquals(0, report.missingInKsef)
        assertEquals(0, report.sentToClient)
        assertEquals(1, report.notSentToClient)
        assertTrue(item.inDatabase)
        assertTrue(item.inKsef)
        assertTrue(item.ksefNumberUpdated)
        assertEquals("KSEF-1", item.ksefNumber)
        assertFalse(item.sentToClient)
        assertEquals("KSEF-1", statusSlot.captured.ksefNumber)
        assertEquals("2026-12-01T10:00:00Z", statusSlot.captured.permanentStorageDate)
    }

    @Test
    fun `keeps matching ksef number and reports client send date`() = runBlocking {
        val sentOn = LocalDate(2026, 12, 3)
        val invoice = sampleVatInvoice(invoiceNumber = "2/12/2026").copy(
            ksefNumber = "KSEF-2",
            invoiceSendToClient = sentOn,
        )
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns listOf(invoice)
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns listOf(
            KsefInvoiceMetadata(ksefNumber = "KSEF-2", invoiceNumber = "2/12/2026"),
        )

        val report = service(invoiceRepo, billRepo, ksefService, statusRepo).reconcile(period)

        assertEquals(0, report.ksefNumberUpdated)
        assertEquals(1, report.sentToClient)
        assertEquals(sentOn, report.items.single().sentToClientOn)
        coVerify(exactly = 0) { invoiceRepo.updateKsefNumber(any(), any()) }
        coVerify(exactly = 0) { statusRepo.save(any(), any()) }
    }

    @Test
    fun `reports ksef invoice missing from database and bill without ksef`() = runBlocking {
        val bill = sampleVatInvoice(invoiceNumber = "3/12/2026r", vatApply = false).copy(
            invoiceSendToClient = LocalDate(2026, 12, 4),
        )
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()
        val printService = mockk<PrintService>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns listOf(bill)
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns listOf(
            KsefInvoiceMetadata(ksefNumber = "KSEF-9", invoiceNumber = "9/12/2026"),
        )

        val report = service(invoiceRepo, billRepo, ksefService, statusRepo, printService).reconcile(period)
        val byNumber = report.items.associateBy { it.invoiceNumber }

        assertEquals(1, report.missingInDatabase)
        assertEquals(0, report.missingInKsef)
        assertEquals(1, report.inDatabase)
        assertFalse(byNumber.getValue("3/12/2026r").ksefApplicable)
        assertTrue(byNumber.getValue("3/12/2026r").sentToClient)
        assertFalse(byNumber.getValue("9/12/2026").inDatabase)
        assertTrue(byNumber.getValue("9/12/2026").inKsef)
        assertEquals("KSEF-9", byNumber.getValue("9/12/2026").ksefNumber)
        coVerify(exactly = 0) { invoiceRepo.updateKsefNumber(any(), any()) }
        coVerify(exactly = 0) { printService.sendInvoiceAgain(any()) }
    }

    @Test
    fun `sends outgoing mail for a bill that has no send date`() = runBlocking {
        val bill = sampleVatInvoice(invoiceNumber = "6/12/2026r", vatApply = false).copy(
            invoiceSendToClient = null,
        )
        val confirmedOn = LocalDate(2026, 12, 5)
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()
        val printService = mockk<PrintService>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns listOf(bill)
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns emptyList()
        coEvery { printService.sendInvoiceAgain(bill) } returns InvoiceSend(invoiceNumber = bill.invoiceNumber)
        coEvery { billRepo.getBillByNumber("6/12/2026r") } returns bill.copy(invoiceSendToClient = confirmedOn)

        val item = service(invoiceRepo, billRepo, ksefService, statusRepo, printService)
            .reconcile(period)
            .items
            .single()

        assertFalse(item.ksefApplicable)
        assertTrue(item.inDatabase)
        assertTrue(item.mailDispatched)
        assertTrue(item.sentToClient)
        assertEquals(confirmedOn, item.sentToClientOn)
        assertEquals(null, item.mailError)
        coVerify(exactly = 1) { printService.sendInvoiceAgain(bill) }
    }

    @Test
    fun `keeps bill unsent when outgoing mail fails`() = runBlocking {
        val bill = sampleVatInvoice(invoiceNumber = "7/12/2026r", vatApply = false).copy(
            invoiceSendToClient = null,
        )
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()
        val printService = mockk<PrintService>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns listOf(bill)
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns emptyList()
        coEvery { printService.sendInvoiceAgain(any()) } throws IllegalStateException("smtp down")

        val report = service(invoiceRepo, billRepo, ksefService, statusRepo, printService).reconcile(period)
        val item = report.items.single()

        assertEquals(1, report.notSentToClient)
        assertFalse(item.sentToClient)
        assertFalse(item.mailDispatched)
        assertEquals("smtp down", item.mailError)
        coVerify(exactly = 0) { billRepo.getBillByNumber(any()) }
    }

    @Test
    fun `replaces database ksef number when ksef has a different one`() = runBlocking {
        val invoice = sampleVatInvoice(invoiceNumber = "4/12/2026").copy(ksefNumber = "OLD")
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns listOf(invoice)
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns listOf(
            KsefInvoiceMetadata(ksefNumber = "NEW", invoiceNumber = "4/12/2026"),
        )
        coEvery { invoiceRepo.updateKsefNumber("4/12/2026", "NEW") } returns true
        coEvery { statusRepo.save(any(), any()) } returns KsefSessionInvoiceStatus(invoiceId = 4)

        val item = service(invoiceRepo, billRepo, ksefService, statusRepo).reconcile(period).items.single()

        assertTrue(item.ksefNumberUpdated)
        assertEquals("NEW", item.ksefNumber)
        coVerify(exactly = 1) { invoiceRepo.updateKsefNumber("4/12/2026", "NEW") }
    }

    @Test
    fun `vat invoice absent from ksef stays missing and keeps stored number`() = runBlocking {
        val invoice = sampleVatInvoice(invoiceNumber = "5/12/2026").copy(ksefNumber = "ALREADY")
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val statusRepo = mockk<KsefSessionInvoiceStatusRepo>()

        coEvery { invoiceRepo.getInvoicesForDate(any(), any(), any(), any()) } returns listOf(invoice)
        coEvery { billRepo.getBillForDate(any(), any(), any(), any()) } returns emptyList()
        coEvery { ksefService.listInvoiceMetadataForMonth(2026, 12, "Subject1") } returns emptyList()

        val report = service(invoiceRepo, billRepo, ksefService, statusRepo).reconcile(period)
        val item = report.items.single()

        assertEquals(1, report.missingInKsef)
        assertFalse(item.inKsef)
        assertEquals("ALREADY", item.ksefNumber)
        assertFalse(item.ksefNumberUpdated)
        coVerify(exactly = 0) { invoiceRepo.updateKsefNumber(any(), any()) }
    }

    private fun service(
        invoiceRepo: InvoiceRepo,
        billRepo: BillRepo,
        ksefService: KsefService,
        statusRepo: KsefSessionInvoiceStatusRepo,
        printService: PrintService = mockk(relaxed = true),
    ) = InvoiceDeliveryStatusServiceImpl(
        invoiceRepo,
        billRepo,
        ksefService,
        statusRepo,
        printService,
        mailConfirmAttempts = 1,
        mailConfirmDelayMs = 0,
    )
}
