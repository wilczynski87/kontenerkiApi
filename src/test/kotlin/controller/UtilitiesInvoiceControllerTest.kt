package com.kontenery.controller

import com.kontenery.data.Client
import com.kontenery.data.Submeter
import com.kontenery.data.invoice.Position
import com.kontenery.data.utils.InvoiceType
import com.kontenery.data.utils.UtilityType
import com.kontenery.ksef.dto.KsefInvoiceRegisteredResponse
import com.kontenery.ksef.dto.KsefSendInvoiceResponse
import com.kontenery.ksef.service.KsefService
import com.kontenery.service.ClientService
import com.kontenery.service.InvoiceService
import com.kontenery.service.PrintService
import com.kontenery.service.UtilitiesService
import com.kontenery.testfixtures.sampleVatInvoice
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UtilitiesInvoiceControllerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val client = Client(id = 16L, isActive = true)

    @Test
    fun `createPosition rejects submeter that belongs to another client`() = runTest {
        val utilitiesService = mockk<UtilitiesService>()
        val clientService = mockk<ClientService>()
        coEvery { clientService.findClientById(99L) } returns Client(id = 99L)
        coEvery { utilitiesService.getSubmeter(5L) } returns Submeter(
            id = 5L,
            clientId = 16L,
            utilityType = UtilityType.WATER,
            number = "W1",
        )

        testApplication {
            application {
                install(ContentNegotiation) { json() }
                routing { utilitiesController(utilitiesService, clientService) }
            }
            val response = client.post("/utilities/readings/createPosition/99") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                setBody(
                    """
                    {"submeterId":5,"utilityType":"WATER","reading":"120","date":"2026-11-01","currentUnitPriceNet":2.0}
                    """.trimIndent(),
                )
            }

            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertTrue(response.bodyAsText().contains("nie należy"))
        }

        coVerify(exactly = 0) { utilitiesService.createPosition(any()) }
    }

    @Test
    fun `createPosition returns calculated line`() = runTest {
        val utilitiesService = mockk<UtilitiesService>()
        val clientService = mockk<ClientService>()
        coEvery { clientService.findClientById(16L) } returns client
        coEvery { utilitiesService.getSubmeter(5L) } returns Submeter(
            id = 5L,
            clientId = 16L,
            utilityType = UtilityType.WATER,
            number = "W1",
        )
        coEvery { utilitiesService.createPosition(any()) } returns Position(
            productName = "Woda",
            unitPrice = "2",
            quantity = "15",
            price = "30.00",
            vatRate = "8",
            vatAmount = "2.40",
            priceWithVat = "32.40",
        )

        testApplication {
            application {
                install(ContentNegotiation) { json() }
                routing { utilitiesController(utilitiesService, clientService) }
            }
            val response = client.post("/utilities/readings/createPosition/16") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                setBody(
                    """
                    {"submeterId":5,"utilityType":"WATER","reading":"115","date":"2026-11-01","currentUnitPriceNet":2.0}
                    """.trimIndent(),
                )
            }

            assertEquals(HttpStatusCode.Created, response.status)
            val body = response.bodyAsText()
            assertTrue(body.contains("Woda"))
            assertTrue(body.contains("32.40"))
        }
    }

    @Test
    fun `forClient returns that clients submeters`() = runTest {
        val utilitiesService = mockk<UtilitiesService>()
        val clientService = mockk<ClientService>()
        coEvery { clientService.findClientById(16L) } returns client
        coEvery { utilitiesService.getSubmetersForClient(16L) } returns listOf(
            Submeter(id = 5L, clientId = 16L, number = "W1", utilityType = UtilityType.WATER, location = "plac"),
        )

        testApplication {
            application {
                install(ContentNegotiation) { json() }
                routing { utilitiesController(utilitiesService, clientService) }
            }
            val response = client.get("/utilities/submeter/forClient/16")

            assertEquals(HttpStatusCode.OK, response.status)
            assertTrue(response.bodyAsText().contains("W1"))
        }
    }

    @Test
    fun `custom utilities invoice is mailed as utilities and empty invoice is rejected`() = runTest {
        val invoiceService = mockk<InvoiceService>()
        val printService = mockk<PrintService>(relaxUnitFun = true)
        val clientService = mockk<ClientService>()
        val ksefService = mockk<KsefService>()

        val requestInvoice = sampleVatInvoice("27/11/2026").copy(
            invoiceNumber = null,
            type = InvoiceType.UTILITIES.name,
            invoiceDate = LocalDate(2026, 11, 6),
            products = listOf(waterPosition()),
        )
        val created = requestInvoice.copy(invoiceNumber = "27/11/2026")
        val saved = created.copy(ksefNumber = "KSeF-WODA")

        coEvery { clientService.findClientById(16L) } returns client
        coEvery { invoiceService.createCustomInvoice(any()) } returns created
        coEvery { invoiceService.getInvoiceByNumber("27/11/2026") } returns null
        coEvery { ksefService.sendInvoiceToKsef(created) } returns KsefSendInvoiceResponse(
            sessionReferenceNumber = "sess",
            invoiceReferenceNumber = "inv",
            ksefNumber = "KSeF-WODA",
            invoiceNumber = "27/11/2026",
        )
        coEvery { invoiceService.saveInvoice(any()) } returns saved
        coEvery { ksefService.isInvoiceRegisteredInKsef("27/11/2026") } returns KsefInvoiceRegisteredResponse(
            invoiceNumber = "27/11/2026",
            registered = true,
            ksefNumber = "KSeF-WODA",
        )

        testApplication {
            application {
                install(ContentNegotiation) { json() }
                routing {
                    invoiceRoutes(invoiceService, printService, clientService, ksefService, mockk(relaxed = true))
                }
            }

            val sent = client.post("/invoice/16/custom") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                setBody(json.encodeToString(requestInvoice))
            }
            val empty = client.post("/invoice/16/custom") {
                header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                setBody(json.encodeToString(requestInvoice.copy(products = emptyList())))
            }

            assertEquals(HttpStatusCode.OK, sent.status)
            assertTrue(sent.bodyAsText().contains("27/11/2026"))
            assertEquals(HttpStatusCode.BadRequest, empty.status)
            assertTrue(empty.bodyAsText().contains("nie ma pozycji"))
        }

        coVerify(exactly = 1) { printService.sendUtilitiesInvoice(saved) }
        coVerify(exactly = 0) { printService.sendPeriodicInvoice(any()) }
        coVerify(exactly = 1) { invoiceService.createCustomInvoice(any()) }
    }

    private fun waterPosition() = Position(
        productName = "Woda",
        unitPrice = "2",
        quantity = "15",
        price = "30.00",
        vatRate = "8",
        vatAmount = "2.40",
        priceWithVat = "32.40",
    )
}
