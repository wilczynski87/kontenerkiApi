package com.kontenery.service.impl

import com.kontenery.data.dto.IssuedCopy
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.invoice.InvoiceSend
import com.kontenery.data.utils.now
import com.kontenery.ksef.dto.KsefSendInvoiceResponse
import com.kontenery.ksef.exception.KsefException
import com.kontenery.ksef.service.KsefService
import com.kontenery.repository.BillRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.service.PrintService
import com.kontenery.testfixtures.sampleVatInvoice
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DuplicateInvoiceCorrectionTest {

    private val december = LocalDate(2026, 12, 2)
    private val monthStart = LocalDate(2026, 12, 1)
    private val monthEnd = LocalDate(2026, 12, 31)

    @Test
    fun `surplus copies are the later identical periodic documents`() {
        val kept = copy(id = 10, clientId = 15, number = "25/12/2026", gross = "1275.51", on = december)
        val later = copy(id = 11, clientId = 15, number = "26/12/2026", gross = "1275.51", on = december)
        val otherAmount = copy(id = 12, clientId = 16, number = "27/11/2026", gross = "6042.23", on = LocalDate(2026, 11, 6))
        val single = copy(id = 13, clientId = 1, number = "1/12/2026", gross = "350.00", on = december)
        val third = copy(id = 14, clientId = 15, number = "27/12/2026", gross = "1275.51", on = december)

        val surplus = surplusCopies(listOf(later, single, otherAmount, third, kept)) { it.priceWithVatSum }

        assertEquals(listOf("26/12/2026", "27/12/2026"), surplus.map { it.invoice.invoiceNumber })
    }

    @Test
    fun `same client and gross in another month is not a duplicate`() {
        val november = copy(id = 1, clientId = 47, number = "16/11/2026", gross = "3318.48", on = LocalDate(2026, 11, 1))
        val decemberCopy = copy(id = 2, clientId = 47, number = "20/12/2026", gross = "3318.48", on = december)

        assertEquals(emptyList<String>(), surplusCopies(listOf(november, decemberCopy)) { it.priceWithVatSum }.map { it.invoice.invoiceNumber })
    }

    @Test
    fun `different gross amounts for the same client stay untouched`() {
        val rent = copy(id = 1, clientId = 16, number = "25/11/2026", gross = "1275.51", on = LocalDate(2026, 11, 1))
        val other = copy(id = 2, clientId = 16, number = "27/11/2026", gross = "6042.23", on = LocalDate(2026, 11, 6))

        assertEquals(emptyList<String>(), surplusCopies(listOf(rent, other)) { it.priceWithVatSum }.map { it.invoice.invoiceNumber })
    }

    @Test
    fun `non periodic blank gross and invoices without a client are ignored`() {
        val custom = copy(id = 1, clientId = 15, number = "1/12/2026", gross = "100.00", on = december).let {
            it.copy(invoice = it.invoice.copy(type = "OTHER"))
        }
        val noClient = copy(id = 2, clientId = null, number = "2/12/2026", gross = "100.00", on = december)
        val blankGross = copy(id = 3, clientId = 15, number = "3/12/2026", gross = " ", on = december)

        assertEquals(emptyList<IssuedCopy>(), surplusCopies(listOf(custom, noClient, blankGross, blankGross.copy(id = 4))) { it.priceWithVatSum })
    }

    @Test
    fun `sends one zeroing correction and removes only the later bill`() = runBlocking {
        val kept = issued("11/12/2026", id = 529, clientId = 20)
        val duplicate = issued("12/12/2026", id = 530, clientId = 20, ksefNumber = "KSEF-DUP")
        val keptBill = bill("9/12/2026r", id = 406, clientId = 36)
        val duplicateBill = bill("10/12/2026r", id = 407, clientId = 36)
        val invoiceRepo = mockk<InvoiceRepo>()
        val billRepo = mockk<BillRepo>()
        val ksefService = mockk<KsefService>()
        val printService = mockk<PrintService>()
        val saved = slot<Invoice>()
        val xml = slot<String>()
        val mailed = slot<Invoice>()
        val today = LocalDate.now()
        val correctionNumber = "K1/${today.monthNumber}/${today.year}"

        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(duplicate, kept)
        coEvery { billRepo.listIssuedBills(monthStart, monthEnd) } returns listOf(duplicateBill, keptBill)
        coEvery { invoiceRepo.findInvoiceByTitle("Korekta do zera 12/12/2026") } returns null
        coEvery { invoiceRepo.getInvoiceByNumber(any()) } returns null
        coEvery { invoiceRepo.saveInvoice(capture(saved)) } answers { saved.captured }
        coEvery { ksefService.sendFa3Xml(correctionNumber, capture(xml)) } returns sent("KSEF-KOR")
        coEvery { invoiceRepo.updateKsefNumber(correctionNumber, "KSEF-KOR") } returns true
        coEvery { printService.sendInvoiceAgain(capture(mailed)) } returns InvoiceSend()
        coEvery { billRepo.deleteBill("10/12/2026r") } returns true

        val report = service(invoiceRepo, billRepo, ksefService, printService).correctDuplicates(december)
        val result = report.invoiceCorrections.single()

        assertEquals("sent", result.status)
        assertEquals("12/12/2026", result.duplicateNumber)
        assertEquals(correctionNumber, result.correctionNumber)
        assertEquals("KSEF-KOR", result.ksefNumber)
        assertNull(result.detail)
        assertEquals(listOf("10/12/2026r"), report.removedBills)
        assertEquals("CORRECTION", saved.captured.type)
        assertEquals("Korekta do zera 12/12/2026", saved.captured.invoiceTitle)
        assertEquals("-123.00", saved.captured.priceWithVatSum)
        assertEquals("-100.00", saved.captured.priceSum)
        assertEquals("-23.00", saved.captured.vatAmountSum)
        assertEquals("-100.00", saved.captured.products.single().price)
        assertNull(saved.captured.ksefNumber)
        assertTrue(xml.captured.contains("<RodzajFaktury>KOR</RodzajFaktury>"))
        assertTrue(xml.captured.contains("<NrFaKorygowanej>12/12/2026</NrFaKorygowanej>"))
        assertTrue(xml.captured.contains("<NrKSeFFaKorygowanej>KSEF-DUP</NrKSeFFaKorygowanej>"))
        assertTrue(xml.captured.contains("<P_15>-123.00</P_15>"))
        assertEquals("KSEF-KOR", mailed.captured.ksefNumber)
        coVerify(exactly = 0) { billRepo.deleteBill("9/12/2026r") }
        coVerify(exactly = 1) { ksefService.sendFa3Xml(any(), any()) }
    }

    @Test
    fun `does not send again when the correction already has a KSeF number`() = runBlocking {
        val duplicate = issued("12/12/2026", id = 530, clientId = 20, ksefNumber = "KSEF-DUP")
        val invoiceRepo = mockk<InvoiceRepo>()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(
            issued("11/12/2026", id = 529, clientId = 20),
            duplicate,
        )
        coEvery { invoiceRepo.findInvoiceByTitle("Korekta do zera 12/12/2026") } returns Invoice(
            invoiceNumber = "K1/12/2026",
            ksefNumber = "KSEF-KOR",
        )

        val report = service(invoiceRepo, mockk(relaxed = true), ksefService, mockk(relaxed = true)).correctDuplicates(december)
        val result = report.invoiceCorrections.single()

        assertEquals("alreadyCorrected", result.status)
        assertEquals("K1/12/2026", result.correctionNumber)
        assertEquals("KSEF-KOR", result.ksefNumber)
        coVerify(exactly = 0) { invoiceRepo.saveInvoice(any()) }
        coVerify(exactly = 0) { ksefService.sendFa3Xml(any(), any()) }
    }

    @Test
    fun `retries a saved correction that KSeF has not numbered yet`() = runBlocking {
        val duplicate = issued("12/12/2026", id = 530, clientId = 20, ksefNumber = "KSEF-DUP")
        val draft = Invoice(invoiceNumber = "K4/12/2026", invoiceDate = december, ksefNumber = null)
        val invoiceRepo = mockk<InvoiceRepo>()
        val ksefService = mockk<KsefService>()
        val printService = mockk<PrintService>()
        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(
            issued("11/12/2026", id = 529, clientId = 20),
            duplicate,
        )
        coEvery { invoiceRepo.findInvoiceByTitle("Korekta do zera 12/12/2026") } returns draft
        coEvery { ksefService.sendFa3Xml("K4/12/2026", any()) } returns sent("KSEF-RETRY")
        coEvery { invoiceRepo.updateKsefNumber("K4/12/2026", "KSEF-RETRY") } returns true
        coEvery { printService.sendInvoiceAgain(any()) } returns InvoiceSend()

        val result = service(invoiceRepo, emptyBills(), ksefService, printService)
            .correctDuplicates(december)
            .invoiceCorrections
            .single()

        assertEquals("sent", result.status)
        assertEquals("K4/12/2026", result.correctionNumber)
        assertEquals("KSEF-RETRY", result.ksefNumber)
        coVerify(exactly = 0) { invoiceRepo.saveInvoice(any()) }
    }

    @Test
    fun `does not save a correction when the duplicate has no KSeF number`() = runBlocking {
        val invoiceRepo = mockk<InvoiceRepo>()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(
            issued("11/12/2026", id = 529, clientId = 20),
            issued("12/12/2026", id = 530, clientId = 20, ksefNumber = null),
        )
        coEvery { invoiceRepo.findInvoiceByTitle(any()) } returns null

        val result = service(invoiceRepo, emptyBills(), ksefService, mockk())
            .correctDuplicates(december)
            .invoiceCorrections
            .single()

        assertEquals("failed", result.status)
        assertEquals("Duplikat nie ma numeru KSeF", result.detail)
        coVerify(exactly = 0) { invoiceRepo.saveInvoice(any()) }
        coVerify(exactly = 0) { ksefService.sendFa3Xml(any(), any()) }
    }

    @Test
    fun `keeps the draft when KSeF rejects the correction`() = runBlocking {
        val invoiceRepo = mockk<InvoiceRepo>()
        val ksefService = mockk<KsefService>()
        val printService = mockk<PrintService>()
        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(
            issued("11/12/2026", id = 529, clientId = 20),
            issued("12/12/2026", id = 530, clientId = 20, ksefNumber = "KSEF-DUP"),
        )
        coEvery { invoiceRepo.findInvoiceByTitle(any()) } returns null
        coEvery { invoiceRepo.getInvoiceByNumber(any()) } returns null
        coEvery { invoiceRepo.saveInvoice(any()) } answers { firstArg() }
        coEvery { ksefService.sendFa3Xml(any(), any()) } throws KsefException("odrzucona")

        val result = service(invoiceRepo, emptyBills(), ksefService, printService)
            .correctDuplicates(december)
            .invoiceCorrections
            .single()

        assertEquals("failed", result.status)
        assertEquals("odrzucona", result.detail)
        coVerify(exactly = 1) { invoiceRepo.saveInvoice(any()) }
        coVerify(exactly = 0) { invoiceRepo.updateKsefNumber(any(), any(), any()) }
        coVerify(exactly = 0) { printService.sendInvoiceAgain(any()) }
    }

    @Test
    fun `does not store a KSeF number when the response has none`() = runBlocking {
        val invoiceRepo = mockk<InvoiceRepo>()
        val printService = mockk<PrintService>()
        val ksefService = mockk<KsefService>()
        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(
            issued("11/12/2026", id = 529, clientId = 20),
            issued("12/12/2026", id = 530, clientId = 20, ksefNumber = "KSEF-DUP"),
        )
        coEvery { invoiceRepo.findInvoiceByTitle(any()) } returns null
        coEvery { invoiceRepo.getInvoiceByNumber(any()) } returns null
        coEvery { invoiceRepo.saveInvoice(any()) } answers { firstArg() }
        coEvery { ksefService.sendFa3Xml(any(), any()) } returns sent(ksefNumber = " ")

        val result = service(invoiceRepo, emptyBills(), ksefService, printService)
            .correctDuplicates(december)
            .invoiceCorrections
            .single()

        assertEquals("failed", result.status)
        assertEquals("KSeF nie nadał numeru korekty", result.detail)
        coVerify(exactly = 0) { invoiceRepo.updateKsefNumber(any(), any(), any()) }
        coVerify(exactly = 0) { printService.sendInvoiceAgain(any()) }
    }

    @Test
    fun `reports a mail failure after the correction is in KSeF`() = runBlocking {
        val invoiceRepo = mockk<InvoiceRepo>()
        val ksefService = mockk<KsefService>()
        val printService = mockk<PrintService>()
        coEvery { invoiceRepo.listIssuedInvoices(monthStart, monthEnd) } returns listOf(
            issued("11/12/2026", id = 529, clientId = 20),
            issued("12/12/2026", id = 530, clientId = 20, ksefNumber = "KSEF-DUP"),
        )
        coEvery { invoiceRepo.findInvoiceByTitle(any()) } returns null
        coEvery { invoiceRepo.getInvoiceByNumber(any()) } returns null
        coEvery { invoiceRepo.saveInvoice(any()) } answers { firstArg() }
        coEvery { ksefService.sendFa3Xml(any(), any()) } returns sent("KSEF-KOR")
        coEvery { invoiceRepo.updateKsefNumber(any(), "KSEF-KOR") } returns true
        coEvery { printService.sendInvoiceAgain(any()) } throws IllegalStateException("mail down")

        val result = service(invoiceRepo, emptyBills(), ksefService, printService)
            .correctDuplicates(december)
            .invoiceCorrections
            .single()

        assertEquals("sent", result.status)
        assertEquals("KSEF-KOR", result.ksefNumber)
        assertEquals("mail down", result.detail)
    }

    private fun service(
        invoiceRepo: InvoiceRepo,
        billRepo: BillRepo,
        ksefService: KsefService,
        printService: PrintService,
    ) = DuplicateInvoiceCorrectionServiceImpl(invoiceRepo, billRepo, ksefService, printService)

    private fun emptyBills(): BillRepo = mockk<BillRepo>().also {
        coEvery { it.listIssuedBills(any(), any()) } returns emptyList()
    }

    private fun sent(ksefNumber: String?) = KsefSendInvoiceResponse(
        sessionReferenceNumber = "session",
        invoiceReferenceNumber = "invoice",
        ksefNumber = ksefNumber,
    )

    private fun issued(
        number: String,
        id: Long,
        clientId: Long,
        ksefNumber: String? = "KSEF-KEEP",
    ) = IssuedCopy(
        id = id,
        clientId = clientId,
        invoice = sampleVatInvoice(number).copy(
            invoiceDate = december,
            type = "PERIODIC",
            ksefNumber = ksefNumber,
        ),
    )

    private fun bill(number: String, id: Long, clientId: Long) = IssuedCopy(
        id = id,
        clientId = clientId,
        invoice = Invoice(
            invoiceNumber = number,
            invoiceDate = december,
            priceSum = "400.00",
            type = "PERIODIC",
        ),
    )

    private fun copy(
        id: Long,
        clientId: Long?,
        number: String,
        gross: String,
        on: LocalDate,
    ) = IssuedCopy(
        id = id,
        clientId = clientId,
        invoice = Invoice(
            invoiceNumber = number,
            invoiceDate = on,
            priceWithVatSum = gross,
            type = "PERIODIC",
        ),
    )
}
