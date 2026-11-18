package com.kontenery.service.impl

import com.kontenery.data.Reading
import com.kontenery.data.Submeter
import com.kontenery.data.invoice.Position
import com.kontenery.data.utils.UtilityType
import com.kontenery.repository.UtilitiesRepo
import com.kontenery.service.UtilitiesService
import java.math.BigDecimal
import java.math.RoundingMode

class UtilitiesServiceImpl(
    private val utilitiesRepo: UtilitiesRepo,
): UtilitiesService {
    override suspend fun getSubmeters(): List<Submeter> {
        return utilitiesRepo.getAllSubmeters()
    }

    override suspend fun getSubmetersForClient(clientId: Long): List<Submeter> {
        return utilitiesRepo.getAllSubmetersForClient(clientId)
    }

    override suspend fun getSubmeter(id: Long): Submeter? {
        return utilitiesRepo.getSubmeter(id)
    }

    override suspend fun postSubmeter(submeter: Submeter): Submeter {
        return utilitiesRepo.createSubmeter(submeter)
    }

    override suspend fun updateSubmeter(
        id: Long,
        submeter: Submeter
    ): Submeter? {
        return utilitiesRepo.updateSubmeter(id, submeter)
    }

    override suspend fun deleteSubmeter(id: Long): Boolean {
        return utilitiesRepo.deleteSubmeter(id)
    }


    // READINGS
    override suspend fun getReadings(submeterId: Long): List<Reading> {
        return utilitiesRepo.getReadingsForSubmeter(submeterId)
    }

    override suspend fun getReading(id: Long): Reading? {
        return utilitiesRepo.getReading(id)
    }

    override suspend fun postReading(reading: Reading): Reading {
        return utilitiesRepo.createReading(reading)
    }

    override suspend fun addReading(reading: Reading): Submeter? {
        val reading = postReading(reading)
        return utilitiesRepo.getSubmeter(reading.submeterId ?: throw NullPointerException("No submeterId in saved reading"))
    }

    override suspend fun updateReading(
        id: Long,
        reading: Reading
    ): Reading? {
        return utilitiesRepo.updateReading(id, reading)
    }

    override suspend fun deleteReading(id: Long): Boolean {
        return utilitiesRepo.deleteReading(id)
    }

    override suspend fun createPosition(newReading: Reading): Position {
        val submeterId = newReading.submeterId
            ?: throw IllegalArgumentException("Brak id podlicznika")
        val submeter = utilitiesRepo.getSubmeter(submeterId)
            ?: throw IllegalArgumentException("Nie znaleziono podlicznika $submeterId")

        val utilityType = newReading.utilityType ?: submeter.utilityType
            ?: throw IllegalArgumentException("Brak rodzaju mediów")
        if (submeter.utilityType != null && utilityType != submeter.utilityType) {
            throw IllegalArgumentException("Rodzaj mediów odczytu nie zgadza się z podlicznikiem")
        }

        val value = newReading.reading
            ?: throw IllegalArgumentException("Brak wartości odczytu")
        if (value < BigDecimal.ZERO) {
            throw IllegalArgumentException("Odczyt nie może być ujemny")
        }

        val previous = submeter.readings
            .filter { it.date != null && it.reading != null }
            .maxByOrNull { it.date!! }
            ?.reading
            ?: BigDecimal.ZERO
        if (value < previous) {
            throw IllegalArgumentException("Nowy odczyt jest mniejszy niż poprzedni ($previous)")
        }

        val quantity = value.subtract(previous)
        if (quantity.compareTo(BigDecimal.ZERO) == 0) {
            throw IllegalArgumentException("Zużycie wynosi 0")
        }

        val unitPrice = newReading.currentUnitPriceNet
            ?: throw IllegalArgumentException("Brak stawki netto")
        if (unitPrice <= BigDecimal.ZERO) {
            throw IllegalArgumentException("Stawka netto musi być większa od zera")
        }

        val vatRate = if (utilityType == UtilityType.ELECTRICITY) "23" else "8"
        val quantityText = quantity.stripTrailingZeros().toPlainString()
        val unitPriceText = unitPrice.stripTrailingZeros().toPlainString()
        val price = calculatePrice(quantityText, unitPriceText)
        val vatAmount = calculateVatAmount(price, vatRate)
        val priceWithVat = priceWithVat(price, vatAmount)

        return Position(
            productName = utilityType.polishName,
            unitPrice = unitPriceText,
            quantity = quantityText,
            price = price,
            vatRate = vatRate,
            vatAmount = vatAmount,
            priceWithVat = priceWithVat,
        )
    }

    private fun calculatePrice(amount: String?, unitPrice: String?): String {
        val amount: BigDecimal = amount?.toBigDecimalOrNull() ?: throw NullPointerException("No amount found")
        val unitPrice: BigDecimal = unitPrice?.toBigDecimalOrNull() ?: throw NullPointerException("No unitPrice found")
        return (amount * unitPrice).setScale(2, RoundingMode.HALF_DOWN).toString()
    }
    private fun calculateVatAmount(price: String?, vatRate: String?): String {
        val price: BigDecimal = price?.toBigDecimalOrNull() ?: throw NullPointerException("No price value found")
        val vatRate: BigDecimal = vatRate?.toBigDecimalOrNull() ?: throw NullPointerException("No vat rate")
        return ((price * vatRate) / BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_DOWN).toString()
    }

    private fun priceWithVat(price: String?, vatAmount: String?): String {
        val price: BigDecimal = price?.toBigDecimalOrNull() ?: throw NullPointerException("No price value found")
        val vatAmount: BigDecimal = vatAmount?.toBigDecimalOrNull() ?: throw NullPointerException("No vatAmount")
        return (price + vatAmount).setScale(2, RoundingMode.HALF_DOWN).toString()
    }

}