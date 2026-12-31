package com.kontenery

import com.kontenery.controller.*
import com.kontenery.service.*
import com.kontenery.validator.BankAccountValidator
import com.kontenery.validator.PaymentValidator
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Application.configureRouting(
    addressService: AddressService,
    clientService: ClientService,
    productService: ProductService,
    contractService: ContractService,
    invoiceService: InvoiceService,
    printService: PrintService,
    paymentService: PaymentService,
    csvService: CSVService,
    bankAccountService: BankAccountService,
    listingService: ListingService,
    utilitiesService: UtilitiesService,
    authService: AuthService,
    ksefService: com.kontenery.ksef.service.KsefService,
    paymentValidator: PaymentValidator,
    bankAccountValidator: BankAccountValidator,
    gateService: GateService,
    gateConfig: GateConfig = GateConfig(),
    suplaTokenProvider: SuplaTokenProvider? = null,
    gateHttpClient: io.ktor.client.HttpClient? = null,
    p24Service: com.kontenery.p24.service.P24Service? = null,
    workerService: WorkerService,
    appSettingsService: AppSettingsService,
    invoiceDeliveryStatusService: InvoiceDeliveryStatusService,
    duplicateInvoiceCorrectionService: DuplicateInvoiceCorrectionService,
    priceIncreaseService: PriceIncreaseService,
) {
    routing {

        get("/") {
            call.respondText("Hello World!")
        }
        get("health") {
            call.respond(HttpStatusCode.OK, "OK")
        }
        authenticate("auth-jwt") {
            get("securityTest") {
                val principal = call.principal<JWTPrincipal>()
                val role = principal!!.payload.getClaim("role").asString()
                call.respondText("Hello $role")
            }
            addressRouting(addressService)
            clientRoute(clientService, workerService)
            productRouting(productService)
            contractRoutes(contractService, clientService, productService)
            invoiceRoutes(invoiceService, printService, clientService, ksefService, appSettingsService)
            invoiceDeliveryRoutes(invoiceDeliveryStatusService)
            duplicateCorrectionRoutes(duplicateInvoiceCorrectionService)
            priceIncreaseRoutes(priceIncreaseService)
            paymentRoute(paymentService)
            CSVController(csvService, paymentService, paymentValidator, bankAccountService)
            bankAccountController(bankAccountService, bankAccountValidator)
            listingRoute(listingService)
            utilitiesController(utilitiesService, clientService)
            gate(gateService)
            if (p24Service != null) {
                p24ClientRoutes(p24Service)
            }
        }
        if (suplaTokenProvider != null) {
            suplaOAuth(
                gateConfig = gateConfig,
                tokenProvider = suplaTokenProvider,
                httpClient = gateHttpClient ?: io.ktor.client.HttpClient(),
            )
        }
        mailSendConfirmation(invoiceService)
        authController(authService)
        bramaController()
        ksefRoutes(ksefService)
        internalInvoiceRoutes(invoiceService, appSettingsService)
        internalInvoiceDeliveryRoutes(invoiceDeliveryStatusService)
        internalDuplicateCorrectionRoutes(duplicateInvoiceCorrectionService)
        if (p24Service != null) {
            p24Routes(p24Service)
        }
    }
}
