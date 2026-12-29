package service

import com.kontenery.data.Payment
import com.kontenery.data.invoice.Invoice
import com.kontenery.service.paymentDescription
import com.kontenery.service.toSettlementOperation
import kotlinx.datetime.LocalDate
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals

class SettlementOperationMapperTest {

    @Test
    fun `invoice maps to faktura row with gross amount`() {
        val operation = Invoice(
            invoiceNumber = "5/12/2026",
            invoiceDate = LocalDate.parse("2026-12-02"),
            priceWithVatSum = "1626.28",
            paymentDay = LocalDate.parse("2026-12-16"),
        ).toSettlementOperation()

        assertEquals("2026-12-02", operation?.date)
        assertEquals("INVOICE", operation?.kind)
        assertEquals("faktura 5/12/2026", operation?.description)
        assertEquals("1626.28", operation?.invoiceAmount)
        assertEquals("2026-12-16", operation?.paymentDueDate)
    }

    @Test
    fun `bill maps to rachunek row`() {
        val operation = Invoice(
            invoiceNumber = "3/12/2026r",
            invoiceDate = LocalDate.parse("2026-12-02"),
            priceSum = "100.00",
            vatApply = false,
        ).toSettlementOperation()

        assertEquals("rachunek 3/12/2026r", operation?.description)
        assertEquals("100.00", operation?.invoiceAmount)
    }

    @Test
    fun `payment maps method to the mail wording`() {
        val operation = Payment(
            amount = BigDecimal("1700.00"),
            date = LocalDate.parse("2026-10-12"),
            method = "gotówka",
        ).toSettlementOperation()

        assertEquals("PAYMENT", operation.kind)
        assertEquals("gotówka", operation.description)
        assertEquals("1700.00", operation.paymentAmount)
        assertEquals("przelew", paymentDescription("TRANSFER"))
    }
}
