package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
import com.example.util.PersianDateHelper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        assertEquals(3, afterDelete.size)
        assertNotNull(afterDelete.single { it.invoicePaymentId == firstPaymentId })
        assertNotNull(afterDelete.single { it.invoicePaymentId == secondPaymentId })
        val firstOriginal = beforeDelete.single { it.invoicePaymentId == firstPaymentId }
        val firstReversal = afterDelete.single { it.reversalOfTransactionId == firstOriginal.id }
        assertEquals("برگشت_پرداخت_به_تأمین_کننده", firstReversal.type)
        assertEquals(firstOriginal.amount, firstReversal.amount)
        assertTrue(
            db.transactionDao().getTransactionsByInvoicePaymentIdDirect(firstPaymentId).isEmpty()
        )
        assertEquals(
            1,
            db.transactionDao().getTransactionsByInvoicePaymentIdDirect(secondPaymentId).size
        )
        assertEquals(900_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val secondPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        repository.deleteInvoicePayment(secondPayment)
        val allEventsAfterBothDeletes = db.transactionDao()
            .getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INCREMENTAL")
        assertEquals(4, allEventsAfterBothDeletes.size)
        assertEquals(2, allEventsAfterBothDeletes.count { it.reversalOfTransactionId != null })
        assertEquals(setOf(firstPaymentId, secondPaymentId), allEventsAfterBothDeletes
            .filter { it.reversalOfTransactionId == null }
            .mapNotNull { it.invoicePaymentId }
            .toSet())
        assertTrue(
            db.transactionDao().getTransactionsByInvoicePaymentIdDirect(firstPaymentId).isEmpty()
        )
        assertTrue(
            db.transactionDao().getTransactionsByInvoicePaymentIdDirect(secondPaymentId).isEmpty()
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
        val historyAfterDelete = db.transactionDao()
            .getTransactionsForInvoiceDirect("PAYMENT-IDENTITY-INITIAL")
        assertEquals(3, historyAfterDelete.size)
        assertEquals(1, historyAfterDelete.count { it.reversalOfTransactionId != null })
        val remainingTransaction = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(payments.last().id)!!
        assertEquals(payments.last().id, remainingTransaction.invoicePaymentId)
        assertNull(remainingTransaction.reversalOfTransactionId)
    }

    @Test
    fun removing_all_sales_items_preserves_receipts_as_customer_credit() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری دریافت قطعی"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب دریافت قطعی", type = "بانک", currentBalance = 1_000_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RECEIPT-ONLY-EDIT",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری دریافت قطعی",
                dateShamsi = "1405/09/02",
                finalTotal = 100_000L,
                paidAmount = 40_000L,
                remainingBalance = 60_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 40_000L,
                    bankAccountId = bankId
                )
            )
        )

        assertEquals(60_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_040_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val original = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val originalPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        repository.saveInvoiceWithItems(
            original.copy(
                subtotal = 0L,
                discountAmount = 0L,
                taxAmount = 0L,
                finalTotal = 0L,
                paidAmount = 40_000L,
                remainingBalance = 0L
            ),
            emptyList(),
            originalPayments
        )

        val editedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val retainedPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        val retainedTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect("RECEIPT-ONLY-EDIT")

        assertEquals(0L, editedInvoice.finalTotal)
        assertEquals(40_000L, editedInvoice.paidAmount)
        assertEquals(0L, editedInvoice.remainingBalance)
        assertEquals(1, retainedPayments.size)
        assertEquals(40_000L, retainedPayments.single().amount)
        assertEquals(3, retainedTransactions.size)
        assertEquals(1, retainedTransactions.count { it.reversalOfTransactionId != null })
        val effectiveReceipt = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(retainedPayments.single().id)!!
        assertEquals(retainedPayments.single().id, effectiveReceipt.invoicePaymentId)
        assertEquals("دریافت_از_مشتری", effectiveReceipt.type)
        assertEquals(1, retainedTransactions.count { it.id == effectiveReceipt.id })
        val reversedOriginalId = retainedTransactions.single { it.reversalOfTransactionId != null }
            .reversalOfTransactionId!!
        assertTrue(retainedTransactions.any { it.id == reversedOriginalId })
        assertEquals(-40_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_040_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }


    @Test
    fun receipt_only_edit_preserves_split_cash_pos_and_transfer_receipts_without_double_counting() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری پرداخت ترکیبی"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب ترکیبی", type = "بانک", currentBalance = 500_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RECEIPT-ONLY-SPLIT",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری پرداخت ترکیبی",
                dateShamsi = "1405/09/02",
                finalTotal = 60_000L,
                paidAmount = 60_000L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(method = PaymentMethod.CASH, amount = 10_000L, bankAccountId = bankId),
                InvoicePayment(method = PaymentMethod.POS, amount = 20_000L, bankAccountId = bankId),
                InvoicePayment(method = PaymentMethod.TRANSFER, amount = 30_000L, bankAccountId = bankId)
            )
        )

        assertEquals(560_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        val original = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val originalPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        repository.saveInvoiceWithItems(
            original.copy(
                subtotal = 0L,
                discountAmount = 0L,
                taxAmount = 0L,
                finalTotal = 0L,
                paidAmount = 60_000L,
                remainingBalance = 0L
            ),
            emptyList(),
            originalPayments
        )

        val retainedPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        val transactions = db.transactionDao().getTransactionsForInvoiceDirect("RECEIPT-ONLY-SPLIT")
        assertEquals(3, retainedPayments.size)
        assertEquals(setOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER), retainedPayments.map { it.method }.toSet())
        assertEquals(9, transactions.size)
        assertEquals(3, transactions.count { it.reversalOfTransactionId != null })
        assertEquals(retainedPayments.map { it.id }.toSet(), transactions.mapNotNull { it.invoicePaymentId }.toSet())
        retainedPayments.forEach { payment ->
            assertNotNull(db.transactionDao().getTransactionByInvoicePaymentIdDirect(payment.id))
        }
        assertEquals(-60_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(560_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }


    @Test
    fun receipt_only_edit_preserves_cleared_customer_cheque_and_bank_settlement() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری چک وصول‌شده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب وصول چک", type = "بانک", currentBalance = 500_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RECEIPT-ONLY-CLEARED-CHEQUE",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری چک وصول‌شده",
                dateShamsi = "1405/09/02",
                finalTotal = 75_000L,
                paidAmount = 75_000L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 75_000L,
                    bankAccountId = bankId,
                    trackingNumber = "RCPT-75000"
                )
            )
        )
        val originalCheque = db.chequeDao().getChequesForInvoiceDirect(
            "RECEIPT-ONLY-CLEARED-CHEQUE"
        ).single()
        repository.clearCheque(originalCheque.id, bankId, "1405/09/03")
        assertEquals(575_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val originalInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val originalPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        repository.saveInvoiceWithItems(
            originalInvoice.copy(
                subtotal = 0L,
                discountAmount = 0L,
                taxAmount = 0L,
                finalTotal = 0L,
                paidAmount = 75_000L,
                remainingBalance = 0L
            ),
            emptyList(),
            originalPayments
        )

        val retainedCheque = db.chequeDao().getChequeByIdDirect(originalCheque.id)
        assertNotNull(retainedCheque)
        assertEquals(ChequeStatus.CLEARED, retainedCheque!!.status)
        assertEquals(75_000L, retainedCheque.amount)
        assertEquals(bankId, retainedCheque.depositedBankAccountId)
        assertEquals(-75_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(575_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, repository.getPaymentsForInvoiceDirect(invoiceId).size)
    }


    @Test
    fun receipt_only_edit_applies_receipt_against_existing_customer_debt_without_losing_prior_balance() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری دارای بدهی قبلی", currentBalance = 25_000L)
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب بدهی قبلی", type = "بانک", currentBalance = 300_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RECEIPT-ONLY-EXISTING-DEBT",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری دارای بدهی قبلی",
                dateShamsi = "1405/09/02",
                finalTotal = 100_000L,
                paidAmount = 40_000L,
                remainingBalance = 60_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 40_000L,
                    bankAccountId = bankId
                )
            )
        )

        assertEquals(85_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        val original = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val originalPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        repository.saveInvoiceWithItems(
            original.copy(
                subtotal = 0L,
                discountAmount = 0L,
                taxAmount = 0L,
                finalTotal = 0L,
                paidAmount = 40_000L,
                remainingBalance = 0L
            ),
            emptyList(),
            originalPayments
        )

        // The old invoice debt is removed, the original 25,000 debt remains,
        // and the retained 40,000 receipt creates a net 15,000 customer credit.
        assertEquals(-15_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(340_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, repository.getPaymentsForInvoiceDirect(invoiceId).size)
        val debtReceiptHistory = db.transactionDao()
            .getTransactionsForInvoiceDirect("RECEIPT-ONLY-EXISTING-DEBT")
        assertEquals(3, debtReceiptHistory.size)
        assertEquals(1, debtReceiptHistory.count { it.reversalOfTransactionId != null })
    }

    @Test
    fun deleting_payment_uses_persisted_values_not_stale_or_modified_ui_object() = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده حذف امن", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب حذف امن", type = "بانک", currentBalance = 1_000_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PAYMENT-DELETE-PERSISTED-SOURCE",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده حذف امن",
                dateShamsi = "1405/09/02",
                finalTotal = 100_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        repository.addPaymentToInvoice(
            invoiceId,
            InvoicePayment(
                method = PaymentMethod.CASH,
                amount = 100_000L,
                bankAccountId = bankId,
                trackingNumber = "REAL-TRACKING"
            ),
            paymentDateShamsi = "1405/09/02"
        )
        assertEquals(900_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val persisted = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val staleOrModifiedUiCopy = persisted.copy(
            amount = 1L,
            bankAccountId = null,
            trackingNumber = "ALTERED-TRACKING"
        )
        repository.deleteInvoicePayment(staleOrModifiedUiCopy)

        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(0, repository.getPaymentsForInvoiceDirect(invoiceId).size)
        val paymentHistory = db.transactionDao()
            .getTransactionsForInvoiceDirect("PAYMENT-DELETE-PERSISTED-SOURCE")
        assertEquals(2, paymentHistory.size)
        assertEquals(1, paymentHistory.count { it.reversalOfTransactionId != null })
        assertEquals(1, paymentHistory.count { it.reversalOfTransactionId == null })
    }


    @Test
    fun deleting_invoice_payment_cannot_delete_cheque_owned_by_another_invoice() = runBlocking {
        val foreignInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-OWNER-INVOICE",
                type = "خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 50_000L,
                paidAmount = 50_000L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 50_000L,
                    trackingNumber = "CHEQUE-OWNED-BY-OTHER"
                )
            )
        )
        val foreignCheque = db.chequeDao()
            .getChequesForInvoiceDirect("CHEQUE-OWNER-INVOICE").single()
        val targetInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-TARGET-INVOICE",
                type = "خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 50_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        repository.insertInvoicePayments(
            listOf(
                InvoicePayment(
                    invoiceId = targetInvoiceId,
                    invoiceNumber = "CHEQUE-TARGET-INVOICE",
                    method = PaymentMethod.CHEQUE,
                    amount = 50_000L,
                    chequeId = foreignCheque.id,
                    trackingNumber = foreignCheque.chequeNumber
                )
            )
        )
        val forgedLink = repository.getPaymentsForInvoiceDirect(targetInvoiceId).single()

        val deletion = runCatching { repository.deleteInvoicePayment(forgedLink) }
        assertEquals(false, deletion.isSuccess)
        assertEquals(
            foreignCheque.id,
            db.chequeDao().getChequeByIdDirect(foreignCheque.id)!!.id
        )
        assertEquals(1, repository.getPaymentsForInvoiceDirect(targetInvoiceId).size)
        assertEquals(
            foreignInvoiceId,
            db.chequeDao().getChequeByIdDirect(foreignCheque.id)!!.invoiceId
        )
    }
 
    @Test
    fun bouncing_cheque_cannot_delete_payment_linked_to_a_different_invoice() = runBlocking {
        val ownerInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-STATUS-OWNER",
                type = "خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 50_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val targetInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-STATUS-TARGET",
                type = "خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 50_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val chequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "CHEQUE-STATUS-FOREIGN-LINK",
                amount = 50_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/09/10",
                type = ChequeType.PAYABLE,
                invoiceId = ownerInvoiceId,
                invoiceNumber = "CHEQUE-STATUS-OWNER"
            )
        )
        repository.insertInvoicePayments(
            listOf(
                InvoicePayment(
                    invoiceId = targetInvoiceId,
                    invoiceNumber = "CHEQUE-STATUS-TARGET",
                    method = PaymentMethod.CHEQUE,
                    amount = 50_000L,
                    chequeId = chequeId,
                    trackingNumber = "CHEQUE-STATUS-FOREIGN-LINK"
                )
            )
        )
        val targetPayment = repository.getPaymentsForInvoiceDirect(targetInvoiceId).single()

        val result = runCatching { repository.bounceCheque(chequeId, "آزمون لینک اشتباه") }

        assertEquals(false, result.isSuccess)
        assertEquals(ChequeStatus.PENDING, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertEquals(targetPayment, repository.getPaymentsForInvoiceDirect(targetInvoiceId).single())
        assertEquals(ownerInvoiceId, db.chequeDao().getChequeByIdDirect(chequeId)!!.invoiceId)
    }

    @Test
    fun clearing_cheque_rejects_payment_linked_to_a_different_invoice_before_bank_effects() = runBlocking {
        val ownerInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-CLEAR-OWNER",
                type = "خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 25_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val otherInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-CLEAR-OTHER",
                type = "خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 25_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب کنترل چک", type = "بانک", currentBalance = 500_000L)
        )
        val chequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "CHEQUE-CLEAR-CONFLICT",
                amount = 25_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/09/10",
                type = ChequeType.PAYABLE,
                invoiceId = ownerInvoiceId,
                invoiceNumber = "CHEQUE-CLEAR-OWNER"
            )
        )
        repository.insertInvoicePayments(
            listOf(
                InvoicePayment(
                    invoiceId = otherInvoiceId,
                    invoiceNumber = "CHEQUE-CLEAR-OTHER",
                    method = PaymentMethod.CHEQUE,
                    amount = 25_000L,
                    chequeId = chequeId,
                    trackingNumber = "CHEQUE-CLEAR-CONFLICT"
                )
            )
        )

        val result = runCatching { repository.clearCheque(chequeId, bankId) }

        assertEquals(false, result.isSuccess)
        assertEquals(500_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.PENDING, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertEquals(
            0,
            db.transactionDao().getTransactionsForInvoiceDirect("CHEQUE-CLEAR-OWNER").size
        )
    }

    @Test
    fun clearing_legacy_cheque_with_dangling_invoice_id_does_not_touch_invoice_with_same_number() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک قدیمی", type = "تأمین‌کننده")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک قدیمی", type = "بانک", currentBalance = 210_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-DANGLING-CHEQUE-INVOICE",
                type = "خرید",
                customerId = customerId,
                customerName = "تأمین‌کننده چک قدیمی",
                dateShamsi = "1405/09/07",
                finalTotal = 30_000L,
                paidAmount = 10_000L,
                remainingBalance = 20_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 10_000L,
                    bankAccountId = bankId
                )
            )
        )
        val chequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "LEGACY-DANGLING-CHEQUE-01",
                amount = 30_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/09/10",
                type = ChequeType.PAYABLE,
                invoiceId = 999_999L,
                invoiceNumber = "LEGACY-DANGLING-CHEQUE-INVOICE"
            )
        )
        val originalPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val originalCustomerBalance = db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance

        repository.clearCheque(chequeId, bankId)

        assertEquals(170_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.CLEARED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        val unchangedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(10_000L, unchangedInvoice.paidAmount)
        assertEquals(20_000L, unchangedInvoice.remainingBalance)
        assertEquals(originalPayment, repository.getPaymentsForInvoiceDirect(invoiceId).single())
        assertEquals(originalCustomerBalance, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
    }

    @Test
    fun new_invoice_with_blank_date_defaults_to_today() = runBlocking {
        val invoiceNumber = "INVOICE-DATE-DEFAULT-TODAY"
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                status = "پیش‌نویس"
            ),
            emptyList()
        )

        val saved = db.invoiceDao().getInvoiceByIdDirect(invoiceId)
        assertNotNull(saved)
        assertEquals(PersianDateHelper.getTodayPersianString(), saved!!.dateShamsi)
    }

    @Test
    fun editing_legacy_invoice_with_blank_date_preserves_existing_date() = runBlocking {
        val originalDate = "1405/09/02"
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INVOICE-DATE-PRESERVE-LEGACY",
                type = "فروش",
                dateShamsi = originalDate,
                status = "پیش‌نویس"
            ),
            emptyList()
        )
        val saved = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        repository.saveInvoiceWithItems(saved.copy(dateShamsi = ""), emptyList())

        assertEquals(originalDate, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.dateShamsi)
    }
}
