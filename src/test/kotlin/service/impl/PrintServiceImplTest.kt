package com.kontenery.service.impl

import com.kontenery.data.dto.PriceIncreaseMailContract
import com.kontenery.data.dto.PriceIncreaseMailPreview
import com.kontenery.data.dto.PriceIncreaseMailRequest
import com.kontenery.data.dto.PriceIncreaseMailSendResponse
import com.kontenery.data.utils.InvoiceType
import com.kontenery.testfixtures.sampleVatInvoice
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.TextContent
import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.rmi.ServerException

class PrintServiceImplTest {

    @Test
    fun `sendPeriodicInvoice does not throw when email service fails`() = runBlocking {
        val client = HttpClient(
            MockEngine {
                respond(
                    content = "error",
                    status = HttpStatusCode.InternalServerError,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
            },
        )
        val service = PrintServiceImpl("email", "9000", client)

        service.sendPeriodicInvoice(sampleVatInvoice())
    }

    @Test
    fun `sendInvoiceAgain returns send time on success`() = runBlocking {
        val client = HttpClient(
            MockEngine { request ->
                assertEquals("/sendMailWithAttachment/sendInvoiceAgain", request.url.encodedPath)
                respond(
                    content = "OK",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
            },
        )
        val service = PrintServiceImpl("email", "9000", client)
        val invoice = sampleVatInvoice()

        val result = service.sendInvoiceAgain(invoice)

        assertEquals(invoice.invoiceNumber, result.invoiceNumber)
        assertEquals(invoice.customer?.name, result.forClient)
        assertNotNull(result.sendLastTime)
    }

    @Test
    fun `sendUtilitiesInvoice posts the utilities invoice to the mail service`() = runBlocking {
        val invoice = sampleVatInvoice("32/5/2026").copy(type = InvoiceType.UTILITIES.name)
        var posted = ""
        val client = HttpClient(
            MockEngine { request ->
                assertEquals("/sendMailWithAttachment/withVat", request.url.encodedPath)
                posted = when (val body = request.body) {
                    is TextContent -> body.text
                    is ByteArrayContent -> body.bytes().decodeToString()
                    else -> error("Unexpected mail body ${body::class.simpleName}")
                }
                respond(
                    content = "OK",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
            },
        )

        PrintServiceImpl("email", "9000", client).sendUtilitiesInvoice(invoice)

        assertTrue(posted.contains("32/5/2026"))
        assertTrue(posted.contains("UTILITIES"))
    }

    @Test
    fun `sendInvoiceAgain throws ServerException when email service returns error`() {
        val client = HttpClient(
            MockEngine {
                respond(
                    content = "mail down",
                    status = HttpStatusCode.BadGateway,
                    headers = headersOf(HttpHeaders.ContentType, "text/plain"),
                )
            },
        )
        val service = PrintServiceImpl("email", "9000", client)

        assertThrows(ServerException::class.java) {
            runBlocking { service.sendInvoiceAgain(sampleVatInvoice()) }
        }
    }

    @Test
    fun `previewPriceIncreaseMail posts to the email preview endpoint`() = runBlocking {
        val request = samplePriceIncreaseMail()
        var posted = ""
        val client = HttpClient(
            MockEngine { httpRequest ->
                assertEquals("/preview/rentIncrease", httpRequest.url.encodedPath)
                posted = requestBody(httpRequest.body)
                respond(
                    content = Json.encodeToString(
                        PriceIncreaseMailPreview.serializer(),
                        PriceIncreaseMailPreview(
                            greeting = "Witam Panie Patryku,",
                            recipient = "klient@example.com",
                            subject = "Podwyżka",
                            html = "<p>podgląd</p>",
                        ),
                    ),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            },
        )

        val preview = PrintServiceImpl("email", "9000", client).previewPriceIncreaseMail(request)

        assertEquals("Witam Panie Patryku,", preview.greeting)
        assertEquals("klient@example.com", preview.recipient)
        assertTrue(posted.contains("\"year\":2026"))
        assertTrue(posted.contains("klient@example.com"))
    }

    @Test
    fun `sendPriceIncreaseMail posts to the email send endpoint`() = runBlocking {
        val request = samplePriceIncreaseMail()
        val client = HttpClient(
            MockEngine { httpRequest ->
                assertEquals("/sendMailWithAttachment/rentIncrease", httpRequest.url.encodedPath)
                respond(
                    content = Json.encodeToString(
                        PriceIncreaseMailSendResponse.serializer(),
                        PriceIncreaseMailSendResponse(
                            sentAt = "now",
                            recipient = "klient@example.com",
                            greeting = "Witam Panie Patryku,",
                        ),
                    ),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            },
        )

        val result = PrintServiceImpl("email", "9000", client).sendPriceIncreaseMail(request)

        assertEquals("klient@example.com", result.recipient)
        assertEquals("Witam Panie Patryku,", result.greeting)
    }

    private fun samplePriceIncreaseMail() = PriceIncreaseMailRequest(
        clientEmail = "klient@example.com",
        firstName = "Patryk",
        percent = "3,5",
        inflationUrl = "https://stat.gov.pl/inflacja",
        year = 2026,
        contracts = listOf(PriceIncreaseMailContract("Kontener A1", "100,00", "103,50")),
    )

    private fun requestBody(body: Any): String = when (body) {
        is TextContent -> body.text
        is ByteArrayContent -> body.bytes().decodeToString()
        else -> error("Unexpected mail body ${body::class.simpleName}")
    }
}
