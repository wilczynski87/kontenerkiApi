package com.kontenery

import com.kontenery.repository.AddressRepo
import com.kontenery.repository.AppSettingsRepo
import com.kontenery.repository.BillRepo
import com.kontenery.repository.ClientBankAccountRepository
import com.kontenery.repository.ClientRepo
import com.kontenery.repository.ContractRepo
import com.kontenery.repository.GateEventRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.repository.KsefSessionInvoiceStatusRepo
import com.kontenery.repository.PaymentRepo
import com.kontenery.repository.ProductRepo
import com.kontenery.repository.P24TransactionRepo
import com.kontenery.repository.SettlementMailSendRepo
import com.kontenery.repository.SuplaTokenRepo
import com.kontenery.repository.WorkerRepo
import com.kontenery.repository.UtilitiesRepo
import com.kontenery.repository.impl.AddressRepoImpl
import com.kontenery.repository.impl.AppSettingsRepoImpl
import com.kontenery.repository.impl.BillRepoImpl
import com.kontenery.repository.impl.ClientBankAccountRepositoryImpl
import com.kontenery.repository.impl.ClientRepoImpl
import com.kontenery.repository.impl.ContractRepoImpl
import com.kontenery.repository.impl.GateEventRepoImpl
import com.kontenery.repository.impl.InvoiceRepoImpl
import com.kontenery.repository.impl.KsefSessionInvoiceStatusRepoImpl
import com.kontenery.repository.impl.PaymentRepoImpl
import com.kontenery.repository.impl.P24TransactionRepoImpl
import com.kontenery.repository.impl.ProductRepoImpl
import com.kontenery.repository.impl.SettlementMailSendRepoImpl
import com.kontenery.repository.impl.SuplaTokenRepoImpl
import com.kontenery.repository.impl.UtilitiesRepoImpl
import com.kontenery.repository.impl.WorkerRepoImpl
import com.kontenery.service.AddressService
import com.kontenery.service.AppSettingsService
import com.kontenery.service.AuthService
import com.kontenery.service.BankAccountService
import com.kontenery.service.CSVService
import com.kontenery.service.ClientService
import com.kontenery.service.ContractService
import com.kontenery.service.DuplicateInvoiceCorrectionService
import com.kontenery.service.GateService
import com.kontenery.service.InvoiceDeliveryStatusService
import com.kontenery.service.InvoiceService
import com.kontenery.service.JwtConfig
import com.kontenery.service.ListingService
import com.kontenery.service.PaymentService
import com.kontenery.service.PrintService
import com.kontenery.service.ProductService
import com.kontenery.service.SettlementService
import com.kontenery.service.SuplaTokenProvider
import com.kontenery.service.UtilitiesService
import com.kontenery.service.WorkerService
import com.kontenery.service.impl.AddressServiceImpl
import com.kontenery.service.impl.AppSettingsServiceImpl
import com.kontenery.service.impl.AuthServiceImpl
import com.kontenery.service.impl.GoogleIdTokenVerifierServiceImpl
import com.kontenery.service.impl.BankAccountServiceImpl
import com.kontenery.service.impl.CSVServiceImpl
import com.kontenery.service.impl.ClientServiceImpl
import com.kontenery.service.impl.ContractServiceImpl
import com.kontenery.service.impl.DuplicateInvoiceCorrectionServiceImpl
import com.kontenery.service.impl.GateServiceImpl
import com.kontenery.service.impl.InvoiceDeliveryStatusServiceImpl
import com.kontenery.service.impl.InvoiceServiceImpl
import com.kontenery.service.impl.ListingServiceImpl
import com.kontenery.service.impl.PaymentServiceImpl
import com.kontenery.service.impl.PrintServiceImpl
import com.kontenery.service.impl.ProductServiceImp
import com.kontenery.service.impl.SettlementServiceImpl
import com.kontenery.service.impl.SuplaTokenProviderImpl
import com.kontenery.service.impl.UtilitiesServiceImpl
import com.kontenery.service.impl.WorkerServiceImpl
import com.kontenery.ksef.KsefTokenDiagnostics
import com.kontenery.ksef.client.KsefApiClient
import com.kontenery.ksef.repository.KsefRepository
import com.kontenery.ksef.repository.impl.KsefRepositoryImpl
import com.kontenery.ksef.service.KsefService
import com.kontenery.ksef.service.impl.KsefServiceImpl
import com.kontenery.p24.client.P24ApiClient
import com.kontenery.p24.service.P24Service
import com.kontenery.p24.service.impl.P24ServiceImpl
import com.kontenery.validator.BankAccountValidator
import com.kontenery.validator.PaymentValidator
import com.kontenery.validator.httpValidator
import com.kontenery.data.utils.BankAccount
import io.ktor.client.HttpClient
import io.ktor.server.application.Application
import io.ktor.server.application.log
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

