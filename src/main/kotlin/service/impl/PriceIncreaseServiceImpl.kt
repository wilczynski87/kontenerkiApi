package com.kontenery.service.impl

import com.kontenery.data.Client
import com.kontenery.data.Contract
import com.kontenery.data.dto.PriceIncreaseContractChange
import com.kontenery.data.dto.PriceIncreaseMailContract
import com.kontenery.data.dto.PriceIncreaseMailRequest
import com.kontenery.data.dto.PriceIncreasePreviewResponse
import com.kontenery.data.dto.PriceIncreaseSendResponse
import com.kontenery.data.utils.now
import com.kontenery.service.ClientService
import com.kontenery.service.ContractService
import com.kontenery.service.PriceIncreaseCalculator
import com.kontenery.service.PriceIncreaseService
import com.kontenery.service.PrintService
import kotlinx.datetime.LocalDate
import java.math.BigDecimal

class PriceIncreaseServiceImpl(
    private val clientService: ClientService,
    private val contractService: ContractService,
    private val printService: PrintService,
) : PriceIncreaseService {

    override suspend fun preview(
        clientId: Long,
        percent: String,
        inflationUrl: String,
    ): PriceIncreasePreviewResponse {
        val prepared = prepare(clientId, percent, inflationUrl)
        val mailPreview = printService.previewPriceIncreaseMail(prepared.mailRequest)
        return PriceIncreasePreviewResponse(
            clientId = clientId,
            clientName = prepared.client.getName(),
            greeting = mailPreview.greeting,
            recipient = mailPreview.recipient,
            year = prepared.year,
            percent = prepared.percentLabel,
            inflationUrl = prepared.inflationUrl,
            html = mailPreview.html,
            contracts = prepared.changes,
        )
    }

    override suspend fun send(
        clientId: Long,
        percent: String,
        inflationUrl: String,
    ): PriceIncreaseSendResponse {
        val prepared = prepare(clientId, percent, inflationUrl)
        val errors = mutableListOf<String>()
        val mailResult = try {
            printService.sendPriceIncreaseMail(prepared.mailRequest)
        } catch (e: Exception) {
            errors += "Mail nie został wysłany: ${e.message ?: "błąd serwisu email"}"
            return PriceIncreaseSendResponse(
                clientId = clientId,
                mailSent = false,
                year = prepared.year,
                percent = prepared.percentLabel,
                contracts = prepared.changes,
                errors = errors,
            )
        }

        val updated = prepared.changes.map { change ->
            try {
                val newNet = change.newNet.replace(',', '.').toBigDecimal()
                contractService.updateNetPrice(change.contractId, newNet)
                change.copy(updated = true)
            } catch (e: Exception) {
                val message = "Umowa ${change.contractId} (${change.label}): nie udało się zmienić stawki (${e.message})"
                errors += message
                change.copy(updated = false, error = message)
            }
        }

        return PriceIncreaseSendResponse(
            clientId = clientId,
            mailSent = true,
            recipient = mailResult.recipient,
            greeting = mailResult.greeting,
            year = prepared.year,
            percent = prepared.percentLabel,
            contracts = updated,
            errors = errors,
        )
    }

    private suspend fun prepare(
        clientId: Long,
        percentRaw: String,
        inflationUrlRaw: String,
    ): PreparedIncrease {
        val percent = PriceIncreaseCalculator.parsePercent(percentRaw)
        val inflationUrl = PriceIncreaseCalculator.requireInflationUrl(inflationUrlRaw)
        val client = clientService.findClientById(clientId)
            ?: throw NoSuchElementException("Nie znaleziono klienta $clientId")
        val contracts = contractService.getByClientId(clientId, onlyActive = true)
        if (contracts.isEmpty()) {
            throw IllegalArgumentException("Klient nie ma aktywnych umów")
        }

        val changes = contracts.map { contract ->
            val contractId = contract.id
                ?: throw IllegalArgumentException("Umowa bez identyfikatora")
            val oldNet = contract.netPrice
                ?: throw IllegalArgumentException("Umowa $contractId nie ma stawki netto")
            val newNet = PriceIncreaseCalculator.increasedNet(oldNet, percent)
            PriceIncreaseContractChange(
                contractId = contractId,
                label = contractLabel(contract),
                oldNet = PriceIncreaseCalculator.formatMoney(oldNet),
                newNet = PriceIncreaseCalculator.formatMoney(newNet),
            )
        }

        val year = LocalDate.now().year
        val mailRequest = PriceIncreaseMailRequest(
            clientEmail = clientEmail(client),
            firstName = client.clientPrivate?.firstName,
            pesel = client.clientPrivate?.pesel,
            salutation = client.clientPrivate?.salutation,
            companyName = client.clientCompany?.name,
            percent = PriceIncreaseCalculator.formatPercent(percent),
            inflationUrl = inflationUrl,
            year = year,
            contracts = changes.map {
                PriceIncreaseMailContract(label = it.label, oldNet = it.oldNet, newNet = it.newNet)
            },
        )
        return PreparedIncrease(
            client = client,
            year = year,
            percentLabel = PriceIncreaseCalculator.formatPercent(percent),
            inflationUrl = inflationUrl,
            changes = changes,
            mailRequest = mailRequest,
        )
    }

    private fun contractLabel(contract: Contract): String {
        val productName = contract.product?.name?.takeIf { it.isNotBlank() }
        val location = contract.product?.location?.takeIf { it.isNotBlank() }
        return listOfNotNull(productName, location).joinToString(", ").ifBlank {
            "Umowa ${contract.id}"
        }
    }

    private fun clientEmail(client: Client): String =
        client.clientPrivate?.email?.trim()?.takeIf { it.isNotBlank() }
            ?: client.clientCompany?.email?.trim()?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Klient nie ma adresu email")

    private data class PreparedIncrease(
        val client: Client,
        val year: Int,
        val percentLabel: String,
        val inflationUrl: String,
        val changes: List<PriceIncreaseContractChange>,
        val mailRequest: PriceIncreaseMailRequest,
    )
}
