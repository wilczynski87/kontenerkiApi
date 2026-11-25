package com.kontenery.service

import com.kontenery.data.Payment
import java.math.BigDecimal

data class ClassifiedBankPayments(
    val ignored: List<Payment>,
    val unrecognized: List<Payment>,
    val matched: List<Payment>,
)

/**
 * Splits imported bank rows.
 * Ignored sender accounts are kept out of unrecognized payments and out of the ledger.
 * Non-positive amounts without a client are dropped, same as before.
 */
suspend fun classifyBankPayments(
    payments: List<Payment>,
    isIgnored: suspend (String) -> Boolean,
): ClassifiedBankPayments {
    val ignored = mutableListOf<Payment>()
    val unrecognized = mutableListOf<Payment>()
    val matched = mutableListOf<Payment>()
    for (payment in payments) {
        val account = payment.fromAccount
        when {
            payment.fromClient != null -> matched += payment
            payment.amount > BigDecimal.ZERO && !account.isNullOrBlank() && isIgnored(account) ->
                ignored += payment
            payment.amount > BigDecimal.ZERO -> unrecognized += payment
        }
    }
    return ClassifiedBankPayments(ignored, unrecognized, matched)
}
