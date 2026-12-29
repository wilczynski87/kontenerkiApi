package com.kontenery.controller

import com.kontenery.data.utils.now
import com.kontenery.service.SettlementService
import com.kontenery.utils.ApiErrorResponse
import com.kontenery.utils.respondBadRequest
import com.kontenery.utils.respondInternalError
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.datetime.LocalDate

/**
 * Rozliczenie klienta: dane, podgląd, wysyłka maila i data ostatniej wysyłki.
 */
fun Route.settlementRoutes(settlementService: SettlementService) {
    route("/settlement") {
        get("/{clientId}") {
            try {
                val clientId = call.parameters["clientId"]?.toLongOrNull()
                    ?: return@get call.respondBadRequest("Invalid clientId")
                val currentYear = call.request.queryParameters["year"]?.toIntOrNull()
                    ?: LocalDate.now().year
                call.respond(settlementService.operationsForClient(clientId, currentYear))
            } catch (e: NoSuchElementException) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(e.message ?: "Client not found"))
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to load settlement")
            }
        }

        get("/{clientId}/preview") {
            try {
                val clientId = call.parameters["clientId"]?.toLongOrNull()
                    ?: return@get call.respondBadRequest("Invalid clientId")
                val currentYear = call.request.queryParameters["year"]?.toIntOrNull()
                    ?: LocalDate.now().year
                val html = settlementService.previewHtml(clientId, currentYear)
                call.respondText(html, ContentType.Text.Html)
            } catch (e: NoSuchElementException) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(e.message ?: "Client not found"))
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to render settlement preview")
            }
        }

        get("/{clientId}/lastSend") {
            try {
                val clientId = call.parameters["clientId"]?.toLongOrNull()
                    ?: return@get call.respondBadRequest("Invalid clientId")
                call.respond(settlementService.lastSend(clientId))
            } catch (e: NoSuchElementException) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(e.message ?: "Client not found"))
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to load settlement last send")
            }
        }

        post("/{clientId}/send") {
            try {
                val clientId = call.parameters["clientId"]?.toLongOrNull()
                    ?: return@post call.respondBadRequest("Invalid clientId")
                val currentYear = call.request.queryParameters["year"]?.toIntOrNull()
                    ?: LocalDate.now().year
                call.respond(settlementService.sendMail(clientId, currentYear))
            } catch (e: NoSuchElementException) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(e.message ?: "Client not found"))
            } catch (e: IllegalArgumentException) {
                call.respondBadRequest(e.message ?: "Cannot send settlement mail", e)
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to send settlement mail")
            }
        }
    }
}