fun main(args: Array<String>) {
//    io.ktor.server.netty.EngineMain.main(args)
    embeddedServer(Netty, port = System.getenv("API_PORT")?.toInt() ?: 8100) {
        module()
    }.start(wait = true)
}

fun Application.module() {
    println("\nMAIN API started\n")
    val apiConfig: ApiConfig = loadApiConfig()
    log.info("Environment: ${apiConfig.env}")
    val ksef = apiConfig.ksef
    log.info(
        "KSeF [{}]: {}/{} | NIP={} | token={}",
        ksef.environment,
        ksef.baseUrl,
        ksef.apiSuffix,
        ksef.nip ?: "(not set)",
        if (ksef.token.isNullOrBlank()) {
            "MISSING — set KSEF_TOKEN in .env (token from KSeF TEST portal)"
        } else {
            val token = ksef.token
            val tokenNip = KsefTokenDiagnostics.nipFromToken(token)
            val segments = KsefTokenDiagnostics.segmentCount(token)
            buildString {
                append("configured (len=${token.length}, segments=$segments")
                if (tokenNip != null) append(", tokenNip=$tokenNip")
                if (KsefTokenDiagnostics.isPlaceholderExampleToken(token)) append(", PLACEHOLDER — replace with real TEST token")
                if (tokenNip != null && ksef.nip != null && tokenNip != ksef.nip) append(", WARN nip mismatch vs KSEF_NIP")
                append(')')
            }
        },
    )
    val paymentRepo:PaymentRepo = PaymentRepoImpl()
    val invoiceRepo: InvoiceRepo = InvoiceRepoImpl()
    val billRepo: BillRepo = BillRepoImpl()

    val addressRepo: AddressRepo = AddressRepoImpl()
    val addressService: AddressService = AddressServiceImpl(addressRepo)

    val clientRepo:ClientRepo = ClientRepoImpl(addressRepo)
    val clientService:ClientService = ClientServiceImpl(clientRepo, paymentRepo, invoiceRepo, billRepo)

    val productRepo: ProductRepo = ProductRepoImpl()
    val productService: ProductService = ProductServiceImp(productRepo)

    val contractRepo: ContractRepo = ContractRepoImpl()
    val contractService: ContractService = ContractServiceImpl(contractRepo, clientService, productService)

    val printService: PrintService = PrintServiceImpl(apiConfig.email.host, apiConfig.email.port.toString())

    // Break InvoiceService ↔ KsefService construction cycle via deferred provider.
    var ksefServiceRef: KsefService? = null
    val invoiceService: InvoiceService = InvoiceServiceImpl(
        invoiceRepo,
        billRepo,
        clientService,
        productService,
        contractService,
        printService,
    ) { ksefServiceRef!! }

    val paymentService:PaymentService = PaymentServiceImpl(paymentRepo, clientService, invoiceService)

    val appSettingsRepo: AppSettingsRepo = AppSettingsRepoImpl()
    val appSettingsService: AppSettingsService = AppSettingsServiceImpl(appSettingsRepo)

    val clientBankAccountRepository: ClientBankAccountRepository = ClientBankAccountRepositoryImpl()
    val bankAccountService: BankAccountService = BankAccountServiceImpl(clientBankAccountRepository)

    val csvService: CSVService = CSVServiceImpl(bankAccountService)

    val paymentValidator = PaymentValidator(paymentRepo)

    val listingService: ListingService = ListingServiceImpl(clientRepo, productRepo, contractRepo, paymentRepo, invoiceRepo, billRepo)

    val utilitiesRepo: UtilitiesRepo = UtilitiesRepoImpl()
    val utilitiesService: UtilitiesService = UtilitiesServiceImpl(utilitiesRepo)

    val jwtConfig = JwtConfig(apiConfig)
    val workerRepo: WorkerRepo = WorkerRepoImpl()
    val googleIdTokenVerifier = GoogleIdTokenVerifierServiceImpl(apiConfig.auth.googleClientIds)
    val authService: AuthService = AuthServiceImpl(
        jwtConfig,
        apiConfig.auth,
        clientRepo,
        workerRepo,
        googleIdTokenVerifier,
    )

    val ksefSessionInvoiceStatusRepo: KsefSessionInvoiceStatusRepo = KsefSessionInvoiceStatusRepoImpl()
    val ksefRepository: KsefRepository = KsefRepositoryImpl(KsefApiClient(apiConfig.ksef))
    val ksefService: KsefService = KsefServiceImpl(
        apiConfig.ksef,
        ksefRepository,
        invoiceService,
        ksefSessionInvoiceStatusRepo,
    ).also { ksefServiceRef = it }

    val invoiceDeliveryStatusService: InvoiceDeliveryStatusService = InvoiceDeliveryStatusServiceImpl(
        invoiceRepo = invoiceRepo,
        billRepo = billRepo,
        ksefService = ksefService,
        ksefSessionInvoiceStatusRepo = ksefSessionInvoiceStatusRepo,
        printService = printService,
    )
    val duplicateInvoiceCorrectionService: DuplicateInvoiceCorrectionService = DuplicateInvoiceCorrectionServiceImpl(
        invoiceRepo = invoiceRepo,
        billRepo = billRepo,
        ksefService = ksefService,
        printService = printService,
    )

    val settlementMailSendRepo: SettlementMailSendRepo = SettlementMailSendRepoImpl()
    val settlementService: SettlementService = SettlementServiceImpl(
        clientService = clientService,
        invoiceRepo = invoiceRepo,
        billRepo = billRepo,
        paymentRepo = paymentRepo,
        settlementMailSendRepo = settlementMailSendRepo,
        emailHost = apiConfig.email.host,
        emailPort = apiConfig.email.port.toString(),
    )

    val gateEventRepo: GateEventRepo = GateEventRepoImpl()
    val workerService: WorkerService = WorkerServiceImpl(
        workerRepo = workerRepo,
        gateEventRepo = gateEventRepo,
    )
    val gateHttpClient = HttpClient()
    val suplaTokenRepo: SuplaTokenRepo = SuplaTokenRepoImpl()
    val suplaTokenProvider: SuplaTokenProvider = SuplaTokenProviderImpl(
        httpClient = gateHttpClient,
        gateConfig = apiConfig.gate,
        tokenRepo = suplaTokenRepo,
    )
    val gateService: GateService = GateServiceImpl(
        gateConfig = apiConfig.gate,
        contractService = contractService,
        listingService = listingService,
        invoiceRepo = invoiceRepo,
        billRepo = billRepo,
        gateEventRepo = gateEventRepo,
        workerRepo = workerRepo,
        suplaTokenProvider = suplaTokenProvider,
        httpClient = gateHttpClient,
    )

    val p24TransactionRepo: P24TransactionRepo = P24TransactionRepoImpl()
    val p24ApiClient = P24ApiClient(apiConfig.p24)
    val p24Service: P24Service = P24ServiceImpl(
        config = apiConfig.p24,
        apiClient = p24ApiClient,
        transactionRepo = p24TransactionRepo,
        clientService = clientService,
        paymentService = paymentService,
    )
    log.info(
        "P24 [{}]: {} | merchantId={} | mock={}",
        apiConfig.p24.environment,
        apiConfig.p24.baseUrl,
        apiConfig.p24.merchantId ?: "(not set)",
        apiConfig.p24.mockMode,
    )

    logger()
    configureFrameworks()
    configureSerialization()
    configureDatabases(apiConfig)
    configureSuplaTokenRefresh(suplaTokenProvider)
    val blockedAccountsEnv = System.getenv("BANK_ACCOUNT_ASSIGNMENT_BLOCKED")?.trim().orEmpty()
    val blockedAccounts = blockedAccountsEnv
        .takeIf { it.isNotBlank() }
        ?.split(",")
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        .orEmpty()
        .flatMap { BankAccount.lookupVariants(it) }
        .toSet()

    val bankAccountValidator = BankAccountValidator(
        bankAccountService = bankAccountService,
        blockedBankAccounts = blockedAccounts,
    )

    httpValidator(contractService)
    configureStatusPages()
    configureSecurity(jwtConfig)
    configureEmployeeOnlyGateAccessControl()
    configureHTTP()
    configureRouting(
        addressService,
        clientService,
        productService,
        contractService,
        invoiceService,
        printService,
        paymentService,
        csvService,
        bankAccountService,
        listingService,
        utilitiesService,
        authService,
        ksefService,
        paymentValidator,
        bankAccountValidator,
        gateService,
        apiConfig.gate,
        suplaTokenProvider,
        gateHttpClient,
        p24Service,
        workerService,
        appSettingsService,
        invoiceDeliveryStatusService,
        duplicateInvoiceCorrectionService,
        settlementService,
    )
}
