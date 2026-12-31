package com.kontenery.service.impl

import com.kontenery.data.Client
import com.kontenery.data.ClientPersonalData
import com.kontenery.data.Contract
import com.kontenery.data.Product
import com.kontenery.data.dto.PriceIncreaseMailPreview
import com.kontenery.data.dto.PriceIncreaseMailRequest
import com.kontenery.data.dto.PriceIncreaseMailSendResponse
import com.kontenery.data.utils.now
import com.kontenery.service.ClientService
import com.kontenery.service.ContractService
import com.kontenery.service.PrintService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal

class PriceIncreaseServiceImplTest {

    private val clientService = mockk<ClientService>()
    private val contractService = mockk<ContractService>()
    private val printService = mockk<PrintService>()
    private val service = PriceIncreaseServiceImpl(clientService, contractService, printService)

    @Test
    fun `send updates every active contract after mail success`() = runTest {
        stubClientAndContracts()
        coEvery { printService.sendPriceIncreaseMail(any()) } returns PriceIncreaseMailSendResponse(
            sentAt = "2026-12-31T08:00:00Z",
            recipient = "wilczynski87@gmail.com",
            greeting = "Witam Panie Patryku,",
        )
        coEvery { contractService.updateNetPrice(11, BigDecimal("103.50")) } returns contract(11, "103.50")
        coEvery { contractService.updateNetPrice(12, BigDecimal("207.00")) } returns contract(12, "207.00")

        val result = service.send(7, "3,5", "https://stat.gov.pl/inflacja")

        assertTrue(result.mailSent)
        assertEquals("Witam Panie Patryku,", result.greeting)
        assertEquals(2, result.contracts.size)
        assertTrue(result.contracts.all { it.updated })
        assertEquals("100,00", result.contracts[0].oldNet)
        assertEquals("103,50", result.contracts[0].newNet)
        coVerify(exactly = 1) { contractService.updateNetPrice(11, BigDecimal("103.50")) }
        coVerify(exactly = 1) { contractService.updateNetPrice(12, BigDecimal("207.00")) }
    }

    @Test
    fun `failed mail does not change contract rates`() = runTest {
        stubClientAndContracts()
        coEvery { printService.sendPriceIncreaseMail(any()) } throws IllegalStateException("Gmail down")

        val result = service.send(7, "3,5", "https://stat.gov.pl/inflacja")

        assertFalse(result.mailSent)
        assertTrue(result.contracts.none { it.updated })
        assertTrue(result.errors.any { it.contains("Mail nie został wysłany") })
        coVerify(exactly = 0) { contractService.updateNetPrice(any(), any()) }
    }

    @Test
    fun `preview returns greeting and both contracts`() = runTest {
        stubClientAndContracts()
        coEvery { printService.previewPriceIncreaseMail(any()) } returns PriceIncreaseMailPreview(
            greeting = "Witam Panie Patryku,",
            recipient = "wilczynski87@gmail.com",
            subject = "Podwyżka",
            html = "<p>Witam Panie Patryku,</p>",
        )

        val preview = service.preview(7, "3.5", "https://stat.gov.pl/inflacja")

        assertEquals("Witam Panie Patryku,", preview.greeting)
        assertEquals(2, preview.contracts.size)
        assertEquals("Kontener A1", preview.contracts[0].label)
        assertEquals(LocalDate.now().year, preview.year)
    }

    @Test
    fun `preview and send pass the current year to mail`() = runTest {
        stubClientAndContracts()
        val previewMail = slot<PriceIncreaseMailRequest>()
        val sendMail = slot<PriceIncreaseMailRequest>()
        coEvery { printService.previewPriceIncreaseMail(capture(previewMail)) } returns PriceIncreaseMailPreview(
            greeting = "Witam Panie Patryku,",
            recipient = "klient@example.com",
            subject = "Podwyżka",
            html = "<p>ok</p>",
        )
        coEvery { printService.sendPriceIncreaseMail(capture(sendMail)) } returns PriceIncreaseMailSendResponse(
            sentAt = "now",
            recipient = "klient@example.com",
            greeting = "Witam Panie Patryku,",
        )
        coEvery { contractService.updateNetPrice(any(), any()) } returns contract(11, "103.50")

        val currentYear = LocalDate.now().year
        val preview = service.preview(7, "3,5", "https://stat.gov.pl/inflacja")
        val sent = service.send(7, "3,5", "https://stat.gov.pl/inflacja")

        assertEquals(currentYear, preview.year)
        assertEquals(currentYear, previewMail.captured.year)
        assertEquals(currentYear, sent.year)
        assertEquals(currentYear, sendMail.captured.year)
    }

