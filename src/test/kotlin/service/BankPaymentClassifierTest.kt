package com.kontenery.service

import com.kontenery.data.Client
import com.kontenery.data.Payment
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class BankPaymentClassifierTest {

    @Test
    fun `separates ignored sender accounts from unrecognized and matched payments`() = runTest {
        val ignoredAccount = "PL111"
        val payments = listOf(
            payment(fromAccount = ignoredAccount, amount = "10"),
            payment(fromAccount = "PL222", amount = "20"),
            payment(fromAccount = "PL333", amount = "30", fromClient = Client(id = 1L)),
            payment(fromAccount = ignoredAccount, amount = "-5"),
        )

        val result = classifyBankPayments(payments) { it == ignoredAccount }

        assertEquals(listOf("10"), result.ignored.map { it.amount.toPlainString() })
        assertEquals(listOf("PL222"), result.unrecognized.map { it.fromAccount })
        assertEquals(listOf("PL333"), result.matched.map { it.fromAccount })
    }

    private fun payment(
        fromAccount: String,
        amount: String,
        fromClient: Client? = null,
    ) = Payment(
        amount = BigDecimal(amount),
        date = LocalDate(2026, 1, 1),
        fromClient = fromClient,
        fromAccount = fromAccount,
    )
}
