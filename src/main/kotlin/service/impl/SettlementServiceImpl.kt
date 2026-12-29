package com.kontenery.service.impl

import com.kontenery.data.Payment
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.settlement.SettlementOperationDto
import com.kontenery.data.settlement.SettlementOperationsResponse
import com.kontenery.data.settlement.SettlementPreviewRequest
import com.kontenery.data.utils.balanceToDate
import com.kontenery.data.utils.historyStart
import com.kontenery.data.utils.now
import com.kontenery.repository.BillRepo
import com.kontenery.repository.InvoiceRepo
import com.kontenery.repository.PaymentRepo
import com.kontenery.service.ClientService
import com.kontenery.service.SettlementService
import com.kontenery.service.toSettlementOperation
import io.ktor.client.HttpClient
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.datetime.LocalDate
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SettlementServiceImpl(
    private val clientService: ClientService,
    private val invoiceRepo: InvoiceRepo,
    private val billRepo: BillRepo,
    private val paymentRepo: PaymentRepo,
    emailHost: String,
    emailPort: String,
    private val client: HttpClient = HttpClient(),
) : SettlementService {
    private val previewUrl = "http://$emailHost:$emailPort/preview/settlement"
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun operationsForClient(clientId: Long, currentYear: Int): SettlementOperationsResponse {
        val client = clientService.findClientById(clientId)
            ?: throw NoSuchElementException("Client not found: $clientId")

        val from = LocalDate.historyStart()
        val to = LocalDate.balanceToDate()
        val operations = (
            loadAllInvoices(clientId, from, to).mapNotNull { it.toSettlementOperation() } +
                loadAllBills(clientId, from, to).mapNotNull { it.toSettlementOperation() } +
                loadAllPayments(clientId, from, to).map { it.toSettlementOperation() }
            ).sortedWith(
            compareBy<SettlementOperationDto> { it.date }
                .thenBy { if (it.kind == "INVOICE") 0 else 1 }
                .thenBy { it.description },
        )

        return SettlementOperationsResponse(
            clientId = clientId,
            currentYear = currentYear,
            asOf = LocalDate.now().toString(),
            firstName = client.clientPrivate?.firstName?.trim()?.takeIf { it.isNotEmpty() },
            companyName = client.clientCompany?.name?.trim()?.takeIf { it.isNotEmpty() },
            operations = operations,
        )
    }

    override suspend fun previewHtml(clientId: Long, currentYear: Int): String {
        val payload = operationsForClient(clientId, currentYear)
        val body = json.encodeToString(
            SettlementPreviewRequest(
                currentYear = payload.currentYear,
                asOf = payload.asOf,
                firstName = payload.firstName,
                companyName = payload.companyName,
                operations = payload.operations,
            ),
        )
        val response = client.post(previewUrl) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Settlement preview failed: ${response.status} ${response.bodyAsText()}")
        }
        return response.bodyAsText()
    }

    private suspend fun loadAllInvoices(clientId: Long, from: LocalDate, to: LocalDate): List<Invoice> {
        val all = mutableListOf<Invoice>()
        var page = 0
        while (true) {
            val chunk = invoiceRepo.getInvoicesForClient(page, PAGE_SIZE, clientId, from, to)
            all += chunk
            if (chunk.size < PAGE_SIZE) break
            page++
        }
        return all
    }

    private suspend fun loadAllBills(clientId: Long, from: LocalDate, to: LocalDate): List<Invoice> {
        val all = mutableListOf<Invoice>()
        var page = 0
        while (true) {
            val chunk = billRepo.getBillsForClient(page, PAGE_SIZE, clientId, from, to)
            all += chunk
            if (chunk.size < PAGE_SIZE) break
            page++
        }
        return all
    }

    private suspend fun loadAllPayments(clientId: Long, from: LocalDate, to: LocalDate): List<Payment> {
        val all = mutableListOf<Payment>()
        var page = 0
        while (true) {
            val chunk = paymentRepo.getPaymentsByClient(page, PAGE_SIZE, clientId, from, to)
            all += chunk
            if (chunk.size < PAGE_SIZE) break
            page++
        }
        return all
    }

    companion object {
        private const val PAGE_SIZE = 100
    }
}
