package com.kontenery.controller

import com.kontenery.service.DuplicateInvoiceCorrectionService
import com.kontenery.utils.ApiErrorResponse
import com.kontenery.utils.cookRawPeriod
import com.kontenery.utils.isValidInternalApiKey
import com.kontenery.utils.respondInternalError
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.duplicateCorrectionRoutes(service: DuplicateInvoiceCorrectionService) {
    post("/invoice/correctDuplicates") {
        call.correctDuplicates(service)
    }
}

fun Route.internalDuplicateCorrectionRoutes(service: DuplicateInvoiceCorrectionService) {
    route("/internal/invoice") {
        post("/correctDuplicates") {
            if (!call.isValidInternalApiKey()) {
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse("Unauthorized"))
                return@post
            }
            call.correctDuplicates(service)
        }
    }
}

private suspend fun ApplicationCall.correctDuplicates(service: DuplicateInvoiceCorrectionService) {
    try {
        val period = cookRawPeriod(request.queryParameters["period"], "/invoice/correctDuplicates")
        respond(service.correctDuplicates(period))
    } catch (e: IllegalArgumentException) {
        respond(HttpStatusCode.BadRequest, ApiErrorResponse(e.message ?: "Invalid request"))
    } catch (e: Exception) {
        respondInternalError(e, "Failed to correct duplicate invoices")
    }
}
