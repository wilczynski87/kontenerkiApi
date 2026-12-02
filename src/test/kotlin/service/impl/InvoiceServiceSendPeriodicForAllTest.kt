package com.kontenery.service.impl

import com.kontenery.data.Client
import com.kontenery.data.ClientCompanyData
import com.kontenery.data.invoice.InvoiceSend
import com.kontenery.data.utils.InvoiceType
import com.kontenery.data.utils.errors.InvoiceErrorMessage
import com.kontenery.ksef.dto.KsefInvoiceRegisteredResponse
import com.kontenery.ksef.dto.KsefSendInvoiceResponse
import com.kontenery.ksef.service.KsefService
import com.kontenery.repository.BillRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.service.ClientService
import com.kontenery.service.PrintService
import com.kontenery.testfixtures.sampleVatInvoice
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.rmi.ServerException

class InvoiceServiceSendPeriodicForAllTest {

    private lateinit var invoiceRepo: InvoiceRepo
    private lateinit var billRepo: BillRepo
    private lateinit var clientService: ClientService
    private lateinit var printService: PrintService
    private lateinit var ksefService: KsefService
    private lateinit var service: InvoiceServiceImpl

    private val period = LocalDate(2026, 8, 1)

    private val vatClient = Client(
        id = 21L,
        isActive = true,
        clientCompany = ClientCompanyData(name = "Aurora sp. z o.o.", needInvoice = true),
    )

    private val existingInvoice = sampleVatInvoice(invoiceNumber = "12/8/2026").copy(
        type = InvoiceType.PERIODIC.name,
        invoiceDate = period,
        vatApply = true,
        ksefNumber = "KSeF-EXISTING",
    )

    @BeforeEach
    fun setUp() {
        invoiceRepo = mockk()
        billRepo = mockk()
        clientService = mockk()
        printService = mockk(relaxUnitFun = true)
        ksefService = mockk()
        service = InvoiceServiceImpl(
            invoiceRepo = invoiceRepo,
            billRepo = billRepo,
            clientService = clientService,
            productService = mockk(),
            contractService = mockk(),
            printService = printService,
            ksefService = { ksefService },
        )
    }

    @Test
    fun `resends email when PERIODIC already exists`() = runBlocking {
        coEvery { clientService.getFilteredClients(true) } returns listOf(vatClient)
        coEvery {
            invoiceRepo.getInvoicesForClient(0, 100, 21L, any(), any())
        } returns listOf(existingInvoice)
        coEvery { printService.sendInvoiceAgain(existingInvoice) } returns InvoiceSend(
            invoiceNumber = existingInvoice.invoiceNumber,
        )

        val errors = service.sendPeriodicInvoicesForAll(period)

        assertEquals(emptyList<InvoiceErrorMessage>(), errors)
        coVerify(exactly = 1) { printService.sendInvoiceAgain(existingInvoice) }
        coVerify(exactly = 0) { printService.sendPeriodicInvoice(any()) }
    }

    @Test
    fun `existing periodic without ksef number is sent once and not inserted again`() = runBlocking {
        val pending = existingInvoice.copy(ksefNumber = null)
        coEvery { clientService.getFilteredClients(true) } returns listOf(vatClient)
        coEvery { invoiceRepo.getInvoicesForClient(0, 100, 21L, any(), any()) } returns listOf(pending)
        coEvery { invoiceRepo.getInvoiceByNumber("12/8/2026") } returns pending
        coEvery { ksefService.isInvoiceRegisteredInKsef("12/8/2026") } returns KsefInvoiceRegisteredResponse(
            invoiceNumber = "12/8/2026",
            registered = false,
        )
        coEvery { ksefService.sendInvoiceToKsef(pending) } returns KsefSendInvoiceResponse(
            sessionReferenceNumber = "sess",
            invoiceReferenceNumber = "inv",
            ksefNumber = "KSeF-NEW",
            invoiceNumber = "12/8/2026",
        )
        coEvery { invoiceRepo.updateKsefNumber("12/8/2026", "KSeF-NEW", any()) } returns true
        coEvery { printService.sendPeriodicInvoice(any()) } returns Unit

        val errors = service.sendPeriodicInvoicesForAll(period)

        assertEquals(emptyList<InvoiceErrorMessage>(), errors)
        coVerify(exactly = 1) { ksefService.sendInvoiceToKsef(pending) }
        coVerify(exactly = 0) { invoiceRepo.saveInvoice(any()) }
        val mailed = slot<com.kontenery.data.invoice.Invoice>()
        coVerify(exactly = 1) { printService.sendPeriodicInvoice(capture(mailed)) }
        assertEquals("KSeF-NEW", mailed.captured.ksefNumber)
    }

    @Test
    fun `existing periodic already in KSeF is not sent to KSeF again`() = runBlocking {
        val pending = existingInvoice.copy(ksefNumber = null)
        coEvery { clientService.getFilteredClients(true) } returns listOf(vatClient)
        coEvery { invoiceRepo.getInvoicesForClient(0, 100, 21L, any(), any()) } returns listOf(pending)
        coEvery { invoiceRepo.getInvoiceByNumber("12/8/2026") } returns pending
        coEvery { ksefService.isInvoiceRegisteredInKsef("12/8/2026") } returns KsefInvoiceRegisteredResponse(
            invoiceNumber = "12/8/2026",
            registered = true,
            ksefNumber = "KSeF-ALREADY",
        )
        coEvery { invoiceRepo.updateKsefNumber("12/8/2026", "KSeF-ALREADY", null) } returns true
        coEvery { printService.sendPeriodicInvoice(any()) } returns Unit

        val errors = service.sendPeriodicInvoicesForAll(period)

        assertEquals(emptyList<InvoiceErrorMessage>(), errors)
        coVerify(exactly = 0) { ksefService.sendInvoiceToKsef(any()) }
        coVerify(exactly = 0) { invoiceRepo.saveInvoice(any()) }
        coVerify(exactly = 1) { invoiceRepo.updateKsefNumber("12/8/2026", "KSeF-ALREADY", null) }
    }

    @Test
    fun `returns mail error when resend fails`() = runBlocking {
        coEvery { clientService.getFilteredClients(true) } returns listOf(vatClient)
        coEvery {
            invoiceRepo.getInvoicesForClient(0, 100, 21L, any(), any())
        } returns listOf(existingInvoice)
        coEvery { printService.sendInvoiceAgain(existingInvoice) } throws ServerException("mail down")

        val errors = service.sendPeriodicInvoicesForAll(period)

        assertEquals(1, errors.size)
        assertTrue(errors.first().message?.contains("mail down") == true)
    }

    @Test
    fun `returns accumulated errors when later client throws`() = runBlocking {
        val secondClient = vatClient.copy(id = 22L)

        coEvery { clientService.getFilteredClients(true) } returns listOf(vatClient, secondClient)
        coEvery {
            invoiceRepo.getInvoicesForClient(0, 100, 21L, any(), any())
        } returns listOf(existingInvoice)
        coEvery { printService.sendInvoiceAgain(existingInvoice) } throws ServerException("partial")
        coEvery {
            invoiceRepo.getInvoicesForClient(0, 100, 22L, any(), any())
        } throws RuntimeException("unexpected loop failure")

        val errors = service.sendPeriodicInvoicesForAll(period)

        assertEquals(1, errors.size)
        assertTrue(errors.first().message?.contains("partial") == true)
    }
}
