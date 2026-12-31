package com.kontenery.controller

import com.kontenery.data.dto.PriceIncreaseRequest
import com.kontenery.service.PriceIncreaseService
import com.kontenery.utils.ApiErrorResponse
import com.kontenery.utils.respondBadRequest
import com.kontenery.utils.respondInternalError
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route

fun Route.priceIncreaseRoutes(service: PriceIncreaseService) {
    route("/priceIncrease") {
        get("/{clientId}/preview") {
            try {
                val clientId = call.parameters["clientId"]?.toLongOrNull()
                    ?: return@get call.respondBadRequest("Nieprawidłowe id klienta")
                val percent = call.request.queryParameters["percent"]
                    ?: return@get call.respondBadRequest("Brak procentu podwyżki")
                val inflationUrl = call.request.queryParameters["inflationUrl"]
                    ?: return@get call.respondBadRequest("Brak linku do inflacji")
                call.respond(service.preview(clientId, percent, inflationUrl))
            } catch (e: NoSuchElementException) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(e.message ?: "Nie znaleziono klienta"))
            } catch (e: IllegalArgumentException) {
                call.respondBadRequest(e.message ?: "Nieprawidłowe dane", e)
            } catch (e: Exception) {
                call.respondInternalError(e, "Nie udało się przygotować podglądu maila o podwyżce")
            }
        }

        post("/{clientId}/send") {
            try {
                val clientId = call.parameters["clientId"]?.toLongOrNull()
                    ?: return@post call.respondBadRequest("Nieprawidłowe id klienta")
                val body = call.receive<PriceIncreaseRequest>()
                call.respond(service.send(clientId, body.percent, body.inflationUrl))
            } catch (e: NoSuchElementException) {
                call.respond(HttpStatusCode.NotFound, ApiErrorResponse(e.message ?: "Nie znaleziono klienta"))
            } catch (e: IllegalArgumentException) {
                call.respondBadRequest(e.message ?: "Nieprawidłowe dane", e)
            } catch (e: Exception) {
                call.respondInternalError(e, "Nie udało się wysłać maila o podwyżce")
            }
        }
    }
}