    @Test
    fun `preview fails when client has no active contracts`() = runTest {
        stubClientAndContracts()
        coEvery { contractService.getByClientId(7, true) } returns emptyList()

        val error = assertThrows<IllegalArgumentException> {
            service.preview(7, "3,5", "https://stat.gov.pl/inflacja")
        }

        assertEquals("Klient nie ma aktywnych umów", error.message)
        coVerify(exactly = 0) { printService.previewPriceIncreaseMail(any()) }
    }

    @Test
    fun `preview fails when an active contract has no net price`() = runTest {
        stubClientAndContracts()
        coEvery { contractService.getByClientId(7, true) } returns listOf(
            contract(11, "100.00", "Kontener A1").copy(netPrice = null),
        )

        val error = assertThrows<IllegalArgumentException> {
            service.preview(7, "3,5", "https://stat.gov.pl/inflacja")
        }

        assertTrue(error.message!!.contains("nie ma stawki netto"))
        coVerify(exactly = 0) { printService.previewPriceIncreaseMail(any()) }
    }

    @Test
    fun `preview fails when client has no email`() = runTest {
        coEvery { clientService.findClientById(7) } returns Client(
            id = 7,
            clientPrivate = ClientPersonalData(
                firstName = "Patryk",
                lastName = "Nowak",
                email = "  ",
            ),
        )
        coEvery { contractService.getByClientId(7, true) } returns listOf(
            contract(11, "100.00", "Kontener A1"),
        )

        val error = assertThrows<IllegalArgumentException> {
            service.preview(7, "3,5", "https://stat.gov.pl/inflacja")
        }

        assertEquals("Klient nie ma adresu email", error.message)
        coVerify(exactly = 0) { printService.previewPriceIncreaseMail(any()) }
    }

    @Test
    fun `send keeps mail success when one rate update fails`() = runTest {
        stubClientAndContracts()
        coEvery { printService.sendPriceIncreaseMail(any()) } returns PriceIncreaseMailSendResponse(
            sentAt = "now",
            recipient = "klient@example.com",
            greeting = "Witam Panie Patryku,",
        )
        coEvery { contractService.updateNetPrice(11, BigDecimal("103.50")) } returns contract(11, "103.50")
        coEvery { contractService.updateNetPrice(12, BigDecimal("207.00")) } throws IllegalStateException("db down")

        val result = service.send(7, "3,5", "https://stat.gov.pl/inflacja")

        assertTrue(result.mailSent)
        assertTrue(result.contracts[0].updated)
        assertFalse(result.contracts[1].updated)
        assertTrue(result.contracts[1].error!!.contains("nie udało się zmienić stawki"))
        assertTrue(result.errors.any { it.contains("Umowa 12") })
        coVerify(exactly = 1) { contractService.updateNetPrice(11, BigDecimal("103.50")) }
        coVerify(exactly = 1) { contractService.updateNetPrice(12, BigDecimal("207.00")) }
    }

    private fun stubClientAndContracts() {
        coEvery { clientService.findClientById(7) } returns Client(
            id = 7,
            clientPrivate = ClientPersonalData(
                firstName = "Patryk",
                lastName = "Nowak",
                pesel = "90010112315",
                email = "klient@example.com",
            ),
        )
        coEvery { contractService.getByClientId(7, true) } returns listOf(
            contract(11, "100.00", "Kontener A1"),
            contract(12, "200.00", "Plac 12"),
        )
    }

    private fun contract(id: Long, net: String, name: String = "Kontener") = Contract(
        id = id,
        product = Product.Container(id = id, name = name),
        netPrice = BigDecimal(net),
    )
}
