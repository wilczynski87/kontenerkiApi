package com.kontenery.controller

import com.kontenery.ksef.exception.KsefErrorMessages
import com.kontenery.ksef.exception.KsefException
import com.kontenery.service.InvoiceDeliveryStatusService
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
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("InvoiceDeliveryController")

fun Route.invoiceDeliveryRoutes(service: InvoiceDeliveryStatusService) {
    post("/invoice/deliveryStatus") {
        call.reconcileDelivery(service)
    }
}

fun Route.internalInvoiceDeliveryRoutes(service: InvoiceDeliveryStatusService) {
    route("/internal/invoice") {
        post("/deliveryStatus") {
            if (!call.isValidInternalApiKey()) {
                call.respond(HttpStatusCode.Unauthorized, ApiErrorResponse("Unauthorized"))
                return@post
            }
            call.reconcileDelivery(service)
        }
    }
}

private suspend fun ApplicationCall.reconcileDelivery(service: InvoiceDeliveryStatusService) {
    try {
        val period = cookRawPeriod(request.queryParameters["period"], "/invoice/deliveryStatus")
        respond(service.reconcile(period))
    } catch (e: IllegalArgumentException) {
        respond(HttpStatusCode.BadRequest, ApiErrorResponse(e.message ?: "Invalid request"))
    } catch (e: KsefException) {
        logger.error("Invoice delivery reconcile failed", e)
        respond(
            e.statusCode?.let { HttpStatusCode.fromValue(it) } ?: HttpStatusCode.BadGateway,
            ApiErrorResponse(KsefErrorMessages.userMessage(e)),
        )
    } catch (e: Exception) {
        respondInternalError(e, "Failed to reconcile invoice delivery")
    }
}
