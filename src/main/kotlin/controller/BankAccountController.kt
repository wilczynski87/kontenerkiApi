package com.kontenery.controller

import com.kontenery.data.ClientBankAccount
import com.kontenery.data.utils.errors.BankAccountError
import com.kontenery.data.utils.errors.ValidationErrorType
import com.kontenery.service.BankAccountService
import com.kontenery.validator.BankAccountValidator
import io.ktor.http.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Route.bankAccountController(bankAccountService: BankAccountService, bankAccountValidator: BankAccountValidator) {
    route("/bankAccount") {

        get("ignored") {
            try {
                call.respond(bankAccountService.listIgnored())
            } catch (e: Exception) {
                println("Exception in /bankAccount/ignored: ${e.message}")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }

        post("ignore") {
            try {
                val bankAccount: ClientBankAccount = call.receive<ClientBankAccount>()
                val accountNumber = bankAccount.bankAccount
                if (!accountNumber.isNullOrBlank()) {
                    val existing = bankAccountService.findBankAccountByAccountNumber(accountNumber)
                    if (existing?.ignored == true) {
                        call.respond(HttpStatusCode.OK, existing)
                        return@post
                    }
                }

                val request = bankAccount.copy(ignored = true, client = null)
                val error = bankAccountValidator.validate(request)
                if (error != null) {
                    call.respond(HttpStatusCode.BadRequest, error)
                    return@post
                }

                val saved = bankAccountService.save(request)
                call.respondNullable(HttpStatusCode.OK, saved)
            } catch (e: Exception) {
                println("Exception in /bankAccount/ignore: ${e.message}")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }

        put("{id}") {
            try {
                val id = call.parameters["id"]?.toLongOrNull()
                if (id == null) {
                    call.respond(HttpStatusCode.BadRequest, "Invalid id")
                    return@put
                }
                val body: ClientBankAccount = call.receive<ClientBankAccount>()
                if (body.client?.id == null) {
                    call.respond(
                        HttpStatusCode.BadRequest,
                        BankAccountError(
                            title = ValidationErrorType.NOT_FOUND.name,
                            message = "Client is required",
                        ),
                    )
                    return@put
                }
                val current = bankAccountService.get(id)
                if (current == null) {
                    call.respond(HttpStatusCode.NotFound, "Bank account not found")
                    return@put
                }
                val merged = current.copy(
                    id = id,
                    client = body.client,
                    ignored = false,
                    bankAccount = body.bankAccount ?: current.bankAccount,
                )
                val error = bankAccountValidator.validate(merged)
                if (error != null) {
                    call.respond(HttpStatusCode.BadRequest, error)
                    return@put
                }
                val saved = bankAccountService.update(id, merged)
                call.respondNullable(HttpStatusCode.OK, saved)
            } catch (e: Exception) {
                println("Exception in /bankAccount/{id}: ${e.message}")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }

        post("add") {
            try {
                val bankAccount: ClientBankAccount = call.receive<ClientBankAccount>()

                val error = bankAccountValidator.validate(bankAccount)
                if (error != null) {
                    call.respond(HttpStatusCode.BadRequest, error)
                    return@post
                }

                val savedBankAccount: ClientBankAccount? = bankAccountService.save(bankAccount)
                call.respondNullable(HttpStatusCode.OK, savedBankAccount)
            } catch (e: Exception) {
                println("Exception in /bankAccount/add: ${e.message}")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }

        get("{id}/get") {
            println("/bankAccount/ GET ")
            try {
                val bankAccountId: Long? = call.request.pathVariables["id"]?.toLongOrNull()
                assert(bankAccountId != null)
                val savedBankAccount: ClientBankAccount? = bankAccountService.get(bankAccountId!!)

                call.respondNullable(HttpStatusCode.OK, savedBankAccount)
            } catch (e: Exception) {
                println("Exception in /bankAccount/ GET ")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }

        get("{id}/getAllForClient") {
            println("/bankAccount/ getAllForClient ")
            try {
                val clientId: Long? = call.request.pathVariables["id"]?.toLongOrNull()
                assert(clientId != null)
                val bankAccounts: List<ClientBankAccount> = bankAccountService.getAllForClient(clientId!!)

                call.respondNullable(HttpStatusCode.OK, bankAccounts)
            } catch (e: Exception) {
                println("Exception in /bankAccount/ getAllForClient ")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }

        delete("{clientId}/{accountNumber}/delete") {
            println("/bankAccount/ delete ")
            try {
                val clientId: Long? = call.request.pathVariables["clientId"]?.toLongOrNull()
                val accountNumber: String = call.request.pathVariables["accountNumber"].orEmpty()
                if(accountNumber.isBlank()) throw NullPointerException("Brak numeru konta")

                val checkedBankAccount = bankAccountService.findBankAccountByAccountNumber(accountNumber)
                println("checkedBankAccount: $checkedBankAccount")

                if (checkedBankAccount != null) {
                    bankAccountService.delete(checkedBankAccount.id!!)
                } else call.respondNullable(HttpStatusCode.FailedDependency, false)

                call.respond(HttpStatusCode.OK, true)
            } catch (e: Exception) {
                println("Exception in /bankAccount/ getAllForClient ")
                call.respondNullable(HttpStatusCode.ExpectationFailed, e.message)
            }
        }
    }
}