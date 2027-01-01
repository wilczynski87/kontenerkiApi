package repository.impl

import com.kontenery.repository.entity.invoice.InvoiceTable
import com.kontenery.repository.entity.invoice.Subjects
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.transactions.transaction
import kotlin.test.assertEquals
import com.kontenery.data.utils.startOfCurrentMonth
import com.kontenery.model.invoice.InvoiceNumber
import com.kontenery.repository.entity.invoice.*
import com.kontenery.repository.impl.InvoiceRepoImpl
import com.kontenery.repository.impl.lastNumberForCurrentNumberingMonth
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus


class InvoiceRepoImplTest {

    @BeforeEach
    fun setUp() {
        Database.connect(
            url = "jdbc:h2:mem:test;DB_CLOSE_DELAY=-1;",
            driver = "org.h2.Driver"
        )

        // Create tables
        transaction {
            SchemaUtils.create(InvoiceTable, BillTable, Subjects) // Subjects = your seller/customer table
        }
    }

    @AfterEach
    fun tearDown() {
        transaction {
            SchemaUtils.drop(BillTable, InvoiceTable, Subjects)
        }
    }

    @Test
    fun `should return invoice with highest number in current numbering month`() = runBlocking {
        val currentMonth = LocalDate.startOfCurrentMonth()
        val numbering = InvoiceNumber(0)
        val previous = currentMonth.minus(1, DateTimeUnit.MONTH)

        transaction {
            val seller = SubjectEntity.new {
                name = "Test Seller"
                type = "SELLER"
                email = "test@test.pl"
            }
            val customer = SubjectEntity.new {
                name = "Test Customer"
                type = "CUSTOMER"
                email = "test@test.pl"
            }

            InvoiceEntity.new {
                invoiceNumber = "1/${numbering.month}/${numbering.year}"
                invoiceTitle = "Invoice 1"
                invoiceDate = currentMonth
                this.seller = seller
                this.customer = customer
                vatAmountSum = "0"
                priceSum = "100"
                priceWithVatSum = "123"
                paymentDay = currentMonth
                mainAccount = "123"
                invoiceSendToClient = null
            }

            InvoiceEntity.new {
                invoiceNumber = "5/${numbering.month}/${numbering.year}"
                invoiceTitle = "Invoice 5"
                invoiceDate = currentMonth
                this.seller = seller
                this.customer = customer
                vatAmountSum = "0"
                priceSum = "500"
                priceWithVatSum = "615"
                paymentDay = currentMonth
                mainAccount = "123"
                invoiceSendToClient = null
            }

            InvoiceEntity.new {
                invoiceNumber = "10/${previous.monthNumber}/${previous.year}"
                invoiceTitle = "Invoice 10"
                invoiceDate = previous
                this.seller = seller
                this.customer = customer
                vatAmountSum = "0"
                priceSum = "1000"
                priceWithVatSum = "1230"
                paymentDay = previous
                mainAccount = "123"
                invoiceSendToClient = null
            }
        }

        val repo = InvoiceRepoImpl()
        val result = repo.getLastInvoiceNumber()

        assertEquals("5/${numbering.month}/${numbering.year}", result)
    }

    @Test
    fun `january invoice dated in previous december still counts as january last number`() = runBlocking {
        val numbering = InvoiceNumber(0)
        val previousMonthLastDay = LocalDate.startOfCurrentMonth().minus(1, DateTimeUnit.DAY)

        transaction {
            val seller = SubjectEntity.new {
                name = "Test Seller"
                type = "SELLER"
                email = "test@test.pl"
            }
            val customer = SubjectEntity.new {
                name = "Test Customer"
                type = "CUSTOMER"
                email = "test@test.pl"
            }

            InvoiceEntity.new {
                invoiceNumber = "1/${numbering.month}/${numbering.year}"
                invoiceTitle = "Faktura VAT"
                invoiceDate = previousMonthLastDay
                this.seller = seller
                this.customer = customer
                vatAmountSum = "138.00"
                priceSum = "600.00"
                priceWithVatSum = "738.00"
                paymentDay = previousMonthLastDay
                mainAccount = "123"
                invoiceSendToClient = null
                invoiceType = "OTHER"
            }

            InvoiceEntity.new {
                invoiceNumber = "K1/${numbering.month}/${numbering.year}"
                invoiceTitle = "Korekta"
                invoiceDate = previousMonthLastDay
                this.seller = seller
                this.customer = customer
                vatAmountSum = "0"
                priceSum = "-600.00"
                priceWithVatSum = "-738.00"
                paymentDay = previousMonthLastDay
                mainAccount = "123"
                invoiceSendToClient = null
                invoiceType = "CORRECTION"
            }
        }

        val repo = InvoiceRepoImpl()
        assertEquals("1/${numbering.month}/${numbering.year}", repo.getLastInvoiceNumber())
        assertEquals(
            "1/${numbering.month}/${numbering.year}",
            lastNumberForCurrentNumberingMonth(listOf("1/${numbering.month}/${numbering.year}", "K1/${numbering.month}/${numbering.year}")),
        )
    }

