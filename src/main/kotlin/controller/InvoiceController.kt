package com.kontenery.controller

import com.kontenery.data.Client
import com.kontenery.data.dto.PeriodicAutoSendSettings
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.utils.InvoiceType
import com.kontenery.data.utils.endOfCurrentMonth
import com.kontenery.data.utils.errors.ErrorMessage
import com.kontenery.data.utils.errors.InvoiceErrorMessage
import com.kontenery.data.utils.now
import com.kontenery.data.utils.startOfCurrentMonth
import com.kontenery.data.utils.startOfCurrentYear
import com.kontenery.ksef.exception.KsefErrorMessages
import com.kontenery.ksef.exception.KsefException
import com.kontenery.ksef.service.KsefService
import com.kontenery.service.AppSettingsService
import com.kontenery.service.ksefStillRequired
import com.kontenery.service.ClientService
import com.kontenery.service.InvoiceService
import com.kontenery.service.PrintService
import com.kontenery.utils.ApiErrorResponse
import com.kontenery.utils.cookRawPeriod
import com.kontenery.utils.respondInternalError
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondNullable
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.datetime.LocalDate

fun Route.invoiceRoutes(
    invoiceService: InvoiceService,
    printService: PrintService,
    clientService: ClientService,
    ksefService: KsefService,
    appSettingsService: AppSettingsService,
) {
    route("/invoice") {

        get("/settings/periodicAutoSend") {
            try {
                val enabled = appSettingsService.isPeriodicInvoiceAutoSendEnabled()
                call.respond(PeriodicAutoSendSettings(enabled = enabled))
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to load periodic auto-send setting")
            }
        }

        post("/settings/periodicAutoSend") {
            try {
                val body = call.receive<PeriodicAutoSendSettings>()
                val enabled = appSettingsService.setPeriodicInvoiceAutoSendEnabled(body.enabled)
                call.respond(PeriodicAutoSendSettings(enabled = enabled))
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to update periodic auto-send setting")
            }
        }

        get("/{invoiceNumber}/id") {
            try {
                val invoiceNumber:String = call.pathParameters["invoiceNumber"]
                    ?: throw NullPointerException("There is no valid invoiceId")

                val invoice:Invoice? = invoiceService.getInvoiceByNumber(invoiceNumber)
                call.respondNullable(invoice)
            } catch (e:Exception) {
                call.respondInternalError(e, "Failed to load invoice")
            }

        }

        get("/{invoiceNumber}/number") {
            try {
                val invoiceNumber:String = call.pathParameters["invoiceNumber"]
                    ?: throw NullPointerException("There is no valid invoiceNumber")

                val invoice:Invoice? = invoiceService.getInvoiceByNumber(invoiceNumber)
                call.respond(invoice ?: "brak")
            } catch (e:Exception) {
                call.respondInternalError(e, "Failed to load invoice")
            }

        }

        get("/forDate") {

        }

        get("/{clientId}/forClient") {
            try {
                val clientId: Long = call.pathParameters["clientId"]?.toLongOrNull()
                    ?: throw NullPointerException("Brak Id klienta")
                val from: LocalDate = call.queryParameters["from"]?.let { LocalDate.parse(it) } ?: LocalDate.startOfCurrentYear()
                val to: LocalDate = call.queryParameters["to"]?.let { LocalDate.parse(it) } ?: LocalDate.now()
                val invoices: List<Invoice> = invoiceService.getInvoicesAndBillsForClient(
                    clientId = clientId,
                    from = from,
                    to = to
                )

                call.respond(invoices)

            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to load invoices for client")
            }
        }

        // create SINGLE PERIODIC invoice for client
        post("/{clientId}") {
            // TODO logger!
//            println("create periodic invoice:")
            val errorList: MutableList<ErrorMessage> = mutableListOf()
            try {
                val clientId:Long = call.pathParameters["clientId"]?.toLongOrNull() ?: throw NullPointerException("There is no client Id")
                var period:LocalDate? = null
//                println("clientId: $clientId")
                val periodRaw:String = call.queryParameters["period"].toString()
//                println("periodRaw: $periodRaw")

                if(periodRaw.isNotBlank() && periodRaw != "null") {
                    try {
                        period = LocalDate.parse(periodRaw)
                    } catch (e:Exception) {
                        println("period: $e")
                    }
                } else period = LocalDate.now()

                val client: Client = clientService.findClientById(clientId)
                    ?: throw NullPointerException("no Client with given Id: $clientId")

                val periodResolved = period ?: LocalDate.now()

                // Same contract as forAll: always 200 + List<ErrorMessage> (empty = success).
                // Frontend (postPeriodicInvoice) decodes the body as List, not a number string.
                val existingPeriodic = invoiceService.findPeriodicDocumentForClient(
                    clientId,
                    periodResolved,
                    client.needInvoice(),
                )
                if (existingPeriodic != null) {
                    if (existingPeriodic.ksefStillRequired()) {
                        println(
                            "periodic invoice ${existingPeriodic.invoiceNumber} is in the database without KSeF — sending the same document",
                        )
                        val synced = saveInvoiceWithOptionalKsef(
                            existingPeriodic,
                            invoiceService,
                            ksefService,
                            errorList,
                        )
                        if (synced != null) {
                            printService.sendPeriodicInvoice(synced)
                        }
                    } else {
                        println(
                            "periodic already exists for clientId=$clientId " +
                                "number=${existingPeriodic.invoiceNumber} — resending email",
                        )
                        try {
                            printService.sendInvoiceAgain(existingPeriodic)
                        } catch (e: Exception) {
                            errorList.add(
                                InvoiceErrorMessage(
                                    title = "błąd ponownego wysłania maila",
                                    message = "nie udało się ponownie wysłać ${existingPeriodic.invoiceNumber}: ${e.message}",
                                    clientId = clientId,
                                    period = periodResolved,
                                ),
                            )
                        }
                    }
                    call.respond(errorList)
                    return@post
                }

                val createdInvoice = invoiceService.createPeriodicInvoiceForClient(client, periodResolved, errorList)
                if (createdInvoice == null) {
                    call.respond(errorList)
                    return@post
                }
                println("created Invoice/Bill: $createdInvoice")

                val savedInvoice = saveInvoiceWithOptionalKsef(
                    createdInvoice,
                    invoiceService,
                    ksefService,
                    errorList,
                )
                if (savedInvoice == null) {
                    call.respond(errorList)
                    return@post
                }

                printService.sendPeriodicInvoice(savedInvoice)
                println("Mail wysłany, od clientId: $clientId")

                call.respond(errorList)
            } catch (e:Exception) {
                if (errorList.isNotEmpty()) {
                    call.respond(errorList)
                } else {
                    call.respondInternalError(e, "Failed to create invoice")
                }
            }
        }
        post("/sendInvoices/forAll") {
            try {
                val periodRaw: String = call.queryParameters["period"].toString()
                val period: LocalDate = cookRawPeriod(periodRaw, "/sendInvoices/forAll")
                call.respond(invoiceService.sendPeriodicInvoicesForAll(period))
            } catch (e: Exception) {
                call.respondInternalError(e, "Failed to send invoices")
            }
        }

        post("/{customerId}/custom") {
            println("Custom Invoice creation:")
            try {
                val customerId: Long =
                    call.pathParameters["customerId"]?.toLongOrNull() ?: return@post call.respond(
                        HttpStatusCode.BadRequest,
                        mapOf("error" to "Invalid customerId")
                    )
                val client = clientService.findClientById(customerId) ?: return@post call.respond(
                    HttpStatusCode.NotFound,
                    mapOf("error" to "Client not found with id $customerId")
                )

                val invoice: Invoice = try {
                    call.receive()
                } catch (e: Exception) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ApiErrorResponse("Invalid invoice body, $e"),
                    )
                }

                if (invoice.type == InvoiceType.UTILITIES.name && invoice.products.isEmpty()) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ApiErrorResponse("Faktura za media nie ma pozycji"),
                    )
                }

                val updatedInvoice: Invoice = invoice.copy(
                    customer = invoice.customer?.copy(
                        client = client
                    )
                )

                val createdInvoice: Invoice = invoiceService.createCustomInvoice(updatedInvoice)
                    ?: throw NoSuchElementException("Could not created Invoice/Bill")
                println("createdInvoice: $createdInvoice")

                val savedInvoice: Invoice = saveInvoiceWithOptionalKsef(
                    createdInvoice,
                    invoiceService,
                    ksefService,
                ) ?: throw NoSuchElementException("Could not save Invoice/Bill")


                if(savedInvoice.invoiceNumber.isNullOrBlank()) throw NullPointerException("Brak invoice number")
                val isInvoiceInKsef = ksefService.isInvoiceRegisteredInKsef(savedInvoice.invoiceNumber)
                println("isInvoiceInKsef: $isInvoiceInKsef")
                if (savedInvoice.type == InvoiceType.UTILITIES.name) {
                    printService.sendUtilitiesInvoice(savedInvoice)
                } else {
                    printService.sendPeriodicInvoice(savedInvoice)
                }

                // Respond to front
                call.respond(savedInvoice)

            } catch (e: KsefException) {
                call.respond(
                    e.statusCode?.let { HttpStatusCode.fromValue(it) } ?: HttpStatusCode.BadGateway,
                    ApiErrorResponse(KsefErrorMessages.userMessage(e)),
                )
            } catch (e: NoSuchElementException) {
                println("post invoice error: $e")
                call.respond(
                    HttpStatusCode.InternalServerError,
                    mapOf("error" to "Could not save invoice")
                )
            } catch (e:Exception) {
                call.respondInternalError(e, "Failed to create custom invoice")
            }
        }

        get("/{date}/print") {
            try {
                val month: LocalDate = call.pathParameters["date"]?.let { LocalDate.parse(it) } ?: throw TypeCastException("month can not be read /{date}/print")
                println("month: $month")

                val invoices: List<Invoice> = invoiceService.getInvoicesForDate(
                    0,
                    1000,
                    LocalDate.startOfCurrentMonth(month),
                    LocalDate.endOfCurrentMonth(month)
                )

                printService.printInvoices(invoices)

                call.respond(true)

            } catch (e: Exception) {
                println("/{month}/print: ${e.message}")
                call.respondInternalError(e, "Failed to print invoices")
            }
        }

        post("/sendAgain") {
            try {
                val invoiceNumber: String = call.receive()

                println("invoiceNumber: $invoiceNumber")

                val invoice: Invoice = invoiceService.getInvoiceByNumber(invoiceNumber)
                    ?: throw IllegalStateException("Can not find Invoice with given ID: $invoiceNumber")
//                println("sendInvoiceAgain: $invoice")

                if(invoice.invoiceNumber.isNullOrBlank()) throw NullPointerException("Brak invoice number")

                val isInvoiceInKsef = ksefService.isInvoiceRegisteredInKsef(invoice.invoiceNumber)

                // Wysłanie faktury do KSeF jeśli nie ma jeszcze
                if(isInvoiceInKsef.registered.not()) saveInvoiceWithOptionalKsef(invoice, invoiceService, ksefService, mutableListOf<ErrorMessage>())
                    ?: throw IllegalStateException("Could not save Invoice/Bill")

                // Wysłanie faktury emailem
                val invoiceSend = printService.sendInvoiceAgain(invoice)

                call.respond(invoiceSend)
            } catch (e: Exception) {
                call.respond(HttpStatusCode.Conflict, ApiErrorResponse("Failed to resend invoice: $e"))
            }
        }
    }

}