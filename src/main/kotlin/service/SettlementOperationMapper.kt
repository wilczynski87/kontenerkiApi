package com.kontenery.service

import com.kontenery.data.Payment
import com.kontenery.data.PaymentMethod
import com.kontenery.data.invoice.Invoice
import com.kontenery.data.settlement.SettlementOperationDto
import java.math.BigDecimal
import java.math.RoundingMode

fun Invoice.toSettlementOperation(): SettlementOperationDto? {
    val date = invoiceDate ?: return null
    val amount = invoiceGrossAmount() ?: return null
    val number = invoiceNumber?.trim().orEmpty()
    val bill = number.endsWith("r")
    val label = if (bill) "rachunek" else "faktura"
    val description = if (number.isBlank()) label else "$label $number"
    return SettlementOperationDto(
        date = date.toString(),
        kind = "INVOICE",
        description = description,
        invoiceAmount = amount.toPlainString(),
        paymentDueDate = paymentDay?.toString(),
    )
}

fun Payment.toSettlementOperation(): SettlementOperationDto {
    return SettlementOperationDto(
        date = date.toString(),
        kind = "PAYMENT",
        description = paymentDescription(method),
        paymentAmount = amount.setScale(2, RoundingMode.HALF_UP).toPlainString(),
    )
}

fun Invoice.invoiceGrossAmount(): BigDecimal? {
    val raw = priceWithVatSum ?: priceSum ?: return null
    val normalized = raw.trim().replace(" ", "").replace(",", ".")
    return normalized.toBigDecimalOrNull()?.setScale(2, RoundingMode.HALF_UP)
}

fun paymentDescription(method: String?): String {
    val raw = method?.trim().orEmpty()
    if (raw.isEmpty()) return "wpłata"
    PaymentMethod.fromName(raw)?.let { return it.polishName }
    return when (raw.uppercase()) {
        "TRANSFER" -> PaymentMethod.TRANSFER.polishName
        "CASH" -> PaymentMethod.CASH.polishName
        "BLIK" -> PaymentMethod.BLIK.polishName
        "ZALICZENIE" -> PaymentMethod.ZALICZENIE.polishName
        "OTHER" -> PaymentMethod.OTHER.polishName
        else -> raw
    }
}
