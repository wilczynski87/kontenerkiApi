package com.kontenery.controller

import com.kontenery.data.Payment
import com.kontenery.data.payment.PaymentsRecogniseList
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import com.kontenery.data.utils.MessageRequest
import com.kontenery.data.utils.errors.PaymentError
import com.kontenery.service.BankAccountService
import com.kontenery.service.CSVService
import com.kontenery.service.PaymentService
import com.kontenery.service.classifyBankPayments
import com.kontenery.validator.PaymentValidator
import kotlinx.coroutines.coroutineScope
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.math.BigDecimal

fun Route.CSVController(
    csvService: CSVService,
    paymentService: PaymentService,
    paymentValidator: PaymentValidator,
    bankAccountService: BankAccountService,
) {
    val logger = LoggerFactory.getLogger("CSVController")
    route("/csv") {

        post("/PeKaOSA") {
            try {
                println("POST CSV PeKaOSA")
                val rawCSV: MessageRequest = call.receive<MessageRequest>()
                coroutineScope {
                    val newPayments: List<Payment> = csvService.readCSV(rawCSV.message)
                    newPayments.forEach { println("payment: $it") }
                    val paymentsRecogniseList = recognisePayments(
                        newPayments,
                        paymentService,
                        paymentValidator,
                        bankAccountService,
                        logger,
                    )
                    println("paymentsRecogniseList: $paymentsRecogniseList")
                    call.respond(paymentsRecogniseList)
                }
            } catch(e:Exception) {
                println(e)
                call.respond(HttpStatusCode.BadRequest, "Invalid request: ${e.message}")
            }
        }

        // TODO przenieść tworzenie obiektów do serwisu
        post("/Alior") {
            try {
                println("POST CSV Alior")
                val rawCSV: MessageRequest = call.receive<MessageRequest>()
                println("rawCSV: $rawCSV")
                coroutineScope {
                    val newPayments: List<Payment> = csvService.readCSVAlior(rawCSV.message)
                        .filter { paymentValidator.validatePaymentByParams(it) }
                    newPayments.forEach { println("payment: $it") }
                    val paymentsRecogniseList = recognisePayments(
                        newPayments,
                        paymentService,
                        paymentValidator,
                        bankAccountService,
                        logger,
                    )
                    println("paymentsRecogniseList: $paymentsRecogniseList")
                    call.respond(paymentsRecogniseList)
                }
            } catch (e: Exception) {
                println(e)
                call.respond(HttpStatusCode.BadRequest, "Invalid request: ${e.message}")
            }
        }

        post("/Nest") {
            try {
                println("POST CSV Nest")
                val rawCSV: MessageRequest = call.receive<MessageRequest>()
                coroutineScope {
                    val newPayments: List<Payment> = csvService.readCSVNest(rawCSV.message)
                    val paymentsRecogniseList = recognisePayments(
                        newPayments,
                        paymentService,
                        paymentValidator,
                        bankAccountService,
                        logger,
                    )
                    println("paymentsRecogniseList: $paymentsRecogniseList")
                    call.respond(paymentsRecogniseList)
                }
            } catch(e:Exception) {
                println(e)
                call.respond(HttpStatusCode.BadRequest, "Invalid request: ${e.message}")
            }
        }
    }
}

private suspend fun recognisePayments(
    newPayments: List<Payment>,
    paymentService: PaymentService,
    paymentValidator: PaymentValidator,
    bankAccountService: BankAccountService,
    logger: Logger,
): PaymentsRecogniseList {
    val errors: MutableList<PaymentError> = mutableListOf()
    val paymentsRecogniseList = PaymentsRecogniseList()
    val classified = classifyBankPayments(newPayments) { account ->
        bankAccountService.isIgnored(account)
    }

    classified.ignored.forEach { paymentsRecogniseList.ignoredPayments?.add(it.toDto()) }
    classified.unrecognized.forEach { paymentsRecogniseList.unrecognizedPayments?.add(it.toDto()) }

    classified.matched
        .filter { it.amount > BigDecimal.ZERO }
        .filter { paymentService.isDuplicated(it) }
        .forEach { paymentsRecogniseList.oldPayments?.add(it.toDto()) }

    classified.matched
        .filter { paymentValidator.validatePayment(it, errors) }
        .map { it.toDto() }
        .forEach {
            try {
                paymentService.createPayment(it)
                logger.info("payment created: ${it.paymentId}")
                paymentsRecogniseList.newPayments?.add(it)
            } catch (e: Exception) {
                logger.error("createPayment error: id:${it.paymentId} - ${e.message}")
            }
        }

    errors.forEach { error ->
        logger.info(
            "payment error: ${error.title} - ${error.message}, client: ${error.payment?.fromClient?.getName()} ${error.payment?.date} ${error.payment?.amount}"
        )
    }
    paymentsRecogniseList.errors?.addAll(errors)
    return paymentsRecogniseList
}
