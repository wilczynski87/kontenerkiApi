package com.kontenery.controller

import com.kontenery.data.dto.PriceIncreaseContractChange
import com.kontenery.data.dto.PriceIncreasePreviewResponse
import com.kontenery.data.dto.PriceIncreaseRequest
import com.kontenery.data.dto.PriceIncreaseSendResponse
import com.kontenery.service.PriceIncreaseService
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PriceIncreaseControllerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val preview = PriceIncreasePreviewResponse(
        clientId = 7,
        clientName = "Patryk Nowak",
        greeting = "Witam Panie Patryku,",
        recipient = "klient@example.com",
        year = 2026,
        percent = "3,5",
        inflationUrl = "https://stat.gov.pl/inflacja",
        html = "<p>podgląd</p>",
        contracts = listOf(
            PriceIncreaseContractChange(11, "Kontener A1", "100,00", "103,50"),
        ),
    )

    private val sendResult = PriceIncreaseSendResponse(
        clientId = 7,
        mailSent = true,
        recipient = "klient@example.com",
        greeting = "Witam Panie Patryku,",
        year = 2026,
        percent = "3,5",
        contracts = listOf(
            PriceIncreaseContractChange(11, "Kontener A1", "100,00", "103,50", updated = true),
        ),
    )

    @Test
    fun `GET preview returns mail preview`() = runTest {
        val service = mockk<PriceIncreaseService>()
        coEvery { service.preview(7, "3,5", "https://stat.gov.pl/inflacja") } returns preview

        testApplication {
            application {
                install(ContentNegotiation) { json(json) }
                routing { priceIncreaseRoutes(service) }
            }
            val response = client.get("/priceIncrease/7/preview?percent=3,5&inflationUrl=https://stat.gov.pl/inflacja")

            assertEquals(HttpStatusCode.OK, response.status)
            assertTrue(response.bodyAsText().contains("Witam Panie Patryku,"))
            assertTrue(response.bodyAsText().contains("Kontener A1"))
        }

        coVerify(exactly = 1) { service.preview(7, "3,5", "https://stat.gov.pl/inflacja") }
    }

    @Test
    fun `POST send returns send result`() = runTest {
        val service = mockk<PriceIncreaseService>()
        coEvery { service.send(7, "3,5", "https://stat.gov.pl/inflacja") } returns sendResult

        testApplication {
            application {
                install(ContentNegotiation) { json(json) }
                routing { priceIncreaseRoutes(service) }
            }
            val response = client.post("/priceIncrease/7/send") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PriceIncreaseRequest.serializer(), PriceIncreaseRequest("3,5", "https://stat.gov.pl/inflacja")))
            }

            assertEquals(HttpStatusCode.OK, response.status)
            assertTrue(response.bodyAsText().contains("\"mailSent\":true"))
        }

        coVerify(exactly = 1) { service.send(7, "3,5", "https://stat.gov.pl/inflacja") }
    }

    @Test
    fun `GET preview returns 400 when percent is missing`() = runTest {
        val service = mockk<PriceIncreaseService>()

        testApplication {
            application {
                install(ContentNegotiation) { json(json) }
                routing { priceIncreaseRoutes(service) }
            }
            val response = client.get("/priceIncrease/7/preview?inflationUrl=https://stat.gov.pl/inflacja")

            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertTrue(response.bodyAsText().contains("Brak procentu podwyżki"))
        }

        coVerify(exactly = 0) { service.preview(any(), any(), any()) }
    }

    @Test
    fun `GET preview returns 400 when client has no active contracts`() = runTest {
        val service = mockk<PriceIncreaseService>()
        coEvery { service.preview(7, "3,5", "https://stat.gov.pl/inflacja") } throws
            IllegalArgumentException("Klient nie ma aktywnych umów")

        testApplication {
            application {
                install(ContentNegotiation) { json(json) }
                routing { priceIncreaseRoutes(service) }
            }
            val response = client.get("/priceIncrease/7/preview?percent=3,5&inflationUrl=https://stat.gov.pl/inflacja")

            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertTrue(response.bodyAsText().contains("Klient nie ma aktywnych umów"))
        }
    }

    @Test
    fun `POST send returns 404 when client is missing`() = runTest {
        val service = mockk<PriceIncreaseService>()
        coEvery { service.send(7, "3,5", "https://stat.gov.pl/inflacja") } throws
            NoSuchElementException("Nie znaleziono klienta 7")

        testApplication {
            application {
                install(ContentNegotiation) { json(json) }
                routing { priceIncreaseRoutes(service) }
            }
            val response = client.post("/priceIncrease/7/send") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(PriceIncreaseRequest.serializer(), PriceIncreaseRequest("3,5", "https://stat.gov.pl/inflacja")))
            }

            assertEquals(HttpStatusCode.NotFound, response.status)
            assertTrue(response.bodyAsText().contains("Nie znaleziono klienta 7"))
        }
    }
}