    @Test
    fun `last number follows document number month even when dates fall in the other month`() = runBlocking {
        val numbering = InvoiceNumber(0)
        val currentMonth = LocalDate.startOfCurrentMonth()
        val previousMonthLastDay = currentMonth.minus(1, DateTimeUnit.DAY)
        val previous = currentMonth.minus(1, DateTimeUnit.MONTH)

        transaction {
            val seller = SubjectEntity.new {
                name = "Test Seller"
                type = "SELLER"
                email = "test@test.pl"
            }
            val customer = SubjectEntity.new {
                name = "Test Customer"
                type = "CUSTOMER"
                email = "test@test.pl"
            }

            // Old rule used invoice_date in the current calendar month and would pick this.
            InvoiceEntity.new {
                invoiceNumber = "9/${previous.monthNumber}/${previous.year}"
                invoiceTitle = "Previous numbering month"
                invoiceDate = currentMonth
                this.seller = seller
                this.customer = customer
                vatAmountSum = "0"
                priceSum = "100"
                priceWithVatSum = "123"
                paymentDay = currentMonth
                mainAccount = "123"
                invoiceSendToClient = null
            }

            // Current numbering month, dated on the last day of the previous calendar month.
            InvoiceEntity.new {
                invoiceNumber = "1/${numbering.month}/${numbering.year}"
                invoiceTitle = "Faktura VAT"
                invoiceDate = previousMonthLastDay
                this.seller = seller
                this.customer = customer
                vatAmountSum = "138.00"
                priceSum = "600.00"
                priceWithVatSum = "738.00"
                paymentDay = previousMonthLastDay
                mainAccount = "123"
                invoiceSendToClient = null
                invoiceType = "OTHER"
            }
        }

        val repo = InvoiceRepoImpl()
        assertEquals("1/${numbering.month}/${numbering.year}", repo.getLastInvoiceNumber())
    }

    @Test
    fun `last bill number uses numbering month even when bill date is previous month`() = runBlocking {
        val numbering = InvoiceNumber(0)
        val currentMonth = LocalDate.startOfCurrentMonth()
        val previousMonthLastDay = currentMonth.minus(1, DateTimeUnit.DAY)
        val previous = currentMonth.minus(1, DateTimeUnit.MONTH)

        transaction {
            val seller = SubjectEntity.new {
                name = "Test Seller"
                type = "SELLER"
                email = "test@test.pl"
            }
            val customer = SubjectEntity.new {
                name = "Test Customer"
                type = "CUSTOMER"
                email = "test@test.pl"
            }

            BillEntity.new {
                billNumber = "9/${previous.monthNumber}/${previous.year}r"
                billTitle = "Rachunek"
                billDate = currentMonth
                this.seller = seller
                this.customer = customer
                priceSum = "100"
                paymentDay = currentMonth
                mainAccount = "123"
            }

            BillEntity.new {
                billNumber = "1/${numbering.month}/${numbering.year}r"
                billTitle = "Rachunek"
                billDate = previousMonthLastDay
                this.seller = seller
                this.customer = customer
                priceSum = "600"
                paymentDay = previousMonthLastDay
                mainAccount = "123"
            }
        }

        val repo = InvoiceRepoImpl()
        assertEquals("1/${numbering.month}/${numbering.year}", repo.getLastBillNumber())
        assertEquals(
            "1/${numbering.month}/${numbering.year}",
            lastNumberForCurrentNumberingMonth(
                listOf(
                    "1/${numbering.month}/${numbering.year}r",
                    "9/${previous.monthNumber}/${previous.year}r",
                ),
            ),
        )
    }
}
