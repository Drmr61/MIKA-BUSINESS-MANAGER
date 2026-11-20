package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PaymentLedgerIdentityTest {
    private lateinit var db: AppDatabase
    private lateinit var repository: BusinessRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = BusinessRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun deleting_one_of_two_identical_incremental_payments_removes_only_its_ledger_row() = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده آزمون", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون", type = "بانک", currentBalance = 1_000_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PAYMENT-IDENTITY-INCREMENTAL",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون",
                dateShamsi = "1405/09/02",
                finalTotal = 200_000L,
                status = "قطعی"
            ),
            emptyList()
        )

        val firstPaymentId = repository.addPaymentToInvoice(
            invoiceId,
            InvoicePayment(method = PaymentMethod.CASH, amount = 100_000L, bankAccountId = bankId),
            paymentDateShamsi = "1405/09/02"
        )
        val secondPaymentId = repository.addPaymentToInvoice(
            invoiceId,
            InvoicePayment(method = PaymentMethod.CASH, amount = 100_000L, bankAccountId = bankId),
            paymentDateShamsi = "1405/09/02"
        )

        val beforeDelete = db.transactionDao()
            .getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INCREMENTAL")
        assertEquals(2, beforeDelete.size)
        assertEquals(setOf(firstPaymentId, secondPaymentId), beforeDelete.mapNotNull { it.invoicePaymentId }.toSet())

        val firstPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single { it.id == firstPaymentId }
        repository.deleteInvoicePayment(firstPayment)

        val afterDelete = db.transactionDao()
            .getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INCREMENTAL")
        assertEquals(1, afterDelete.size)
        assertEquals(secondPaymentId, afterDelete.single().invoicePaymentId)
        assertEquals(900_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val secondPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        repository.deleteInvoicePayment(secondPayment)
        assertEquals(
            0,
            db.transactionDao().getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INCREMENTAL").size
        )
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }

    @Test
    fun finalized_invoice_links_each_identical_initial_payment_to_its_own_ledger_row() = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده اولیه", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب اولیه", type = "بانک", currentBalance = 1_000_000L)
        )
        val invoice = Invoice(
            invoiceNumber = "PAYMENT-IDENTITY-INITIAL",
            type = "خرید",
            customerId = supplierId,
            customerName = "تأمین‌کننده اولیه",
            dateShamsi = "1405/09/02",
            finalTotal = 200_000L,
            paidAmount = 200_000L,
            status = "قطعی"
        )
        repository.saveInvoiceWithItems(
            invoice,
            emptyList(),
            listOf(
                InvoicePayment(method = PaymentMethod.CASH, amount = 100_000L, bankAccountId = bankId),
                InvoicePayment(method = PaymentMethod.CASH, amount = 100_000L, bankAccountId = bankId)
            )
        )

        val payments = repository.getPaymentsForInvoiceDirect(
            db.invoiceDao().getInvoiceByNumberDirect("PAYMENT-IDENTITY-INITIAL")!!.id
        )
        val transactions = db.transactionDao().getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INITIAL")
        assertEquals(2, payments.size)
        assertEquals(2, transactions.size)
        assertEquals(payments.map { it.id }.toSet(), transactions.mapNotNull { it.invoicePaymentId }.toSet())

        repository.deleteInvoicePayment(payments.first())
        val remainingTransaction = db.transactionDao()
            .getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INITIAL").single()
        assertNotNull(remainingTransaction.invoicePaymentId)
        assertEquals(payments.last().id, remainingTransaction.invoicePaymentId)
    }
}
