package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
import com.example.data.repository.InventoryCostMapper
import com.example.data.repository.MovingAverageCosting
import com.example.util.BackupHelper
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper
import com.example.util.planChequeTransferRestore
import com.example.util.validateChequeTransferRestoreRecord
import com.example.util.validateChequeTransferRestoreRelations
import com.example.util.planReturnedChequeRestore
import com.example.util.planReturnedChequeEventRestore
import com.example.util.orderReturnedChequeEventsForRestore
import com.example.util.matchesReturnedChequeCaseRestoreReadback
import com.example.ui.viewmodel.calculateGrossProfit
import com.example.ui.viewmodel.calculateInvoiceGrossProfits
import com.example.ui.viewmodel.calculateNetProfit
import com.example.ui.viewmodel.calculateStockShortages
import com.example.ui.viewmodel.calculateNetSalesAndPurchases
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V8IntegrationTest {

    @Test
    fun test_cheque_transfer_restore_relations_reject_cross_linked_payments_and_transactions() {
        val cheque = Cheque(
            id = 11L, chequeNumber = "RELATION-CHECK-11", amount = 50_000L,
            bankName = "بانک آزمون", dueDateShamsi = "1405/10/20",
            type = ChequeType.RECEIVABLE, invoiceId = 101L
        )
        val sourceInvoice = Invoice(id = 101L, invoiceNumber = "RELATION-SALE-101", type = "فروش")
        val destinationInvoice = Invoice(id = 202L, invoiceNumber = "RELATION-PURCHASE-202", type = "خرید")
        val sourcePayment = InvoicePayment(
            id = 301L, invoiceId = 101L, invoiceNumber = sourceInvoice.invoiceNumber,
            method = PaymentMethod.CHEQUE, amount = 50_000L, chequeId = 11L,
            trackingNumber = cheque.chequeNumber
        )
        val destinationPayment = InvoicePayment(
            id = 302L, invoiceId = 202L, invoiceNumber = destinationInvoice.invoiceNumber,
            method = PaymentMethod.RECEIVED_CHEQUE, amount = 50_000L, chequeId = 11L,
            trackingNumber = cheque.chequeNumber
        )
        val purchaseTransaction = FinancialTransaction(
            id = 401L, type = "پرداخت_به_تأمین_کننده", amount = 50_000L,
            paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
            referenceInvoiceNumber = destinationInvoice.invoiceNumber,
            trackingNumber = cheque.chequeNumber, invoicePaymentId = destinationPayment.id
        )
        val invoiceMap = mapOf(sourceInvoice.id to sourceInvoice, destinationInvoice.id to destinationInvoice)
        val paymentMap = mapOf(sourcePayment.id to sourcePayment, destinationPayment.id to destinationPayment)
        val transactionMap = mapOf(purchaseTransaction.id to purchaseTransaction)
        val chequeMap = mapOf(cheque.id to cheque)
        val purchaseTransfer = ChequeTransferRecord(
            id = 501L, chequeId = cheque.id, sourceInvoiceId = sourceInvoice.id,
            sourceInvoicePaymentId = sourcePayment.id,
            destinationType = ChequeTransferDestination.PURCHASE_INVOICE,
            destinationInvoiceId = destinationInvoice.id,
            destinationInvoicePaymentId = destinationPayment.id,
            destinationFinancialTransactionId = purchaseTransaction.id,
            recipientName = "تأمین‌کننده", amount = cheque.amount,
            transferredDateShamsi = "1405/09/20"
        )
        validateChequeTransferRestoreRelations(purchaseTransfer, chequeMap, invoiceMap, paymentMap, transactionMap)
        assertThrows(IllegalArgumentException::class.java) {
            validateChequeTransferRestoreRelations(
                purchaseTransfer.copy(sourceInvoicePaymentId = destinationPayment.id),
                chequeMap, invoiceMap, paymentMap, transactionMap
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateChequeTransferRestoreRelations(
                purchaseTransfer.copy(destinationInvoicePaymentId = sourcePayment.id),
                chequeMap, invoiceMap, paymentMap, transactionMap
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateChequeTransferRestoreRelations(
                purchaseTransfer.copy(destinationFinancialTransactionId = 999L),
                chequeMap, invoiceMap, paymentMap, transactionMap
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateChequeTransferRestoreRelations(
                purchaseTransfer, mapOf(cheque.id to cheque.copy(amount = 49_999L)),
                invoiceMap, paymentMap, transactionMap
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateChequeTransferRestoreRelations(
                purchaseTransfer, chequeMap, invoiceMap, paymentMap,
                mapOf(purchaseTransaction.id to purchaseTransaction.copy(trackingNumber = "OTHER-CHEQUE"))
            )
        }
        val expenseTransaction = FinancialTransaction(
            id = 402L, type = "هزینه", amount = cheque.amount,
            paymentMethod = PaymentMethod.RECEIVED_CHEQUE, trackingNumber = cheque.chequeNumber
        )
        val expenseTransfer = ChequeTransferRecord(
            id = 502L, chequeId = cheque.id, destinationType = ChequeTransferDestination.EXPENSE,
            destinationFinancialTransactionId = expenseTransaction.id,
            recipientName = "گیرنده هزینه", amount = cheque.amount,
            transferredDateShamsi = "1405/09/20"
        )
        validateChequeTransferRestoreRelations(
            expenseTransfer, chequeMap, emptyMap(), emptyMap(), mapOf(expenseTransaction.id to expenseTransaction)
        )
        assertThrows(IllegalArgumentException::class.java) {
            validateChequeTransferRestoreRelations(
                expenseTransfer, chequeMap, emptyMap(), emptyMap(),
                mapOf(expenseTransaction.id to expenseTransaction.copy(type = "درآمد_متفرقه"))
            )
        }
        val manualTransfer = ChequeTransferRecord(
            id = 503L, chequeId = cheque.id, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده مستقل", amount = cheque.amount, transferredDateShamsi = "1405/09/20"
        )
        validateChequeTransferRestoreRelations(manualTransfer, chequeMap, emptyMap(), emptyMap(), emptyMap())
    }



    @Test
    fun test_product_edit_cannot_overwrite_stock_and_initial_stock_creates_movement(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای محافظت موجودی", currentStock = 5.5)
        )
        val initialMovements = db.stockDao().getAllMovementsDirect()
            .filter { it.productId == productId }
        assertEquals(1, initialMovements.size)
        assertEquals(0.0, initialMovements.single().previousStock, 0.001)
        assertEquals(5.5, initialMovements.single().newStock, 0.001)
        assertEquals(5.5, initialMovements.single().quantity, 0.001)

        val current = db.productDao().getProductByIdDirect(productId)!!
        repository.saveProduct(
            current.copy(name = "کالای ویرایش‌شده", currentStock = 99.0)
        )
        val saved = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(5.5, saved.currentStock, 0.001)
        assertEquals("کالای ویرایش‌شده", saved.name)
        assertEquals(
            1,
            db.stockDao().getAllMovementsDirect().count { it.productId == productId }
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveProduct(saved.copy(isService = true, currentStock = 0.0))
            }
        }
        assertEquals(5.5, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)

        val productWithZeroButHistoricalStock = repository.saveProduct(
            Product(name = "کالای دارای گردش انبار", currentStock = 0.0)
        )
        repository.recordManualStockAdjustment(productWithZeroButHistoricalStock, 2.0, "ورود_دستی", "ورود آزمایشی")
        repository.recordManualStockAdjustment(productWithZeroButHistoricalStock, -2.0, "خروج_دستی", "خروج آزمایشی")
        val zeroStockProduct = db.productDao().getProductByIdDirect(productWithZeroButHistoricalStock)!!
        assertEquals(0.0, zeroStockProduct.currentStock, 0.001)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveProduct(zeroStockProduct.copy(isService = true))
            }
        }
        assertFalse(db.productDao().getProductByIdDirect(productWithZeroButHistoricalStock)!!.isService)
    }


    @Test
    fun test_finalized_invoice_rejects_excessive_line_discount_and_preserves_unchanged_legacy_line(): Unit = runBlocking {
        val serviceId = repository.saveProduct(
            Product(name = "خدمت آزمون تخفیف ردیف", isService = true)
        )
        val legacyInvalidLine = InvoiceItem(
            productId = serviceId,
            productName = "خدمت آزمون تخفیف ردیف",
            quantity = 1.0,
            unitPrice = 100L,
            discount = 150L,
            totalPrice = 0L
        )
        val invalidFinalized = Invoice(
            invoiceNumber = "LINE-DISCOUNT-OVER-01",
            type = "فروش",
            subtotal = 0L,
            discountAmount = 0L,
            finalTotal = 0L,
            status = "قطعی"
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(invalidFinalized, listOf(legacyInvalidLine)) }
        }
        assertTrue(db.invoiceDao().getAllInvoicesDirect().isEmpty())

        // Simulate an older draft saved before line-level discount validation existed.
        // Finalizing it unchanged must remain possible for backward compatibility.
        val legacyDraftId = repository.saveInvoiceWithItems(
            invalidFinalized.copy(invoiceNumber = "LINE-DISCOUNT-LEGACY-01", status = "پیش‌نویس"),
            listOf(legacyInvalidLine)
        )
        val legacyDraft = db.invoiceDao().getInvoiceByIdDirect(legacyDraftId)!!
        val persistedLegacyLine = db.invoiceDao().getItemsForInvoiceDirect(legacyDraftId).single()
        repository.saveInvoiceWithItems(
            legacyDraft.copy(status = "قطعی"),
            listOf(persistedLegacyLine)
        )
        val finalizedLegacy = db.invoiceDao().getInvoiceByIdDirect(legacyDraftId)!!
        val finalizedLegacyLine = db.invoiceDao().getItemsForInvoiceDirect(legacyDraftId).single()
        assertEquals("قطعی", finalizedLegacy.status)
        assertEquals(150L, finalizedLegacyLine.discount)
        assertEquals(0L, finalizedLegacyLine.totalPrice)
    }

    @Test
    fun test_currency_input_formatting_preserves_negative_balances(): Unit {
        assertEquals("-۱۰.۳۴۵.۷۶۴.۹۰۸", CurrencyFormatter.formatInput("-10345764908"))
        assertEquals(-10345764908L, CurrencyFormatter.parseLongInput("-۱۰.۳۴۵.۷۶۴.۹۰۸"))
        assertEquals("-", CurrencyFormatter.formatInput("-"))
    }


    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: BusinessRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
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
    fun test_restore_accepts_legacy_v5_without_returned_cheque_arrays(): Unit = runBlocking {
        val legacy = JSONObject().put("version", 5).put("schemaVersion", 5)
        assertTrue(BackupHelper.restoreBackupFromJson(legacy.toString(), repository))
    }


    @Test
    fun test_restore_accepts_legacy_backup_envelopes_v1_through_v5(): Unit = runBlocking {
        for (legacyVersion in 1..5) {
            val legacyDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val legacyRepository = BusinessRepository(legacyDb)
                val legacy = JSONObject()
                    .put("version", legacyVersion)
                    .put("schemaVersion", legacyVersion)
                assertTrue(
                    "Legacy backup version $legacyVersion should remain restorable",
                    BackupHelper.restoreBackupFromJson(legacy.toString(), legacyRepository)
                )
            } finally {
                legacyDb.close()
            }
        }
    }

    @Test
    fun test_v6_restore_rejects_missing_returned_cheque_arrays_before_any_write(): Unit = runBlocking {
        val before = repository.getSettingsDirect()
        val backup = JSONObject()
            .put("version", 6)
            .put("schemaVersion", 6)
            .put("settings", JSONObject().put("businessName", "نباید اعمال شود"))
            .put("transactions", JSONArray())
            .put("returned_cheque_cases", JSONArray())

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(before, repository.getSettingsDirect())
    }

    @Test
    fun test_v6_restore_rejects_wrong_array_type_and_malformed_case_before_any_write(): Unit = runBlocking {
        val before = repository.getSettingsDirect()
        val wrongType = JSONObject()
            .put("version", 6).put("schemaVersion", 6)
            .put("settings", JSONObject().put("businessName", "نباید اعمال شود"))
            .put("returned_cheque_cases", "not-an-array")
            .put("returned_cheque_case_events", JSONArray())
            .put("transactions", JSONArray())
        assertFalse(BackupHelper.restoreBackupFromJson(wrongType.toString(), repository))
        assertEquals(before, repository.getSettingsDirect())

        val malformedRow = JSONObject()
            .put("version", 6).put("schemaVersion", 6)
            .put("settings", JSONObject().put("businessName", "نباید اعمال شود"))
            .put("returned_cheque_cases", JSONArray().put(JSONObject().put("id", 1)))
            .put("returned_cheque_case_events", JSONArray())
            .put("transactions", JSONArray())
        assertFalse(BackupHelper.restoreBackupFromJson(malformedRow.toString(), repository))
        assertEquals(before, repository.getSettingsDirect())
    }

    @Test
    fun test_v6_restore_rejects_event_with_missing_case_reference_before_any_write(): Unit = runBlocking {
        val before = repository.getSettingsDirect()
        val caseRow = JSONObject()
            .put("id", 1L)
            .put("originalChequeId", 10L)
            .put("customerId", 20L)
            .put("originalChequeNumberSnapshot", "CHK-10")
            .put("drawerNameSnapshot", "مشتری آزمون")
            .put("faceAmount", 1_000L)
            .put("currency", "IRR")
            .put("openedAt", 100L)
            .put("openedDateShamsi", "1405/10/01")
            .put("state", ReturnedChequeCaseState.OPEN_UNRESOLVED)
            .put("updatedAt", 100L)
        val eventRow = JSONObject()
            .put("id", 2L)
            .put("caseId", 999L)
            .put("eventType", ReturnedChequeCaseEventType.RETURNED_BY_ENDORSER_TO_BUSINESS)
            .put("effectiveAt", 110L)
            .put("effectiveDateShamsi", "1405/10/02")
            .put("createdAt", 110L)
            .put("idempotencyKey", "case-1-returned")
        val backup = JSONObject()
            .put("version", 6).put("schemaVersion", 6)
            .put("settings", JSONObject().put("businessName", "نباید اعمال شود"))
            .put("returned_cheque_cases", JSONArray().put(caseRow))
            .put("returned_cheque_case_events", JSONArray().put(eventRow))
            .put("transactions", JSONArray())

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(before, repository.getSettingsDirect())
    }

    @Test
    fun test_restore_refuses_conflicting_customer_id_without_overwriting_current_data_1(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری فعلی", phone = "09120000001", code = "CUS-001", currentBalance = 750_000L)
        )
        val oldBackup = JSONObject().put(
            "customers",
            JSONArray().put(
                JSONObject()
                    .put("id", customerId)
                    .put("name", "شخص دیگری")
                    .put("phone", "09350000002")
                    .put("code", "CUS-999")
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(oldBackup.toString(), repository))
        val unchanged = db.customerDao().getCustomerByIdDirect(customerId)!!
        assertEquals("مشتری فعلی", unchanged.name)
        assertEquals("09120000001", unchanged.phone)
        assertEquals(750_000L, unchanged.currentBalance)
    }

    @Test
    fun test_restore_merges_older_backup_without_overwriting_current_account_or_invoice_data_2(): Unit = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "بانک فعلی", type = "بانک", accountNumber = "12345", currentBalance = 9_500_000L)
        )
        val customerId = repository.saveCustomer(Customer(name = "مشتری فعلی", currentBalance = 700_000L))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RESTORE-MERGE-01",
                customerId = customerId,
                customerName = "مشتری فعلی",
                dateShamsi = "1405/09/01",
                subtotal = 1_000_000L,
                finalTotal = 1_000_000L,
                paidAmount = 300_000L,
                remainingBalance = 700_000L,
                notes = "یادداشت فعلی"
            ),
            emptyList()
        )

        val olderBackup = JSONObject()
            .put("accounts", JSONArray().put(
                JSONObject()
                    .put("id", accountId)
                    .put("title", "بانک فعلی")
                    .put("type", "بانک")
                    .put("accountNumber", "12345")
                    .put("currentBalance", 100_000L)
            ))
            .put("invoices", JSONArray().put(
                JSONObject()
                    .put("id", invoiceId)
                    .put("invoiceNumber", "RESTORE-MERGE-01")
                    .put("type", "فروش")
                    .put("customerId", customerId)
                    .put("customerName", "مشتری قدیمی")
                    .put("dateShamsi", "1405/08/01")
                    .put("subtotal", 500_000L)
                    .put("finalTotal", 500_000L)
                    .put("paidAmount", 0L)
                    .put("remainingBalance", 500_000L)
                    .put("notes", "نسخه قدیمی")
            ))

        assertTrue(BackupHelper.restoreBackupFromJson(olderBackup.toString(), repository))
        assertEquals(9_500_000L, repository.getAccountByIdDirect(accountId)!!.currentBalance)

        val preservedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(1_000_000L, preservedInvoice.finalTotal)
        assertEquals(300_000L, preservedInvoice.paidAmount)
        assertEquals(700_000L, preservedInvoice.remainingBalance)
        assertEquals("یادداشت فعلی", preservedInvoice.notes)
    }

    @Test
    fun test_strict_persian_date_validation_checks_month_lengths_and_leap_years_3(): Unit {
        assertTrue(PersianDateHelper.isValidPersianDate(1405, 10, 30))
        assertFalse(PersianDateHelper.isValidPersianDate(1405, 10, 31))
        assertTrue(PersianDateHelper.isValidPersianDate(1403, 12, 30))
        assertFalse(PersianDateHelper.isValidPersianDate(1404, 12, 30))
        assertFalse(PersianDateHelper.isValidPersianDate(1405, 13, 1))
        assertFalse(PersianDateHelper.isValidPersianDate(1405, 1, 32))
        assertEquals("۱۴۰۵/۱۰/۳۰", PersianDateHelper.formatDateInput("۱۴۰۵1۰۳۰"))
        assertEquals("1405/10/30", PersianDateHelper.normalizeAndValidateDate("۱۴۰۵/۱۰/۳۰"))
        assertThrows(IllegalArgumentException::class.java) {
            PersianDateHelper.normalizeAndValidateDate("۱۴۰۵/۱۰/۳۱")
        }
    }

    @Test
    fun test_loan_installment_due_dates_are_normalized_and_invalid_dates_rejected_4(): Unit = runBlocking {
        val loanId = repository.saveLoan(
            Loan(loanName = "وام آزمایشی", bankName = "بانک آزمایشی", totalAmount = 10_000_000L)
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addLoanInstallment(
                    LoanInstallment(loanId = loanId, dueDateShamsi = "۱۴۰۵/۱۰/۳۱", amount = 1_000_000L)
                )
            }
        }
        repository.addLoanInstallment(
            LoanInstallment(loanId = loanId, dueDateShamsi = "۱۴۰۵-۱۰-۳۰", amount = 1_000_000L)
        )
        val saved = repository.getInstallments(loanId).first().single()
        assertEquals("1405/10/30", saved.dueDateShamsi)
    }

    @Test
    fun test_loan_with_installment_history_cannot_be_deleted_and_paid_installment_is_protected() = runBlocking {
        val loanId = repository.saveLoan(
            Loan(loanName = "وام دارای سابقه", bankName = "بانک آزمایشی", totalAmount = 5_000_000L)
        )
        val installmentId = repository.addLoanInstallment(
            LoanInstallment(
                loanId = loanId,
                dueDateShamsi = "1405/10/20",
                amount = 500_000L,
                isPaid = true,
                paidAt = System.currentTimeMillis()
            )
        )
        val loan = db.loanDao().getAllLoansDirect().single()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteLoan(loan) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteLoanInstallment(installmentId) }
        }

        assertEquals(1, db.loanDao().getAllLoansDirect().size)
        val preserved = db.loanDao().getAllInstallmentsDirect().single()
        assertEquals(installmentId, preserved.id)
        assertTrue(preserved.isPaid)
        assertEquals(500_000L, preserved.amount)
    }

    @Test
    fun test_paid_loan_installment_cannot_be_edited_or_deleted_but_unpaid_installment_can_be_removed() = runBlocking {
        val loanId = repository.saveLoan(
            Loan(loanName = "وام آزمایشی", bankName = "بانک", totalAmount = 2_000_000L)
        )
        val paidId = repository.addLoanInstallment(
            LoanInstallment(
                loanId = loanId,
                dueDateShamsi = "1405/10/20",
                amount = 400_000L,
                isPaid = true,
                paidAt = System.currentTimeMillis()
            )
        )
        val paid = db.loanDao().getAllInstallmentsDirect().single()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.updateLoanInstallment(paid.copy(amount = 900_000L)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteLoanInstallment(paidId) }
        }
        assertEquals(400_000L, db.loanDao().getAllInstallmentsDirect().single().amount)

        repository.setLoanInstallmentPaid(paid, false)
        repository.updateLoanInstallment(paid.copy(isPaid = false, amount = 450_000L))
        assertEquals(450_000L, db.loanDao().getAllInstallmentsDirect().single().amount)
        repository.deleteLoanInstallment(paidId)
        assertTrue(db.loanDao().getAllInstallmentsDirect().isEmpty())
    }

    @Test
    fun test_cheque_clearing_rejects_invalid_action_date_without_changing_balances_or_status_5(): Unit { runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "بانک آزمایشی", type = "بانک", currentBalance = 5_000_000L)
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "CLEAR-DATE-01",
                amount = 1_000_000L,
                bankName = "بانک آزمایشی",
                dueDateShamsi = "۱۴۰۵/۱۰/۲۰",
                type = ChequeType.RECEIVABLE
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.clearCheque(chequeId, bankId, "۱۴۰۵/۱۰/۳۱") }
        }
        assertEquals(ChequeStatus.PENDING, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertEquals(5_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    } }

    @Test
    fun test_invoice_created_cheque_rejects_invalid_due_date_before_saving_invoice_effects_6(): Unit { runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده آزمایشی", type = "تأمین‌کننده"))
        val productId = repository.saveProduct(
            Product(name = "کالای آزمایشی", purchasePrice = 1_000_000L, salePrice = 1_500_000L, currentStock = 0.0)
        )
        val invoice = Invoice(
            invoiceNumber = "DATE-INV-01",
            type = "خرید",
            customerId = supplierId,
            customerName = "تأمین‌کننده آزمایشی",
            dateShamsi = "۱۴۰۵/۰۹/۰۱",
            subtotal = 1_000_000L,
            finalTotal = 1_000_000L,
            paidAmount = 1_000_000L,
            remainingBalance = 0L,
            paymentMethod = PaymentMethod.CHEQUE
        )
        val item = InvoiceItem(
            productId = productId,
            productName = "کالای آزمایشی",
            quantity = 1.0,
            unitPrice = 1_000_000L,
            totalPrice = 1_000_000L
        )
        val invalidPayment = InvoicePayment(
            invoiceNumber = "DATE-INV-01",
            method = PaymentMethod.CHEQUE,
            amount = 1_000_000L,
            trackingNumber = "DATE-CHEQUE-01",
            notes = "سررسید: ۱۴۰۵/۱۰/۳۱"
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(invoice, listOf(item), listOf(invalidPayment)) }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("DATE-INV-01"))
        assertTrue(db.chequeDao().getChequesForInvoiceDirect("DATE-INV-01").isEmpty())

        val validPayment = invalidPayment.copy(notes = "سررسید: ۱۴۰۵-۱۰-۳۰")
        repository.saveInvoiceWithItems(invoice, listOf(item), listOf(validPayment))
        val savedCheque = db.chequeDao().getChequesForInvoiceDirect("DATE-INV-01").single()
        assertEquals("1405/10/30", savedCheque.dueDateShamsi)
    } }

    @Test
    fun test_cheque_endorsement_rejects_invalid_dates_and_stores_normalized_persian_dates_7(): Unit { runBlocking {
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "DATE-TEST-01",
                amount = 1_000_000L,
                bankName = "ملت",
                drawerName = "مشتری آزمایشی",
                dueDateShamsi = "۱۴۰۵/۱۰/۲۰",
                status = ChequeStatus.PENDING,
                type = ChequeType.RECEIVABLE
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.transferReceivableCheque(
                    chequeId,
                    "تأمین‌کننده آزمایشی",
                    "۱۴۰۵/۱۰/۳۱"
                )
            }
        }
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )

        repository.transferReceivableCheque(
            chequeId,
            "تأمین‌کننده آزمایشی",
            "۱۴۰۵-۰۹-۰۵"
        )
        val transferred = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ChequeStatus.TRANSFERRED, transferred.status)
        assertEquals("1405/09/05", transferred.transferredDateShamsi)
    } }

    @Test
    fun test_persian_and_arabic_digit_conversion_and_decimal_parsing_work_consistently_8(): Unit {
        assertEquals("10345764908", PersianDateHelper.toEnglishDigits("۱۰۳۴۵۷۶۴۹۰۸"))
        assertEquals("1405/08/25", PersianDateHelper.toEnglishDigits("١٤٠٥/٠٨/٢٥"))
        assertEquals("۱۰.۳۴۵.۷۶۴.۹۰۸", CurrencyFormatter.formatInput("10345764908"))
        assertEquals("۱۰.۳۴۵.۷۶۴.۹۰۸", CurrencyFormatter.formatAmount(10345764908L, "", false))
        assertEquals("-۱.۰۳۴", CurrencyFormatter.formatAmount(-1034L, "", false))
        assertEquals("۱۲.۳۴۵٫۵ عدد", CurrencyFormatter.formatQuantity(12345.5, "عدد"))
        assertEquals(10345764908L, CurrencyFormatter.parseLongInput("۱۰.۳۴۵.۷۶۴.۹۰۸"))
        assertEquals(9.5, CurrencyFormatter.parseDoubleInput("۹.۵")!!, 0.001)
        assertEquals(12.25, CurrencyFormatter.parseDoubleInput("۱۲٫۲۵")!!, 0.001)
        assertEquals("۱.۰۰۰٫۵", CurrencyFormatter.formatQuantityInput("1000.5"))
        assertEquals(1000.5, CurrencyFormatter.parseDoubleInput("۱.۰۰۰٫۵")!!, 0.001)
        assertEquals("۱.۰۰۰٫۵", CurrencyFormatter.formatQuantityInput("۱.۰۰۰.۵"))
        assertEquals(1000.5, CurrencyFormatter.parseDoubleInput("۱.۰۰۰.۵")!!, 0.001)
        assertEquals("۱.۰۰۰", CurrencyFormatter.formatQuantityInput("1000"))
        assertEquals(1000.0, CurrencyFormatter.parseDoubleInput("۱.۰۰۰")!!, 0.001)
        assertEquals(1000.5, CurrencyFormatter.parseDoubleInput("1.000,5")!!, 0.001)
        assertEquals("-۱.۰۰۰٫۵", CurrencyFormatter.formatQuantityInput("-1000.5"))
        assertEquals(-1000.5, CurrencyFormatter.parseDoubleInput("-۱.۰۰۰٫۵")!!, 0.001)
        // Non-amount identifiers should retain Persian digits without 3-digit grouping dots
        assertEquals("۰۹۱۲۳۴۵۶۷۸۹", PersianDateHelper.toPersianDigits("09123456789"))
    }

    @Test
    fun test_receivable_cheque_endorsement_preserves_history_and_blocks_double_spending_or_bank_impact_9(): Unit { runBlocking {
        val bankId = repository.saveAccount(BankAccount(title = "ملت", type = "بانک", currentBalance = 50_000_000L))
        val custId = repository.saveCustomer(Customer(name = "فروشگاه آلفا", type = "مشتری"))

        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "7788990011",
                amount = 15_000_000L,
                bankName = "تجارت",
                drawerName = "آلفا",
                customerId = custId,
                customerName = "فروشگاه آلفا",
                dueDateShamsi = "۱۴۰۵/۱۰/۲۰",
                status = ChequeStatus.PENDING,
                type = ChequeType.RECEIVABLE
            )
        )

        repository.transferReceivableCheque(chequeId, "تأمین‌کننده بهار", "۱۴۰۵/۰۹/۰۵", "بابت خرید")

        val endorsed = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ChequeStatus.TRANSFERRED, endorsed.status)
        assertEquals("تأمین‌کننده بهار", endorsed.transferredToName)
        assertEquals("1405/09/05", endorsed.transferredDateShamsi)
        assertEquals("بابت خرید", endorsed.transferNotes)
        assertEquals(15_000_000L, endorsed.amount)
        assertEquals("فروشگاه آلفا", endorsed.customerName)

        // Bank balance remains untouched when endorsing receivable cheque
        assertEquals(50_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        // Forbid clearing, re-endorsing, bouncing, or deleting an endorsed cheque.
        // A bounced endorsed cheque needs a dedicated reversal workflow for the
        // recipient-side settlement; the generic bounce path must fail atomically.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.clearCheque(chequeId, bankId) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.bounceCheque(chequeId, "برگشت چک پس از واگذاری") }
        }
        val afterRejectedBounce = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ChequeStatus.TRANSFERRED, afterRejectedBounce.status)
        assertEquals("تأمین‌کننده بهار", afterRejectedBounce.transferredToName)
        assertEquals("1405/09/05", afterRejectedBounce.transferredDateShamsi)
        assertEquals(50_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.transferReceivableCheque(chequeId, "شخص دوم", "۱۴۰۵/۰۹/۰۶") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteCheque(endorsed) }
        }
    } }

    @Test
    fun test_cheque_book_enforces_used_delete_guard_range_normalized_duplicate_leaves_and_purchase_invoice_linking_10(): Unit { runBlocking {
        val bankId = repository.saveAccount(BankAccount(title = "جاری ملی", type = "بانک", currentBalance = 100_000_000L))
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده پارس", type = "تأمین‌کننده"))
        val prodId = repository.saveProduct(Product(name = "کالا ۱", purchasePrice = 1_000_000L, salePrice = 1_500_000L, currentStock = 0.0))

        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId,
                bankTitle = "بانک ملی",
                seriesNumber = "SR-100",
                startNumber = 1001L,
                endNumber = 1010L,
                totalLeaves = 10
            )
        )

        // 1. Out-of-range leaf rejected
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    Cheque(
                        chequeNumber = "1050",
                        amount = 2_000_000L,
                        bankName = "بانک ملی",
                        dueDateShamsi = "۱۴۰۵/۱۰/۱۰",
                        type = ChequeType.PAYABLE,
                        chequeBookId = bookId
                    )
                )
            }
        }

        // 2. Manual payable cheque consumes 1 leaf
        val manualChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "1001",
                amount = 2_000_000L,
                bankName = "بانک ملی",
                dueDateShamsi = "۱۴۰۵/۱۰/۱۰",
                type = ChequeType.PAYABLE,
                chequeBookId = bookId
            )
        )
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)

        // Cheque type and cheque-book identity cannot be changed by editing an existing cheque.
        val otherBookId = repository.saveChequeBook(
            ChequeBook(bankTitle = "ملت", seriesNumber = "SR-OTHER", startNumber = 3001L, endNumber = 3010L, totalLeaves = 10)
        )
        val savedManualCheque = db.chequeDao().getChequeByIdDirect(manualChequeId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveCheque(savedManualCheque.copy(chequeBookId = otherBookId)) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveCheque(savedManualCheque.copy(type = ChequeType.RECEIVABLE)) }
        }
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertEquals(0, repository.getChequeBookById(otherBookId)!!.usedLeaves)

        // 3. Duplicate leaf with Persian digits is rejected
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    Cheque(
                        chequeNumber = "۱۰۰۱",
                        amount = 3_000_000L,
                        bankName = "بانک ملی",
                        dueDateShamsi = "۱۴۰۵/۱۰/۱۲",
                        type = ChequeType.PAYABLE,
                        chequeBookId = bookId
                    )
                )
            }
        }

        // 4. Purchase invoice cheque linked to book consumes next leaf
        val inv = Invoice(
            invoiceNumber = "خ-05-0001",
            type = "خرید",
            customerId = supplierId,
            customerName = "تأمین‌کننده پارس",
            dateShamsi = "۱۴۰۵/۰۹/۰۱",
            subtotal = 5_000_000L,
            finalTotal = 5_000_000L,
            paidAmount = 5_000_000L,
            remainingBalance = 0L,
            paymentMethod = PaymentMethod.CHEQUE,
            bankAccountId = bankId
        )
        val item = InvoiceItem(productId = prodId, productName = "کالا ۱", quantity = 5.0, unitPrice = 1_000_000L, totalPrice = 5_000_000L)
        val payment = InvoicePayment(
            invoiceNumber = "خ-05-0001",
            method = PaymentMethod.CHEQUE,
            amount = 5_000_000L,
            bankAccountId = bankId,
            bankAccountTitle = "بانک ملی",
            trackingNumber = "1002",
            notes = "بانک: بانک ملی | صادرکننده: مدیریت | سررسید: ۱۴۰۵/۱۰/۱۵ | دسته‌چک: $bookId | توضیحات: خرید"
        )
        val savedInvoiceId = repository.saveInvoiceWithItems(inv, listOf(item), listOf(payment))

        val bookAfter = repository.getChequeBookById(bookId)!!
        assertEquals(2, bookAfter.usedLeaves)
        assertEquals(8, bookAfter.remainingLeaves)

        // Deleting a still-pending invoice cheque must release its cheque-book leaf.
        val invoiceChequePayment = repository.getPaymentsForInvoiceDirect(savedInvoiceId).single()
        repository.deleteInvoicePayment(invoiceChequePayment)
        val bookAfterPaymentDeletion = repository.getChequeBookById(bookId)!!
        assertEquals(1, bookAfterPaymentDeletion.usedLeaves)
        assertEquals(9, bookAfterPaymentDeletion.remainingLeaves)

        // 5. Used chequebook cannot be deleted
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteChequeBook(bookAfter) }
        }

        // 6. Unused chequebook CAN be deleted
        val unusedBookId = repository.saveChequeBook(
            ChequeBook(bankTitle = "صادرات", seriesNumber = "SR-200", startNumber = 2001L, endNumber = 2010L, totalLeaves = 10)
        )
        repository.deleteChequeBook(repository.getChequeBookById(unusedBookId)!!)
        assertNull(repository.getChequeBookById(unusedBookId))
    } }

    @Test
    fun test_manual_customer_receipts_preserve_selected_immediate_payment_methods_and_balances(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب دریافت مستقل", type = "بانک", currentBalance = 0L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری دریافت مستقل", type = "مشتری", currentBalance = 1_000_000L)
        )

        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100_000L,
                customerId = customerId,
                customerName = "مشتری دریافت مستقل",
                bankAccountId = bankId,
                bankAccountName = "حساب دریافت مستقل",
                paymentMethod = "کارتخوان",
                description = "دریافت کارتخوان مستقل"
            )
        )
        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 200_000L,
                customerId = customerId,
                customerName = "مشتری دریافت مستقل",
                bankAccountId = bankId,
                bankAccountName = "حساب دریافت مستقل",
                paymentMethod = "حواله_بانکی",
                description = "دریافت حواله مستقل"
            )
        )

        val saved = repository.getTransactionsForCustomer(customerId).first()
            .filter { it.description.contains("مستقل") }
        assertEquals(2, saved.size)
        assertTrue(saved.any { it.paymentMethod == "کارتخوان" })
        assertTrue(saved.any { it.paymentMethod == "حواله_بانکی" })
        assertEquals(300_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(700_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        // Exercise the same selector-backed data path for expense and supplier payment.
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده روش پرداخت", type = "تأمین‌کننده", currentBalance = -500_000L)
        )
        repository.recordTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 50_000L,
                bankAccountId = bankId,
                bankAccountName = "حساب دریافت مستقل",
                paymentMethod = "کارتخوان",
                description = "هزینه کارتخوان مستقل"
            )
        )
        repository.recordTransaction(
            FinancialTransaction(
                type = "پرداخت_به_تأمین_کننده",
                amount = 75_000L,
                customerId = supplierId,
                customerName = "تأمین‌کننده روش پرداخت",
                bankAccountId = bankId,
                bankAccountName = "حساب دریافت مستقل",
                paymentMethod = "حواله_بانکی",
                description = "پرداخت حواله مستقل"
            )
        )

        val accountTransactions = repository.getTransactionsForAccountDirect(bankId)
        assertTrue(accountTransactions.any {
            it.description == "هزینه کارتخوان مستقل" && it.paymentMethod == "کارتخوان"
        })
        assertTrue(accountTransactions.any {
            it.description == "پرداخت حواله مستقل" && it.paymentMethod == "حواله_بانکی"
        })
        assertEquals(175_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-425_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
    }

    @Test
    fun test_customer_statement_filters_out_invoice_transactions_while_keeping_direct_transactions_11(): Unit { runBlocking {
        val bankId = repository.saveAccount(BankAccount(title = "صندوق", type = "صندوق", currentBalance = 0L))
        val custId = repository.saveCustomer(Customer(name = "رضا کریمی", type = "مشتری"))
        val prodId = repository.saveProduct(Product(name = "موس", salePrice = 1_000_000L, currentStock = 20.0))

        val inv = Invoice(
            invoiceNumber = "ف-05-0001",
            type = "فروش",
            customerId = custId,
            customerName = "رضا کریمی",
            dateShamsi = "۱۴۰۵/۰۹/۰۱",
            subtotal = 3_000_000L,
            finalTotal = 3_000_000L,
            paidAmount = 2_000_000L,
            remainingBalance = 1_000_000L,
            paymentMethod = "ترکیبی_همزمان",
            bankAccountId = bankId
        )
        val items = listOf(InvoiceItem(productId = prodId, productName = "موس", quantity = 3.0, unitPrice = 1_000_000L, totalPrice = 3_000_000L))
        val payments = listOf(
            InvoicePayment(invoiceNumber = "ف-05-0001", method = PaymentMethod.CASH, amount = 1_000_000L, bankAccountId = bankId, bankAccountTitle = "صندوق"),
            InvoicePayment(invoiceNumber = "ف-05-0001", method = PaymentMethod.CHEQUE, amount = 1_000_000L, trackingNumber = "554433", bankAccountId = bankId)
        )
        repository.saveInvoiceWithItems(inv, items, payments)

        // Direct standalone receipt from customer (not linked to any invoice)
        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 500_000L,
                customerId = custId,
                customerName = "رضا کریمی",
                bankAccountId = bankId,
                bankAccountName = "صندوق",
                description = "دریافت علی‌الحساب مستقل",
                dateShamsi = "۱۴۰۵/۰۹/۰۲"
            )
        )

        val customerInvoices = repository.getInvoicesByCustomer(custId).first()
        val allCustomerTxs = repository.getTransactionsForCustomer(custId).first()
        val directOnly = BusinessRepository.filterDirectCustomerTransactions(customerInvoices, allCustomerTxs)

        // Raw DB has the invoice cash tx + direct tx (2 items); filtered list has ONLY the direct tx (1 item)
        assertEquals(2, allCustomerTxs.size)
        assertEquals(1, directOnly.size)
        assertEquals("دریافت علی‌الحساب مستقل", directOnly.first().description)
    } }

    @Test
    fun test_editing_finalized_invoice_does_not_duplicate_invoice_or_break_cleared_cheque_and_restores_customer_balance_correctly_12(): Unit { runBlocking {
        val bankId = repository.saveAccount(BankAccount(title = "صندوق", type = "صندوق", currentBalance = 0L))
        val custId = repository.saveCustomer(Customer(name = "سارا احمدی", type = "مشتری"))
        val prodId = repository.saveProduct(Product(name = "کیبورد", salePrice = 2_000_000L, currentStock = 10.0))

        val initialInvId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "ف-05-0010",
                type = "فروش",
                customerId = custId,
                customerName = "سارا احمدی",
                dateShamsi = "۱۴۰۵/۰۹/۰۱",
                subtotal = 4_000_000L,
                finalTotal = 4_000_000L,
                paidAmount = 3_000_000L,
                remainingBalance = 1_000_000L,
                paymentMethod = "ترکیبی_همزمان",
                bankAccountId = bankId
            ),
            listOf(InvoiceItem(productId = prodId, productName = "کیبورد", quantity = 2.0, unitPrice = 2_000_000L, totalPrice = 4_000_000L)),
            listOf(
                InvoicePayment(invoiceNumber = "ف-05-0010", method = PaymentMethod.CASH, amount = 1_000_000L, bankAccountId = bankId),
                InvoicePayment(invoiceNumber = "ف-05-0010", method = PaymentMethod.CHEQUE, amount = 2_000_000L, trackingNumber = "881122", bankAccountId = bankId)
            )
        )

        // Clear the cheque before editing the invoice
        val initialCheque = db.chequeDao().getChequesForInvoiceDirect("ف-05-0010").single()
        repository.clearCheque(initialCheque.id, bankId, "۱۴۰۵/۰۹/۰۳")
        assertEquals(3_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance) // 1M cash + 2M cleared cheque

        // Edit the invoice in-place (qty 2 -> 3, keep both cash and cleared cheque)
        val loaded = repository.getInvoiceWithItemsDirect(initialInvId)!!
        val updatedInvoice = loaded.invoice.copy(subtotal = 6_000_000L, finalTotal = 6_000_000L, remainingBalance = 3_000_000L)
        val updatedItems = listOf(InvoiceItem(productId = prodId, productName = "کیبورد", quantity = 3.0, unitPrice = 2_000_000L, totalPrice = 6_000_000L))
        val returnedId = repository.saveInvoiceWithItems(updatedInvoice, updatedItems, loaded.payments)

        assertEquals(initialInvId, returnedId)
        assertEquals(1, repository.allInvoices.first().size)
        assertEquals(7.0, db.productDao().getProductByIdDirect(prodId)!!.currentStock, 0.001)
        // Customer owes 6M - 3M = 3M; bank still has 3M (cleared cheque was preserved cleanly)
        assertEquals(3_000_000L, db.customerDao().getCustomerByIdDirect(custId)!!.currentBalance)
        assertEquals(3_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        val chequesAfter = db.chequeDao().getChequesForInvoiceDirect("ف-05-0010")
        assertEquals(1, chequesAfter.size)
        assertEquals(ChequeStatus.CLEARED, chequesAfter.first().status)

        // Bounce cleared cheque -> reverses bank (3M -> 1M) & restores customer debt (3M -> 5M)
        repository.bounceCheque(chequesAfter.first().id, "عدم موجودی")
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(5_000_000L, db.customerDao().getCustomerByIdDirect(custId)!!.currentBalance)
        val bouncedData = repository.getInvoiceWithItemsDirect(initialInvId)!!
        val bouncedInv = bouncedData.invoice
        assertEquals(1_000_000L, bouncedInv.paidAmount)
        assertEquals(5_000_000L, bouncedInv.remainingBalance)

        // Editing after the bounce must rebuild ordinary invoice payments without
        // deleting the bank reversal transaction that documents the bounced cheque.
        val reversalBeforeEdit = db.transactionDao()
            .getTransactionsForInvoiceDirect("ف-05-0010")
            .filter { it.type == "برگشت_وصول_چک" && it.trackingNumber == chequesAfter.first().chequeNumber }
        assertEquals(1, reversalBeforeEdit.size)

        repository.saveInvoiceWithItems(
            bouncedInv.copy(subtotal = 6_000_000L, finalTotal = 6_000_000L, paidAmount = 1_000_000L, remainingBalance = 5_000_000L),
            bouncedData.items,
            bouncedData.payments
        )

        val reversalAfterEdit = db.transactionDao()
            .getTransactionsForInvoiceDirect("ف-05-0010")
            .filter { it.type == "برگشت_وصول_چک" && it.trackingNumber == chequesAfter.first().chequeNumber }
        assertEquals("Historical bounced-cheque bank reversal must remain in the ledger", 1, reversalAfterEdit.size)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(5_000_000L, db.customerDao().getCustomerByIdDirect(custId)!!.currentBalance)
    } }

    @Test
    fun test_backup_export_and_restore_preserves_endorsed_cheques_notes_loans_installments_and_reads_legacy_v1_backup_13(): Unit { runBlocking {
        // 1. Seed V8 records
        val loanId = repository.saveLoan(Loan(loanName = "وام تجهیز", bankName = "سپه", totalAmount = 200_000_000L))
        repository.addLoanInstallment(LoanInstallment(loanId = loanId, dueDateShamsi = "۱۴۰۵/۱۰/۰۱", amount = 20_000_000L, isPaid = true))
        repository.saveNote(Note(title = "پیگیری چک", content = "تماس با مشتری", dateShamsi = "۱۴۰۵/۰۹/۰۱", dueDateShamsi = "۱۴۰۵/۰۹/۰۵", isPrivateReminder = true))
        val chId = repository.saveCheque(Cheque(chequeNumber = "900111", amount = 10_000_000L, bankName = "صادرات", dueDateShamsi = "۱۴۰۵/۱۰/۰۱"))
        repository.transferReceivableCheque(chId, "آقای تهرانی", "۱۴۰۵/۰۹/۰۲", "خرج چک")
        repository.recordAudit("تست", "چک", chId, "گزارش تست", "۱۴۰۵/۰۹/۰۲")

        val json = BackupHelper.createBackupJson(repository)

        // Restore into brand-new clean database
        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val restoredRepo = BusinessRepository(restoredDb)
        assertTrue(BackupHelper.restoreBackupFromJson(json, restoredRepo))

        assertEquals(1, restoredDb.loanDao().getAllLoansDirect().size)
        assertEquals(1, restoredDb.loanDao().getAllInstallmentsDirect().size)
        assertTrue(restoredDb.loanDao().getAllInstallmentsDirect().first().isPaid)
        assertEquals(1, restoredDb.noteDao().getAllNotesDirect().size)
        assertTrue(restoredDb.noteDao().getAllNotesDirect().first().isPrivateReminder)
        val restoredCheque = restoredDb.chequeDao().getAllChequesDirect().first()
        assertEquals(ChequeStatus.TRANSFERRED, restoredCheque.status)
        assertEquals("آقای تهرانی", restoredCheque.transferredToName)
        assertEquals("1405/09/02", restoredCheque.transferredDateShamsi)
        assertEquals("Loan, installment, note, cheque creation, transfer, and explicit test logs must all survive backup restore", 6, restoredDb.auditLogDao().getAllDirect().size)

        // Restore legacy v1 backup missing notes/loans/installments/audit_logs/transferred* fields
        val legacyJson = """
            {
              "version": 1,
              "customers": [{"id": 50, "name": "مشتری قدیمی", "type": "مشتری", "currentBalance": 1200000}],
              "cheques": [{"id": 70, "chequeNumber": "445566", "amount": 5000000, "bankName": "ملت", "dueDateShamsi": "۱۴۰۳/۰۵/۱۰", "status": "در_انتظار_وصول"}]
            }
        """.trimIndent()
        assertTrue(BackupHelper.restoreBackupFromJson(legacyJson, restoredRepo))
        assertNotNull(restoredDb.customerDao().getCustomerByIdDirect(50))
        val legacyCheque = restoredDb.chequeDao().getChequeByIdDirect(70)!!
        assertEquals("445566", legacyCheque.chequeNumber)
        assertEquals("", legacyCheque.transferredToName)
        restoredDb.close()
    } }

    @Test
    fun test_room_sqlite_migration_from_v7_to_v8_and_v6_to_v8_preserves_existing_data_cleanly_14(): Unit {
        val dbName = "migration_test_v7_v8.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `cheques` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `chequeNumber` TEXT NOT NULL,
                                `amount` INTEGER NOT NULL,
                                `bankName` TEXT NOT NULL,
                                `branchName` TEXT NOT NULL,
                                `drawerName` TEXT NOT NULL,
                                `issueDateShamsi` TEXT NOT NULL,
                                `dueDateShamsi` TEXT NOT NULL,
                                `status` TEXT NOT NULL,
                                `type` TEXT NOT NULL,
                                `customerId` INTEGER,
                                `customerName` TEXT NOT NULL,
                                `invoiceNumber` TEXT NOT NULL,
                                `invoiceId` INTEGER,
                                `depositedBankAccountId` INTEGER,
                                `clearedDateShamsi` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `dateShamsi` TEXT NOT NULL,
                                `chequeBookId` INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO cheques (id, chequeNumber, amount, bankName, branchName, drawerName, issueDateShamsi, dueDateShamsi, status, type, customerName, invoiceNumber, clearedDateShamsi, notes, timestamp, dateShamsi) VALUES (1, '98765', 5000000, 'ملت', '', 'مشتری', '', '۱۴۰۵/۱۰/۰۱', 'در_انتظار_وصول', 'دریافتی', 'مشتری', '', '', '', 1000, '۱۴۰۵/۰۸/۰۱')"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqliteDb = helper.writableDatabase
        AppDatabase.MIGRATION_7_8.migrate(sqliteDb)

        val pragmaCols = mutableSetOf<String>()
        sqliteDb.query("PRAGMA table_info(`cheques`)").use { cursor ->
            val idx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) pragmaCols.add(cursor.getString(idx))
        }
        assertTrue(pragmaCols.containsAll(listOf("transferredToName", "transferredDateShamsi", "transferNotes")))

        sqliteDb.query("SELECT chequeNumber, amount, transferredToName FROM cheques WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("98765", c.getString(0))
            assertEquals(5_000_000L, c.getLong(1))
            assertEquals("", c.getString(2))
        }
        helper.close()
        context.deleteDatabase(dbName)

        // Also test real SQLite MIGRATION_6_8 (notes + cheques + loans + loan_installments + audit_logs)
        val dbName6 = "migration_test_v6_v8.db"
        context.deleteDatabase(dbName6)
        val helper6 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName6)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `notes` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `title` TEXT NOT NULL,
                                `content` TEXT NOT NULL,
                                `dateShamsi` TEXT NOT NULL,
                                `dueDateShamsi` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `isDone` INTEGER NOT NULL,
                                `priority` TEXT NOT NULL,
                                `isPinned` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `cheques` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `chequeNumber` TEXT NOT NULL,
                                `amount` INTEGER NOT NULL,
                                `bankName` TEXT NOT NULL,
                                `branchName` TEXT NOT NULL,
                                `drawerName` TEXT NOT NULL,
                                `issueDateShamsi` TEXT NOT NULL,
                                `dueDateShamsi` TEXT NOT NULL,
                                `status` TEXT NOT NULL,
                                `type` TEXT NOT NULL,
                                `customerId` INTEGER,
                                `customerName` TEXT NOT NULL,
                                `invoiceNumber` TEXT NOT NULL,
                                `invoiceId` INTEGER,
                                `depositedBankAccountId` INTEGER,
                                `clearedDateShamsi` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `timestamp` INTEGER NOT NULL,
                                `dateShamsi` TEXT NOT NULL,
                                `chequeBookId` INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL("INSERT INTO notes (id, title, content, dateShamsi, dueDateShamsi, timestamp, isDone, priority, isPinned) VALUES (1, 'یادداشت قدیم', 'متن تست', '۱۴۰۵/۰۷/۰۱', '', 1000, 0, 'عادی', 1)")
                        db.execSQL("INSERT INTO cheques (id, chequeNumber, amount, bankName, branchName, drawerName, issueDateShamsi, dueDateShamsi, status, type, customerName, invoiceNumber, clearedDateShamsi, notes, timestamp, dateShamsi) VALUES (2, '555444', 9000000, 'سپه', '', 'تست', '', '۱۴۰۵/۱۲/۰۱', 'در_انتظار_وصول', 'دریافتی', 'تست', '', '', '', 1000, '۱۴۰۵/۰۷/۰۱')")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqliteDb6 = helper6.writableDatabase
        AppDatabase.MIGRATION_6_8.migrate(sqliteDb6)

        val tables = mutableSetOf<String>()
        sqliteDb6.query("SELECT name FROM sqlite_master WHERE type='table'").use { c ->
            while (c.moveToNext()) tables.add(c.getString(0))
        }
        assertTrue(tables.containsAll(listOf("loans", "loan_installments", "audit_logs")))

        sqliteDb6.query("SELECT title, isPrivateReminder FROM notes WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("یادداشت قدیم", c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        sqliteDb6.query("SELECT chequeNumber, transferredToName FROM cheques WHERE id = 2").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("555444", c.getString(0))
            assertEquals("", c.getString(1))
        }
        helper6.close()
        context.deleteDatabase(dbName6)
    }

    @Test
    fun test_bank_account_deletion_preserves_financial_history_and_nonzero_balances_15(): Unit = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب دارای سابقه", type = "بانک", currentBalance = 25_000L)
        )
        val account = repository.getAccountByIdDirect(accountId)!!

        // A non-zero balance must prevent deletion.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteAccount(account) }
        }
        assertNotNull(repository.getAccountByIdDirect(accountId))

        // Even a zero-balance account cannot be deleted if historical transactions refer to it.
        db.transactionDao().insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 25_000L,
                bankAccountId = accountId,
                bankAccountName = account.title,
                description = "سابقه آزمایشی"
            )
        )
        val zeroBalanceAccount = account.copy(currentBalance = 0L)
        repository.saveAccount(zeroBalanceAccount)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteAccount(zeroBalanceAccount) }
        }
        assertNotNull(repository.getAccountByIdDirect(accountId))

        // A zero-balance account with no financial history can still be removed.
        val emptyAccountId = repository.saveAccount(
            BankAccount(title = "حساب آزمایشی خالی", type = "بانک", currentBalance = 0L)
        )
        val emptyAccount = repository.getAccountByIdDirect(emptyAccountId)!!
        repository.deleteAccount(emptyAccount)
        assertNull(repository.getAccountByIdDirect(emptyAccountId))
    }

    @Test
    fun test_generateinvoicenumber_avoids_collision_when_earlier_invoice_was_deleted_16(): Unit { runBlocking {
        repository.saveInvoiceWithItems(
            Invoice(invoiceNumber = "ف-05-0001", type = "فروش", dateShamsi = "۱۴۰۵/۰۹/۰۱", subtotal = 100L, finalTotal = 100L),
            emptyList(),
            emptyList()
        )
        val nextNum = repository.generateInvoiceNumber("فروش")
        assertNotEquals("ف-05-0001", nextNum)
        assertNull(db.invoiceDao().getInvoiceByNumberDirect(nextNum))
    } }

    @Test
    fun test_added_invoice_payments_validate_cheque_dates_and_cannot_exceed_remaining_balance_17(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری پرداخت آزمایشی"))
        val invoice = Invoice(
            invoiceNumber = "ADD-PAY-VALIDATION-01",
            type = "فروش",
            customerId = customerId,
            customerName = "مشتری پرداخت آزمایشی",
            dateShamsi = "1405/09/01",
            subtotal = 1_000_000L,
            finalTotal = 1_000_000L,
            paidAmount = 0L,
            remainingBalance = 1_000_000L,
            status = "قطعی"
        )
        val invoiceId = repository.saveInvoiceWithItems(invoice, emptyList())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId,
                    InvoicePayment(method = PaymentMethod.CHEQUE, amount = 500_000L, trackingNumber = "ADD-CHEQUE-01"),
                    paymentDateShamsi = "۱۴۰۵/۰۹/۰۱",
                    dueDateShamsi = "۱۴۰۵/۱۰/۳۱"
                )
            }
        }
        assertTrue(db.chequeDao().getChequesForInvoiceDirect("ADD-PAY-VALIDATION-01").isEmpty())
        assertTrue(db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).isEmpty())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId,
                    InvoicePayment(method = PaymentMethod.CASH, amount = 1_000_001L),
                    paymentDateShamsi = "1405/09/01"
                )
            }
        }

        repository.addPaymentToInvoice(
            invoiceId,
            InvoicePayment(method = PaymentMethod.CHEQUE, amount = 500_000L, trackingNumber = "ADD-CHEQUE-02"),
            paymentDateShamsi = "۱۴۰۵-۰۹-۰۱",
            dueDateShamsi = "۱۴۰۵-۱۰-۳۰"
        )
        val cheque = db.chequeDao().getChequesForInvoiceDirect("ADD-PAY-VALIDATION-01").single()
        assertEquals("1405/10/30", cheque.dueDateShamsi)
        assertEquals("1405/09/01", cheque.dateShamsi)
        assertEquals(500_000L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
    }


    @Test
    fun test_invoice_dates_are_normalized_and_invalid_invoice_dates_are_rejected_atomically_18(): Unit = runBlocking {
        val invalid = Invoice(
            invoiceNumber = "INVALID-INVOICE-DATE-01",
            dateShamsi = "۱۴۰۵/۱۰/۳۱",
            finalTotal = 0L,
            status = "قطعی"
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(invalid, emptyList()) }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("INVALID-INVOICE-DATE-01"))

        val valid = invalid.copy(
            invoiceNumber = "VALID-INVOICE-DATE-01",
            dateShamsi = "۱۴۰۵-۰۹-۰۱",
            dueDateShamsi = "۱۴۰۵.۱۰.۰۲"
        )
        val id = repository.saveInvoiceWithItems(valid, emptyList())
        val saved = db.invoiceDao().getInvoiceByIdDirect(id)!!
        assertEquals("1405/09/01", saved.dateShamsi)
        assertEquals("1405/10/02", saved.dueDateShamsi)
    }


    @Test
    fun test_backup_restore_preserves_existing_invoice_items_and_financial_values_19(): Unit = runBlocking {
        val productId = repository.saveProduct(Product(name = "کالای پشتیبان", currentStock = 10.0))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RESTORE-ITEMS-01",
                dateShamsi = "1405/09/01",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای پشتیبان",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        val restoreJson = """
            {
              "version": 3,
              "invoices": [{
                "id": $invoiceId,
                "invoiceNumber": "RESTORE-ITEMS-01",
                "type": "فروش",
                "customerId": 0,
                "customerName": "",
                "dateShamsi": "1405/09/01",
                "subtotal": 200,
                "finalTotal": 200,
                "paidAmount": 0,
                "remainingBalance": 200,
                "status": "قطعی"
              }],
              "invoice_items": [{
                "id": 0,
                "invoiceId": $invoiceId,
                "productId": $productId,
                "productName": "کالای پشتیبان",
                "unit": "عدد",
                "quantity": 2,
                "unitPrice": 100,
                "discount": 0,
                "totalPrice": 200
              }],
              "payments": []
            }
        """.trimIndent()

        assertTrue(BackupHelper.restoreBackupFromJson(restoreJson, repository))
        val restoredItems = db.invoiceDao().getItemsForInvoiceDirect(invoiceId)
        assertEquals(1, restoredItems.size)
        // Restoring an older backup must not overwrite existing invoice lines or totals.
        assertEquals(1.0, restoredItems.single().quantity, 0.001)
        assertEquals(100L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.finalTotal)
    }


    @Test
    fun test_return_invoices_reverse_cash_settlement_direction_correctly_20(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری برگشت فروش", type = "مشتری"))
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده برگشت خرید", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمایشی", type = "بانک", currentBalance = 1_000L)
        )
        val returnedProductId = repository.saveProduct(
            Product(name = "کالای برگشت فروش", purchasePrice = 40L, salePrice = 100L, currentStock = 10.0)
        )
        val sourceSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-SALE-SOURCE-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/01",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 200L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = returnedProductId,
                    productName = "کالای برگشت فروش",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    purchaseUnitCost = 40L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 200L,
                    bankAccountId = bankId
                )
            )
        )
        val sourceSaleItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()
        val sourceSalePayment = repository.getPaymentsForInvoiceDirect(sourceSaleId).single()
        val sourceSaleSettlement = db.transactionDao()
            .getTransactionsForInvoiceDirect("RETURN-SALE-SOURCE-01").single()

        // Purchase-return cases below must reference a real, finalized purchase line.
        // Use a separate funding account so this fixture does not affect the cash-flow assertions.
        val purchaseFundingBankId = repository.saveAccount(
            BankAccount(title = "حساب تأمین خرید آزمون", type = "بانک", currentBalance = 1_000L)
        )
        val purchaseProductId = repository.saveProduct(
            Product(name = "کالای خرید برگشتی آزمون", purchasePrice = 100L, currentStock = 0.0)
        )
        val sourcePurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-PURCHASE-SOURCE-20",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/01",
                subtotal = 300L,
                finalTotal = 300L,
                paidAmount = 300L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = "کالای خرید برگشتی آزمون",
                    quantity = 3.0,
                    unitPrice = 100L,
                    totalPrice = 300L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 300L,
                    bankAccountId = purchaseFundingBankId
                )
            )
        )
        val sourcePurchaseLine = repository.getInvoiceWithItemsDirect(sourcePurchaseId)!!.items.single()

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-SALE-CASH-01",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/01",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 30L,
                bankAccountId = bankId,
                sourceInvoiceId = sourceSaleId
            ),
            listOf(
                InvoiceItem(
                    productId = returnedProductId,
                    productName = "کالای برگشت فروش",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourceSaleItem.id
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 30L, bankAccountId = bankId))
        )
        assertEquals(1_170L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-70L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(
            "پرداخت_به_مشتری",
            db.transactionDao().getTransactionsForInvoiceDirect("RETURN-SALE-CASH-01").single().type
        )

        // The return creates its own outgoing settlement; it must not rewrite or
        // remove the original sale receipt/payment history.
        assertEquals(200L, db.invoiceDao().getInvoiceByIdDirect(sourceSaleId)!!.paidAmount)
        assertEquals(sourceSalePayment, repository.getPaymentsForInvoiceDirect(sourceSaleId).single())
        val retainedSourceSettlement = db.transactionDao()
            .getTransactionsForInvoiceDirect("RETURN-SALE-SOURCE-01").single()
        assertEquals(sourceSaleSettlement.id, retainedSourceSettlement.id)
        assertEquals("دریافت_از_مشتری", retainedSourceSettlement.type)
        assertEquals(200L, retainedSourceSettlement.amount)

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-PURCHASE-CASH-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/01",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 30L,
                bankAccountId = bankId,
                sourceInvoiceId = sourcePurchaseId
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = sourcePurchaseLine.productName,
                    quantity = 1.0,
                    unitPrice = sourcePurchaseLine.unitPrice,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourcePurchaseLine.id
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 30L, bankAccountId = bankId))
        )
        assertEquals(1_200L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(70L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(
            "دریافت_از_تأمین_کننده",
            db.transactionDao().getTransactionsForInvoiceDirect("RETURN-PURCHASE-CASH-01").single().type
        )
        // Removing a pending receivable cheque from a purchase-return invoice
        // must restore the supplier credit that the cheque had settled.
        val chequeReturnInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-PURCHASE-CHEQUE-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/01",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 30L,
                sourceInvoiceId = sourcePurchaseId
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = sourcePurchaseLine.productName,
                    quantity = 1.0,
                    unitPrice = sourcePurchaseLine.unitPrice,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourcePurchaseLine.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 30L,
                    trackingNumber = "RC-01",
                    notes = "سررسید: ۱۴۰۵/۰۹/۰۵"
                )
            )
        )
        assertEquals(140L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        val chequePayment = repository.getPaymentsForInvoiceDirect(chequeReturnInvoiceId).single()
        val linkedChequeId = chequePayment.chequeId!!
        repository.deleteInvoicePayment(chequePayment)
        assertEquals(170L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertNull(db.chequeDao().getChequeByIdDirect(linkedChequeId))
        assertEquals(0L, db.invoiceDao().getInvoiceByIdDirect(chequeReturnInvoiceId)!!.paidAmount)

        val incomingChequeInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-PURCHASE-CLEAR-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/01",
                subtotal = 50L,
                finalTotal = 50L,
                paidAmount = 20L,
                sourceInvoiceId = sourcePurchaseId
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = sourcePurchaseLine.productName,
                    quantity = 0.5,
                    unitPrice = sourcePurchaseLine.unitPrice,
                    totalPrice = 50L,
                    sourceInvoiceItemId = sourcePurchaseLine.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 20L,
                    trackingNumber = "RC-02",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمایشی",
                    notes = "سررسید: ۱۴۰۵/۰۹/۰۶"
                )
            )
        )
        val incomingCheque = repository.getPaymentsForInvoiceDirect(incomingChequeInvoiceId).single().chequeId!!
        repository.clearCheque(incomingCheque, bankId)
        assertEquals(
            "دریافت_از_تأمین_کننده",
            db.transactionDao().getTransactionsForInvoiceDirect("RETURN-PURCHASE-CLEAR-01").single().type
        )

        val outgoingChequeInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-SALE-CLEAR-01",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/01",
                subtotal = 50L,
                finalTotal = 50L,
                paidAmount = 20L,
                sourceInvoiceId = sourceSaleId
            ),
            listOf(
                InvoiceItem(
                    productId = returnedProductId,
                    productName = "کالای برگشت فروش",
                    quantity = 0.5,
                    unitPrice = 100L,
                    totalPrice = 50L,
                    sourceInvoiceItemId = sourceSaleItem.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 20L,
                    trackingNumber = "RS-02",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمایشی",
                    notes = "سررسید: ۱۴۰۵/۰۹/۰۶"
                )
            )
        )
        val outgoingCheque = repository.getPaymentsForInvoiceDirect(outgoingChequeInvoiceId).single().chequeId!!
        repository.clearCheque(outgoingCheque, bankId)
        assertEquals(
            "پرداخت_به_مشتری",
            db.transactionDao().getTransactionsForInvoiceDirect("RETURN-SALE-CLEAR-01").single().type
        )
        // Clearing our own cheque for a sales return reduces the bank balance,
        // but does not alter the already-settled customer credit a second time.
        assertEquals(1_200L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-100L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        // If that cleared cheque is later bounced, the bank amount is restored and
        // the customer credit is reopened because the refund was not completed.
        repository.bounceCheque(outgoingCheque, "چک پرداختی برگشت خورد")
        assertEquals(1_220L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-120L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(outgoingCheque)!!.status)
        assertEquals(0L, db.invoiceDao().getInvoiceByIdDirect(outgoingChequeInvoiceId)!!.paidAmount)
        assertTrue(
            db.transactionDao().getTransactionsForInvoiceDirect("RETURN-SALE-CLEAR-01")
                .any { it.type == "برگشت_پرداخت_چک" }
        )
    }

    @Test
    fun test_refunded_and_voided_cleared_own_cheques_restore_bank_and_record_cash_inflow_21(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک پرداختی", type = "بانک", currentBalance = 1_000L)
        )
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده چک", type = "تأمین‌کننده"))

        val refundedId = repository.saveCheque(
            Cheque(
                chequeNumber = "OWN-REFUND-01",
                amount = 100L,
                bankName = "بانک آزمایشی",
                dueDateShamsi = "۱۴۰۵/۰۹/۰۵",
                type = ChequeType.PAYABLE,
                customerId = supplierId,
                customerName = "تأمین‌کننده چک"
            )
        )
        repository.clearCheque(refundedId, bankId)
        assertEquals(900L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        repository.updateChequeStatusWithFinancialEffect(
            refundedId,
            ChequeStatus.REFUNDED,
            actionDateShamsi = "۱۴۰۵/۰۹/۰۶",
            reasonOrNotes = "آزمایش استرداد"
        )
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val voidedId = repository.saveCheque(
            Cheque(
                chequeNumber = "OWN-VOID-01",
                amount = 200L,
                bankName = "بانک آزمایشی",
                dueDateShamsi = "۱۴۰۵/۰۹/۰۵",
                type = ChequeType.PAYABLE,
                customerId = supplierId,
                customerName = "تأمین‌کننده چک"
            )
        )
        repository.clearCheque(voidedId, bankId)
        assertEquals(800L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        repository.updateChequeStatusWithFinancialEffect(
            voidedId,
            ChequeStatus.VOIDED,
            actionDateShamsi = "۱۴۰۵/۰۹/۰۶",
            reasonOrNotes = "آزمایش ابطال"
        )
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val reversals = repository.getTransactionsForAccountDirect(bankId)
            .filter { it.type == "برگشت_پرداخت_چک" }
        assertEquals(2, reversals.size)
        assertEquals(setOf("استرداد چک پرداختی", "ابطال چک پرداختی"), reversals.map { it.category }.toSet())
    }

    @Test
    fun test_financial_report_nets_finalized_sales_and_purchase_returns_22(): Unit {
        val invoices = listOf(
            Invoice(id = 1L, invoiceNumber = "S-1", type = "فروش", finalTotal = 1_000L),
            Invoice(id = 2L, invoiceNumber = "S-2", type = "برگشت_فروش", finalTotal = 250L),
            Invoice(id = 3L, invoiceNumber = "P-1", type = "خرید", finalTotal = 800L),
            Invoice(id = 4L, invoiceNumber = "P-2", type = "برگشت_خرید", finalTotal = 100L),
            Invoice(id = 5L, invoiceNumber = "DRAFT", type = "فروش", finalTotal = 5_000L, status = "پیش‌نویس")
        )
        val invoiceItems = listOf(
            InvoiceItem(invoiceId = 1L, quantity = 1.0, totalPrice = 1_000L),
            InvoiceItem(invoiceId = 2L, quantity = 1.0, totalPrice = 250L),
            InvoiceItem(invoiceId = 3L, quantity = 1.0, totalPrice = 800L),
            InvoiceItem(invoiceId = 4L, quantity = 1.0, totalPrice = 100L)
        )
        assertEquals(
            750L to 700L,
            com.example.ui.viewmodel.calculateNetSalesAndPurchases(invoices, invoiceItems)
        )
    }


    @Test
    fun test_note_and_cheque_book_dates_are_normalized_and_validated_on_save_23(): Unit = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveNote(
                    Note(
                        title = "یادداشت تاریخ نامعتبر",
                        content = "",
                        dateShamsi = "۱۴۰۵/۰۹/۰۱",
                        dueDateShamsi = "۱۴۰۵/۱۰/۳۱"
                    )
                )
            }
        }
        val noteId = repository.saveNote(
            Note(
                title = "یادداشت تاریخ معتبر",
                content = "",
                dateShamsi = "۱۴۰۵-۰۹-۰۱",
                dueDateShamsi = "۱۴۰۵-۱۰-۳۰"
            )
        )
        val savedNote = repository.allNotes.first().single { it.id == noteId }
        assertEquals("1405/09/01", savedNote.dateShamsi)
        assertEquals("1405/10/30", savedNote.dueDateShamsi)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveChequeBook(
                    ChequeBook(
                        bankTitle = "بانک آزمایشی",
                        seriesNumber = "BAD-DATE-BOOK",
                        startNumber = 1L,
                        endNumber = 10L,
                        totalLeaves = 10,
                        issueDateShamsi = "۱۴۰۵/۱۰/۳۱"
                    )
                )
            }
        }
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankTitle = "بانک آزمایشی",
                seriesNumber = "GOOD-DATE-BOOK",
                startNumber = 1L,
                endNumber = 10L,
                totalLeaves = 10,
                issueDateShamsi = "۱۴۰۵-۰۹-۰۱"
            )
        )
        assertEquals("1405/09/01", repository.getChequeBookById(bookId)!!.issueDateShamsi)
    }


    @Test
    fun test_customer_and_product_deletion_cannot_orphan_financial_or_stock_history_24(): Unit = runBlocking {
        val customerWithBalance = repository.saveCustomer(Customer(name = "طرف حساب دارای مانده"))
        db.customerDao().adjustCustomerBalance(customerWithBalance, 100L)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.deleteCustomer(db.customerDao().getCustomerByIdDirect(customerWithBalance)!!)
            }
        }

        val customerWithInvoice = repository.saveCustomer(Customer(name = "طرف حساب دارای فاکتور"))
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CUSTOMER-DELETE-GUARD-01",
                customerId = customerWithInvoice,
                customerName = "طرف حساب دارای فاکتور",
                dateShamsi = "1405/09/01",
                finalTotal = 0L
            ),
            emptyList()
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.deleteCustomer(db.customerDao().getCustomerByIdDirect(customerWithInvoice)!!)
            }
        }

        val productWithStock = repository.saveProduct(Product(name = "کالای دارای موجودی", currentStock = 2.0))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.deleteProduct(db.productDao().getProductByIdDirect(productWithStock)!!)
            }
        }

        val productWithHistory = repository.saveProduct(Product(name = "کالای دارای گردش"))
        repository.recordManualStockAdjustment(productWithHistory, 1.0, "ورود_دستی", "آزمون")
        repository.recordManualStockAdjustment(productWithHistory, -1.0, "خروج_دستی", "آزمون")
        assertEquals(0.0, db.productDao().getProductByIdDirect(productWithHistory)!!.currentStock, 0.001)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.deleteProduct(db.productDao().getProductByIdDirect(productWithHistory)!!)
            }
        }

        val unusedCustomer = repository.saveCustomer(Customer(name = "طرف حساب بدون سابقه"))
        repository.deleteCustomer(db.customerDao().getCustomerByIdDirect(unusedCustomer)!!)
        val unusedProduct = repository.saveProduct(Product(name = "کالای بدون سابقه"))
        repository.deleteProduct(db.productDao().getProductByIdDirect(unusedProduct)!!)
        assertNull(db.customerDao().getCustomerByIdDirect(unusedCustomer))
        assertNull(db.productDao().getProductByIdDirect(unusedProduct))
    }


    @Test
    fun test_received_customer_cheque_settles_purchase_invoice_without_changing_bank_balance_25(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "بانک آزمایشی", type = "بانک", currentBalance = 2_000_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده", type = "تأمین‌کننده", currentBalance = 0L)
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RCV-SPEND-001",
                amount = 400_000L,
                bankName = "بانک مشتری",
                drawerName = "مشتری آزمایشی",
                dueDateShamsi = "۱۴۰۵/۱۰/۲۰",
                type = ChequeType.RECEIVABLE
            )
        )
        val invoice = Invoice(
            invoiceNumber = "PUR-RECEIVED-CHEQUE-01",
            type = "خرید",
            customerId = supplierId,
            customerName = "تأمین‌کننده",
            dateShamsi = "۱۴۰۵/۰۹/۰۱",
            subtotal = 1_000_000L,
            finalTotal = 1_000_000L,
            paidAmount = 400_000L,
            remainingBalance = 600_000L,
            paymentMethod = "ترکیبی_همزمان"
        )
        val payment = InvoicePayment(
            invoiceNumber = invoice.invoiceNumber,
            method = PaymentMethod.RECEIVED_CHEQUE,
            amount = 400_000L,
            chequeId = chequeId,
            trackingNumber = "RCV-SPEND-001",
            notes = "پرداخت با چک دریافتی"
        )

        repository.saveInvoiceWithItems(invoice, emptyList(), listOf(payment))

        val spentCheque = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ChequeStatus.TRANSFERRED, spentCheque.status)
        assertEquals("تأمین‌کننده", spentCheque.transferredToName)
        assertEquals("1405/09/01", spentCheque.transferredDateShamsi)
        assertEquals(2_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-600_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)

        val savedInvoice = db.invoiceDao().getInvoiceByNumberDirect(invoice.invoiceNumber)!!
        assertEquals(400_000L, savedInvoice.paidAmount)
        assertEquals(600_000L, savedInvoice.remainingBalance)
        val savedPayment = db.invoiceDao().getPaymentsForInvoiceDirect(savedInvoice.id).single()
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, savedPayment.method)
        assertEquals(chequeId, savedPayment.chequeId)

        val settlement = db.transactionDao().getTransactionsForInvoiceDirect(invoice.invoiceNumber).single()
        assertEquals("پرداخت_به_تأمین_کننده", settlement.type)
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, settlement.paymentMethod)
        assertNull(settlement.bankAccountId)
        assertEquals(400_000L, settlement.amount)

        // A purchase invoice settled with an endorsed receivable cheque must fail
        // closed on edit: its supplier settlement and transfer history are immutable.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    savedInvoice.copy(notes = "تلاش ویرایش پس از واگذاری چک"),
                    emptyList(),
                    listOf(savedPayment)
                )
            }
        }
        val invoiceAfterRejectedEdit = db.invoiceDao().getInvoiceByIdDirect(savedInvoice.id)!!
        val chequeAfterRejectedEdit = db.chequeDao().getChequeByIdDirect(chequeId)!!
        val paymentAfterRejectedEdit = repository.getPaymentsForInvoiceDirect(savedInvoice.id).single()
        val settlementAfterRejectedEdit = db.transactionDao()
            .getTransactionsForInvoiceDirect(invoice.invoiceNumber).single()
        assertEquals(savedInvoice.notes, invoiceAfterRejectedEdit.notes)
        assertEquals(ChequeStatus.TRANSFERRED, chequeAfterRejectedEdit.status)
        assertEquals("تأمین‌کننده", chequeAfterRejectedEdit.transferredToName)
        assertEquals(savedPayment.id, paymentAfterRejectedEdit.id)
        assertEquals(chequeId, paymentAfterRejectedEdit.chequeId)
        assertEquals(settlement.id, settlementAfterRejectedEdit.id)

        // Cancellation is also blocked while the endorsed cheque is still in use.
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.cancelInvoice(invoiceAfterRejectedEdit) }
        }
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(savedInvoice.id)!!.status)
        assertEquals(ChequeStatus.TRANSFERRED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertEquals(2_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-600_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
    }

    @Test
    fun test_deleting_invoice_payment_with_transferred_received_cheque_preserves_all_history() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده حفاظت چک", type = "تأمین‌کننده")
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RCV-DELETE-GUARD-01",
                amount = 420_000L,
                bankName = "بانک صادرکننده",
                drawerName = "مشتری واگذارکننده",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-RCV-DELETE-GUARD-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده حفاظت چک",
                dateShamsi = "1405/09/03",
                finalTotal = 420_000L,
                paidAmount = 420_000L,
                remainingBalance = 0L,
                paymentMethod = "ترکیبی_همزمان",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.RECEIVED_CHEQUE,
                    amount = 420_000L,
                    chequeId = chequeId,
                    trackingNumber = "RCV-DELETE-GUARD-01"
                )
            )
        )

        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val chequeBefore = db.chequeDao().getChequeByIdDirect(chequeId)!!
        val customerBalanceBefore = db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance
        val transactionBefore = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-RCV-DELETE-GUARD-01").single()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteInvoicePayment(payment) }
        }

        assertEquals(
            ChequeStatus.TRANSFERRED,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertEquals(chequeBefore.transferredToName, db.chequeDao().getChequeByIdDirect(chequeId)!!.transferredToName)
        assertEquals(payment.id, repository.getPaymentsForInvoiceDirect(invoiceId).single().id)
        assertEquals(
            transactionBefore.id,
            db.transactionDao().getTransactionsForInvoiceDirect("PUR-RCV-DELETE-GUARD-01").single().id
        )
        assertEquals(customerBalanceBefore, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(420_000L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
    }


    @Test
    fun test_received_cheque_cannot_be_spent_twice_or_for_more_than_its_amount_26(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده", type = "تأمین‌کننده"))
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RCV-SPEND-002",
                amount = 300_000L,
                bankName = "بانک مشتری",
                dueDateShamsi = "۱۴۰۵/۱۰/۲۰",
                type = ChequeType.RECEIVABLE
            )
        )
        val invoice = Invoice(
            invoiceNumber = "PUR-RECEIVED-CHEQUE-02",
            type = "خرید",
            customerId = supplierId,
            customerName = "تأمین‌کننده",
            dateShamsi = "۱۴۰۵/۰۹/۰۱",
            subtotal = 500_000L,
            finalTotal = 500_000L,
            paidAmount = 250_000L,
            remainingBalance = 250_000L,
            paymentMethod = "ترکیبی_همزمان"
        )
        val wrongAmountPayment = InvoicePayment(
            invoiceNumber = invoice.invoiceNumber,
            method = PaymentMethod.RECEIVED_CHEQUE,
            amount = 250_000L,
            chequeId = chequeId,
            trackingNumber = "RCV-SPEND-002"
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(invoice, emptyList(), listOf(wrongAmountPayment)) }
        }
        assertEquals(ChequeStatus.PENDING, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertNull(db.invoiceDao().getInvoiceByNumberDirect(invoice.invoiceNumber))
    }

    @Test
    fun test_received_cheque_can_be_recorded_as_an_expense_without_bank_movement_27(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "بانک آزمایشی", type = "بانک", currentBalance = 1_250_000L)
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RCV-EXPENSE-001",
                amount = 275_000L,
                bankName = "بانک مشتری",
                drawerName = "مشتری آزمایشی",
                dueDateShamsi = "۱۴۰۵/۱۰/۲۰",
                type = ChequeType.RECEIVABLE
            )
        )

        repository.spendReceivableChequeForExpense(
            chequeId = chequeId,
            expenseCategory = "تعمیرات",
            transferDateShamsi = "۱۴۰۵/۰۹/۰۲",
            recipientName = "تعمیرکار",
            notes = "تعمیر تجهیزات"
        )

        val spent = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ChequeStatus.TRANSFERRED, spent.status)
        assertEquals("تعمیرکار", spent.transferredToName)
        assertEquals("1405/09/02", spent.transferredDateShamsi)
        assertTrue(spent.transferNotes.contains("تعمیرات"))
        assertEquals(1_250_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val expense = db.transactionDao().getAllTransactionsDirect().single()
        val expenseTransfer = db.chequeTransferDao().getTransfersForChequeDirect(chequeId).single()
        assertEquals(ChequeTransferDestination.EXPENSE, expenseTransfer.destinationType)
        assertEquals(ChequeTransferStatus.ACTIVE, expenseTransfer.status)
        assertEquals(chequeId, expenseTransfer.chequeId)
        assertEquals(expense.id, expenseTransfer.destinationFinancialTransactionId)
        assertEquals("تعمیرکار", expenseTransfer.recipientName)
        assertEquals(275_000L, expenseTransfer.amount)
        assertEquals("هزینه", expense.type)
        assertEquals("تعمیرات", expense.category)
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, expense.paymentMethod)
        assertEquals("RCV-EXPENSE-001", expense.trackingNumber)
        assertEquals(275_000L, expense.amount)
        assertNull(expense.bankAccountId)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.spendReceivableChequeForExpense(
                    chequeId, "متفرقه", "۱۴۰۵/۰۹/۰۳"
                )
            }
        }

        // Once spent, the cheque is terminal: deletion or another status change
        // must not erase the expense or make the same cheque spendable again.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteCheque(spent) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.voidCheque(chequeId, "تلاش برای ابطال چک خرج‌شده") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.bounceCheque(chequeId, "تلاش برای برگشت چک خرج‌شده بابت هزینه") }
        }
        assertEquals(ChequeStatus.TRANSFERRED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertEquals(ChequeTransferStatus.ACTIVE, db.chequeTransferDao()
            .getTransfersForChequeDirect(chequeId).single().status)
        assertEquals(1_250_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        val preservedExpenses = db.transactionDao().getAllTransactionsDirect()
        assertEquals(1, preservedExpenses.size)
        assertEquals(275_000L, preservedExpenses.single().amount)
        assertEquals("هزینه", preservedExpenses.single().type)
    }
    @Test
    fun test_incremental_payment_is_rejected_for_unfinalized_invoice_32(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری پیش‌نویس"))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "DRAFT-INCREMENTAL-PAYMENT-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری پیش‌نویس",
                dateShamsi = "1405/09/02",
                finalTotal = 100_000L,
                status = "پیش‌نویس"
            ),
            emptyList()
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId,
                    InvoicePayment(method = PaymentMethod.CASH, amount = 50_000L),
                    paymentDateShamsi = "1405/09/02"
                )
            }
        }
        assertTrue(db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).isEmpty())
        assertTrue(db.transactionDao().getAllTransactionsDirect().isEmpty())
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
    }

    @Test
    fun test_incremental_cash_settlement_uses_correct_direction_for_return_invoices_31(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب برگشت‌ها", type = "بانک", currentBalance = 500_000L)
        )
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده برگشت خرید", type = "تأمین‌کننده"))
        val customerId = repository.saveCustomer(Customer(name = "مشتری برگشت فروش", type = "مشتری"))
        val productId = repository.saveProduct(
            Product(name = "کالای برگشت مرحله‌ای", purchasePrice = 50_000L, salePrice = 100_000L, currentStock = 5.0)
        )
        val sourceSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INCREMENTAL-RETURN-SOURCE-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/02",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 100_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت مرحله‌ای",
                    quantity = 1.0,
                    unitPrice = 100_000L,
                    totalPrice = 100_000L,
                    purchaseUnitCost = 50_000L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100_000L,
                    bankAccountId = bankId
                )
            )
        )
        val sourceSaleItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()

        val purchaseFundingBankId = repository.saveAccount(
            BankAccount(title = "حساب تأمین خرید مرحله‌ای", type = "بانک", currentBalance = 100_000L)
        )
        val sourcePurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INCREMENTAL-PURCHASE-SOURCE-31",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/02",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 100_000L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت مرحله‌ای",
                    quantity = 1.0,
                    unitPrice = 100_000L,
                    totalPrice = 100_000L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100_000L,
                    bankAccountId = purchaseFundingBankId
                )
            )
        )
        val sourcePurchaseLine = repository.getInvoiceWithItemsDirect(sourcePurchaseId)!!.items.single()

        val purchaseReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INCREMENTAL-RETURN-PURCHASE-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/02",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                status = "قطعی",
                sourceInvoiceId = sourcePurchaseId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourcePurchaseLine.productName,
                    quantity = 1.0,
                    unitPrice = sourcePurchaseLine.unitPrice,
                    totalPrice = 100_000L,
                    sourceInvoiceItemId = sourcePurchaseLine.id
                )
            )
        )
        repository.addPaymentToInvoice(
            purchaseReturnId,
            InvoicePayment(method = PaymentMethod.CASH, amount = 40_000L, bankAccountId = bankId),
            paymentDateShamsi = "1405/09/02"
        )
        assertEquals(640_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(60_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(
            "دریافت_از_تأمین_کننده",
            db.transactionDao().getTransactionsForInvoiceDirect("INCREMENTAL-RETURN-PURCHASE-01").single().type
        )

        val salesReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INCREMENTAL-RETURN-SALE-01",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/02",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                status = "قطعی",
                sourceInvoiceId = sourceSaleId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت مرحله‌ای",
                    quantity = 1.0,
                    unitPrice = 100_000L,
                    totalPrice = 100_000L,
                    sourceInvoiceItemId = sourceSaleItem.id
                )
            )
        )
        repository.addPaymentToInvoice(
            salesReturnId,
            InvoicePayment(method = PaymentMethod.CASH, amount = 40_000L, bankAccountId = bankId),
            paymentDateShamsi = "1405/09/02"
        )
        assertEquals(600_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-60_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(
            "پرداخت_به_مشتری",
            db.transactionDao().getTransactionsForInvoiceDirect("INCREMENTAL-RETURN-SALE-01").single().type
        )
    }

    @Test
    fun test_deleting_invoice_cash_payment_also_removes_its_single_ledger_row_30(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده حذف پرداخت", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب پرداخت", type = "بانک", currentBalance = 1_000_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "DELETE-CASH-PAYMENT-LEDGER-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده حذف پرداخت",
                dateShamsi = "1405/09/02",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100_000L,
                    bankAccountId = bankId
                )
            )
        )

        assertEquals(900_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, db.transactionDao().getTransactionsForInvoiceDirect("DELETE-CASH-PAYMENT-LEDGER-01").size)

        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        repository.deleteInvoicePayment(payment)

        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertTrue(db.transactionDao().getTransactionsForInvoiceDirect("DELETE-CASH-PAYMENT-LEDGER-01").isEmpty())
        assertEquals(0L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
        assertEquals(-100_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        val deletionAudit = db.auditLogDao().getAllDirect().single {
            it.action == "حذف پرداخت فاکتور" && it.entityId == payment.id
        }
        assertEquals("پرداخت فاکتور", deletionAudit.entityType)
        assertTrue(deletionAudit.description.contains("DELETE-CASH-PAYMENT-LEDGER-01"))
    }

    @Test
    fun test_incremental_received_cheque_is_rejected_for_non_purchase_invoice_29(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری برگشت فروش", type = "مشتری"))
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون چک برگشت", salePrice = 100_000L, currentStock = 10.0)
        )
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "ADD-RCV-CHEQUE-SOURCE-29",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/02",
                subtotal = 300_000L,
                finalTotal = 300_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون چک برگشت",
                    quantity = 3.0,
                    unitPrice = 100_000L,
                    totalPrice = 300_000L
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceInvoiceId)!!.items.single()
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "ADD-RCV-CHEQUE-RETURN-SALE",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری برگشت فروش",
                dateShamsi = "1405/09/02",
                subtotal = 300_000L,
                finalTotal = 300_000L,
                status = "قطعی",
                sourceInvoiceId = sourceInvoiceId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون چک برگشت",
                    quantity = 3.0,
                    unitPrice = 100_000L,
                    totalPrice = 300_000L,
                    sourceInvoiceItemId = sourceItem.id
                )
            )
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "ADD-RCV-CHEQUE-RETURN-01",
                amount = 100_000L,
                bankName = "بانک مشتری",
                drawerName = "مشتری",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )

        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId,
                    InvoicePayment(
                        method = PaymentMethod.RECEIVED_CHEQUE,
                        amount = 100_000L,
                        trackingNumber = "ADD-RCV-CHEQUE-RETURN-01",
                        chequeId = chequeId
                    ),
                    paymentDateShamsi = "1405/09/02"
                )
            }
        }
        assertTrue(error.message.orEmpty().contains("فقط برای تسویه فاکتور خرید"))
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertTrue(db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).isEmpty())
    }

    @Test
    fun test_incremental_purchase_payment_can_spend_a_received_cheque_once_without_bank_movement_28(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده پرداخت مرحله‌ای", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب بدون تغییر", type = "بانک", currentBalance = 1_250_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "ADD-RCV-CHEQUE-SETTLE-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده پرداخت مرحله‌ای",
                dateShamsi = "1405/09/02",
                subtotal = 500_000L,
                finalTotal = 500_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "ADD-RCV-CHEQUE-01",
                amount = 200_000L,
                bankName = "بانک مشتری",
                drawerName = "مشتری",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )

        repository.addPaymentToInvoice(
            invoiceId,
            InvoicePayment(
                method = PaymentMethod.RECEIVED_CHEQUE,
                amount = 200_000L,
                trackingNumber = "ADD-RCV-CHEQUE-01",
                chequeId = chequeId
            ),
            paymentDateShamsi = "1405/09/02"
        )

        val spentCheque = db.chequeDao().getChequeByIdDirect(chequeId)!!
        val updatedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(ChequeStatus.TRANSFERRED, spentCheque.status)
        assertEquals("1405/09/02", spentCheque.transferredDateShamsi)
        assertEquals(200_000L, updatedInvoice.paidAmount)
        assertEquals(300_000L, updatedInvoice.remainingBalance)
        assertEquals(1_250_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, db.transactionDao().getAllTransactionsDirect().single().paymentMethod)

        // The exact repeated payment is rejected by the duplicate-payment guard.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId,
                    InvoicePayment(
                        method = PaymentMethod.RECEIVED_CHEQUE,
                        amount = 200_000L,
                        trackingNumber = "ADD-RCV-CHEQUE-01",
                        chequeId = chequeId
                    ),
                    paymentDateShamsi = "1405/09/03"
                )
            }
        }
        // Even with a different tracking number, the already-transferred cheque cannot be reused.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId,
                    InvoicePayment(
                        method = PaymentMethod.RECEIVED_CHEQUE,
                        amount = 200_000L,
                        trackingNumber = "ADD-RCV-CHEQUE-REUSE",
                        chequeId = chequeId
                    ),
                    paymentDateShamsi = "1405/09/04"
                )
            }
        }
    }


    @Test
    fun test_purchase_invoice_own_cheque_reduces_bank_only_when_cleared_33(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک صادره", type = "بانک", currentBalance = 1_000_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک صادره", type = "تأمین‌کننده")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-OWN-CHEQUE-33",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده چک صادره",
                dateShamsi = "1405/09/03",
                finalTotal = 500_000L,
                paidAmount = 300_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 300_000L,
                    trackingNumber = "OWN-PUR-33",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب چک صادره",
                    notes = "سررسید: 1405/10/20"
                )
            )
        )

        val cheque = db.chequeDao().getChequesForInvoiceDirect("PUR-OWN-CHEQUE-33").single()
        assertEquals(ChequeType.PAYABLE, cheque.type)
        assertEquals(ChequeStatus.PENDING, cheque.status)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-200_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)

        repository.clearCheque(cheque.id, bankId, "1405/10/20")

        assertEquals(700_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.CLEARED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        val clearingTx = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-OWN-CHEQUE-33")
            .single { it.paymentMethod == PaymentMethod.CHEQUE }
        assertEquals("پرداخت_به_تأمین_کننده", clearingTx.type)
        assertEquals(300_000L, clearingTx.amount)
        assertEquals(invoiceId, db.invoiceDao().getInvoiceByNumberDirect("PUR-OWN-CHEQUE-33")!!.id)
    }

    @Test
    fun test_received_cheque_transfer_blocks_cancellation_of_both_linked_invoices_34(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده زنجیره چک", type = "تأمین‌کننده")
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری زنجیره چک", type = "مشتری")
        )
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-SOURCE-RCV-34",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری زنجیره چک",
                dateShamsi = "1405/09/03",
                finalTotal = 200_000L,
                paidAmount = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100_000L,
                    trackingNumber = "RCV-CHAIN-34",
                    notes = "سررسید: 1405/10/20"
                )
            )
        )
        val receivedCheque = db.chequeDao()
            .getChequesForInvoiceDirect("SALE-SOURCE-RCV-34").single()

        val purchaseInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-USES-RCV-34",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده زنجیره چک",
                dateShamsi = "1405/09/04",
                finalTotal = 150_000L,
                paidAmount = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.RECEIVED_CHEQUE,
                    amount = 100_000L,
                    chequeId = receivedCheque.id,
                    trackingNumber = receivedCheque.chequeNumber
                )
            )
        )

        assertEquals(
            ChequeStatus.TRANSFERRED,
            db.chequeDao().getChequeByIdDirect(receivedCheque.id)!!.status
        )
        val purchaseTransfer = db.chequeTransferDao()
            .getTransfersForChequeDirect(receivedCheque.id).single()
        val destinationPayment = db.invoiceDao()
            .getPaymentsForInvoiceDirect(purchaseInvoiceId).single()
        val destinationTransaction = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-USES-RCV-34")
            .single { it.paymentMethod == PaymentMethod.RECEIVED_CHEQUE }
        assertEquals(ChequeTransferDestination.PURCHASE_INVOICE, purchaseTransfer.destinationType)
        assertEquals(ChequeTransferStatus.ACTIVE, purchaseTransfer.status)
        assertEquals(sourceInvoiceId, purchaseTransfer.sourceInvoiceId)
        val sourcePayment = db.invoiceDao().getPaymentsForInvoiceDirect(sourceInvoiceId).single()
        assertEquals(sourcePayment.id, purchaseTransfer.sourceInvoicePaymentId)
        assertNotEquals(destinationPayment.id, purchaseTransfer.sourceInvoicePaymentId)
        assertEquals(purchaseInvoiceId, purchaseTransfer.destinationInvoiceId)
        assertEquals(destinationPayment.id, purchaseTransfer.destinationInvoicePaymentId)
        assertEquals(destinationTransaction.id, purchaseTransfer.destinationFinancialTransactionId)
        assertEquals(receivedCheque.id, destinationPayment.chequeId)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(sourceInvoiceId)!!) }
        }
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(purchaseInvoiceId)!!) }
        }
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(sourceInvoiceId)!!.status)
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(purchaseInvoiceId)!!.status)
        assertEquals(
            ChequeStatus.TRANSFERRED,
            db.chequeDao().getChequeByIdDirect(receivedCheque.id)!!.status
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.bounceCheque(receivedCheque.id, "تلاش برای برگشت چک خرج‌شده در فاکتور خرید") }
        }
        assertEquals(ChequeStatus.TRANSFERRED,
            db.chequeDao().getChequeByIdDirect(receivedCheque.id)!!.status)
        assertEquals(ChequeTransferStatus.ACTIVE, db.chequeTransferDao()
            .getTransfersForChequeDirect(receivedCheque.id).single().status)
    }



    @Test
    fun test_manual_received_cheque_transfer_creates_single_active_ledger_and_rejects_duplicate() = runBlocking {
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RCV-MANUAL-LEDGER-01",
                amount = 180_000L,
                bankName = "بانک مشتری",
                drawerName = "مشتری واگذارکننده",
                dueDateShamsi = "1405/11/20",
                type = ChequeType.RECEIVABLE
            )
        )

        repository.transferReceivableCheque(
            chequeId = chequeId,
            recipientName = "تأمین‌کننده مستقل",
            transferDateShamsi = "1405/10/22",
            notes = "واگذاری بابت تسویه مستقل"
        )

        val cheque = db.chequeDao().getChequeByIdDirect(chequeId)!!
        val transfer = db.chequeTransferDao().getTransfersForChequeDirect(chequeId).single()
        assertEquals(ChequeStatus.TRANSFERRED, cheque.status)
        assertEquals(ChequeTransferDestination.MANUAL, transfer.destinationType)
        assertEquals(ChequeTransferStatus.ACTIVE, transfer.status)
        assertEquals("تأمین‌کننده مستقل", transfer.recipientName)
        assertEquals(180_000L, transfer.amount)
        assertNull(transfer.destinationInvoiceId)
        assertNull(transfer.destinationInvoicePaymentId)
        assertNull(transfer.destinationFinancialTransactionId)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.transferReceivableCheque(
                    chequeId = chequeId,
                    recipientName = "گیرنده دوم",
                    transferDateShamsi = "1405/10/23"
                )
            }
        }
        assertEquals(1, db.chequeTransferDao().getTransfersForChequeDirect(chequeId).size)
        assertEquals(ChequeStatus.TRANSFERRED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.bounceCheque(chequeId, "تلاش برای برگشت چک واگذاری مستقل") }
        }
        assertEquals(ChequeStatus.TRANSFERRED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        assertEquals(ChequeTransferStatus.ACTIVE, db.chequeTransferDao()
            .getTransfersForChequeDirect(chequeId).single().status)
        assertTrue(db.transactionDao().getAllTransactionsDirect().isEmpty())
    }

    @Test
    fun test_backup_restore_preserves_invoice_payment_ledger_identity() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری پشتیبان"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب پشتیبان", type = "بانک", currentBalance = 0L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "BACKUP-PAYMENT-LINK",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری پشتیبان",
                dateShamsi = "1405/09/02",
                finalTotal = 75_000L,
                paidAmount = 75_000L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 75_000L, bankAccountId = bankId))
        )
        val originalPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val originalTransaction = db.transactionDao()
            .getTransactionsForInvoiceDirect("BACKUP-PAYMENT-LINK").single()
        assertEquals(originalPayment.id, originalTransaction.invoicePaymentId)

        val backup = BackupHelper.createBackupJson(repository)
        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        val restoredRepository = BusinessRepository(restoredDb)
        assertTrue(BackupHelper.restoreBackupFromJson(backup, restoredRepository))

        val restoredPayment = restoredRepository.getPaymentsForInvoiceDirect(invoiceId).single()
        val restoredTransaction = restoredDb.transactionDao()
            .getTransactionsForInvoiceDirect("BACKUP-PAYMENT-LINK").single()
        assertEquals(originalPayment.id, restoredPayment.id)
        assertEquals(originalTransaction.id, restoredTransaction.id)
        assertEquals(restoredPayment.id, restoredTransaction.invoicePaymentId)
        restoredDb.close()
    }


    @Test
    fun test_restore_rejects_stock_movement_id_collision_with_different_manual_movement() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای دارای گردش انبار محلی", currentStock = 2.0)
        )
        val localMovement = db.stockDao().getAllMovementsDirect()
            .single { it.productId == productId }

        // Same primary key, product and invoice reference, but a different physical
        // movement. The previous preflight compared only productId/reference number
        // and silently treated this unrelated movement as an identical duplicate.
        val conflictingBackup = JSONObject().put(
            "stock_movements",
            JSONArray().put(
                JSONObject()
                    .put("id", localMovement.id)
                    .put("productId", productId)
                    .put("productName", localMovement.productName)
                    .put("type", localMovement.type)
                    .put("quantity", 3.0)
                    .put("previousStock", 0.0)
                    .put("newStock", 3.0)
                    .put("unitPrice", localMovement.unitPrice)
                    .put("referenceInvoiceNumber", localMovement.referenceInvoiceNumber)
                    .put("reason", "گردش متفاوت از دستگاه دیگر")
                    .put("timestamp", localMovement.timestamp + 1L)
                    .put("dateShamsi", localMovement.dateShamsi)
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = db.stockDao().getAllMovementsDirect()
            .single { it.id == localMovement.id }
        assertEquals(2.0, preserved.quantity, 0.000001)
        assertEquals(2.0, preserved.newStock, 0.000001)
        assertEquals("ثبت موجودی اولیه هنگام تعریف کالا", preserved.reason)
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)
    }

    @Test
    fun test_restore_rejects_invoice_id_collision_without_overwriting_existing_invoice() = runBlocking {
        val existingId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CURRENT-INVOICE-100",
                type = "فروش",
                customerName = "مشتری فعلی",
                dateShamsi = "1405/09/02",
                finalTotal = 90_000L,
                paidAmount = 10_000L,
                remainingBalance = 80_000L,
                notes = "اطلاعات فعلی"
            ),
            emptyList()
        )
        val conflictingBackup = JSONObject().put(
            "invoices",
            JSONArray().put(
                JSONObject()
                    .put("id", existingId)
                    .put("invoiceNumber", "OTHER-INVOICE-999")
                    .put("type", "خرید")
                    .put("customerName", "طرف حساب دیگر")
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = db.invoiceDao().getInvoiceByIdDirect(existingId)!!
        assertEquals("CURRENT-INVOICE-100", preserved.invoiceNumber)
        assertEquals(90_000L, preserved.finalTotal)
        assertEquals("اطلاعات فعلی", preserved.notes)
    }

    @Test
    fun test_restore_rejects_product_id_collision_without_attaching_backup_costing_to_another_product() = runBlocking {
        val existingProductId = repository.saveProduct(
            Product(
                name = "کالای موجود در دستگاه مقصد",
                code = "LOCAL-PRODUCT-IDENTITY-01",
                barcode = "LOCAL-BARCODE-01",
                currentStock = 7.0
            )
        )
        val conflictingBackup = JSONObject()
            .put(
                "products",
                JSONArray().put(
                    JSONObject()
                        .put("id", existingProductId)
                        .put("name", "کالای متفاوت در فایل پشتیبان")
                        .put("code", "BACKUP-PRODUCT-IDENTITY-99")
                        .put("barcode", "BACKUP-BARCODE-99")
                        .put("currentStock", 3.0)
                )
            )
            .put("inventory_cost_balances", JSONArray())
            .put("inventory_cost_movements", JSONArray())

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))

        val products = db.productDao().getAllProductsDirect()
        assertEquals(1, products.size)
        assertEquals(existingProductId, products.single().id)
        assertEquals("کالای موجود در دستگاه مقصد", products.single().name)
        assertEquals("LOCAL-PRODUCT-IDENTITY-01", products.single().code)
        assertEquals(7.0, products.single().currentStock, 0.0)
        assertTrue(db.inventoryCostDao().getAllMovements().isEmpty())
        assertTrue(db.inventoryCostDao().getAllBalances().isEmpty())
    }

    @Test
    fun test_restore_rejects_product_unit_or_service_type_collision_without_importing_stock_history() = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای دارای هویت انبار",
                code = "PRODUCT-UNIT-IDENTITY-01",
                barcode = "PRODUCT-BARCODE-IDENTITY-01",
                unit = "عدد",
                isService = false,
                currentStock = 6.0
            )
        )
        val original = db.productDao().getProductByIdDirect(productId)!!

        fun conflictingBackup(unit: String, isService: Boolean) = JSONObject()
            .put("products", JSONArray().put(
                JSONObject()
                    .put("id", productId)
                    .put("name", original.name)
                    .put("code", original.code)
                    .put("barcode", original.barcode)
                    .put("unit", unit)
                    .put("isService", isService)
                    .put("currentStock", 0.0)
            ))
            .put("stock_movements", JSONArray())
            .put("inventory_cost_balances", JSONArray())
            .put("inventory_cost_movements", JSONArray())

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(unit = "کیلوگرم", isService = false).toString(),
                repository
            )
        )
        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(unit = original.unit, isService = true).toString(),
                repository
            )
        )

        val preserved = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(original.name, preserved.name)
        assertEquals(original.code, preserved.code)
        assertEquals(original.unit, preserved.unit)
        assertEquals(original.isService, preserved.isService)
        assertEquals(6.0, preserved.currentStock, 0.001)
        assertEquals(1, db.productDao().getAllProductsDirect().size)
    }

    @Test
    fun test_restore_rejects_product_barcode_collision_across_different_ids_without_importing_duplicate() = runBlocking {
        val existingProductId = repository.saveProduct(
            Product(
                name = "کالای ثبت‌شده",
                code = "LOCAL-CODE-210",
                barcode = "6260001234567",
                currentStock = 4.0
            )
        )
        val backup = JSONObject().put(
            "products",
            JSONArray().put(
                JSONObject()
                    .put("id", existingProductId + 5000L)
                    .put("name", "کالای همان بارکد در پشتیبان")
                    .put("code", "BACKUP-CODE-210")
                    .put("barcode", "6260001234567")
                    .put("currentStock", 9.0)
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))

        val products = db.productDao().getAllProductsDirect()
        assertEquals(1, products.size)
        assertEquals(existingProductId, products.single().id)
        assertEquals("کالای ثبت‌شده", products.single().name)
        assertEquals("LOCAL-CODE-210", products.single().code)
        assertEquals("6260001234567", products.single().barcode)
        assertEquals(4.0, products.single().currentStock, 0.0)
    }

    @Test
    fun test_restore_rejects_product_barcode_collision_when_backup_product_id_is_missing() = runBlocking {
        val existingProductId = repository.saveProduct(
            Product(
                name = "کالای ثبت‌شده با شناسه معتبر",
                code = "LOCAL-CODE-MISSING-ID",
                barcode = "6260009876543",
                currentStock = 6.0
            )
        )
        val backup = JSONObject().put(
            "products",
            JSONArray().put(
                JSONObject()
                    .put("id", 0L)
                    .put("name", "کالای تکراری بدون شناسه")
                    .put("code", "BACKUP-CODE-MISSING-ID")
                    .put("barcode", "6260009876543")
                    .put("currentStock", 12.0)
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))

        val products = db.productDao().getAllProductsDirect()
        assertEquals(1, products.size)
        assertEquals(existingProductId, products.single().id)
        assertEquals("کالای ثبت‌شده با شناسه معتبر", products.single().name)
        assertEquals("LOCAL-CODE-MISSING-ID", products.single().code)
        assertEquals("6260009876543", products.single().barcode)
        assertEquals(6.0, products.single().currentStock, 0.0)
    }

    @Test
    fun test_restore_rejects_unstable_product_ids_when_referenced_and_negative_ids_atomically() = runBlocking {
        val malformedBackup = JSONObject()
            .put(
                "accounts",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9701L)
                        .put("title", "حسابی که نباید وارد شود")
                        .put("type", "بانک")
                        .put("currentBalance", 500_000L)
                )
            )
            .put(
                "products",
                JSONArray().put(
                    JSONObject()
                        .put("id", 0L)
                        .put("name", "کالای با شناسه ناپایدار")
                        .put("code", "UNSTABLE-PRODUCT-9702")
                        .put("currentStock", 3.0)
                )
            )
            .put(
                "invoices",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9702L)
                        .put("invoiceNumber", "UNSTABLE-PRODUCT-INVOICE-9702")
                        .put("type", "فروش")
                        .put("dateShamsi", "1405/10/20")
                        .put("status", "قطعی")
                )
            )
            .put(
                "invoice_items",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9703L)
                        .put("invoiceId", 9702L)
                        .put("productId", 0L)
                        .put("productName", "کالای با شناسه ناپایدار")
                        .put("quantity", 1.0)
                        .put("unitPrice", 500L)
                        .put("totalPrice", 500L)
                )
            )
            .put(
                "stock_movements",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9704L)
                        .put("productId", 0L)
                        .put("productName", "کالای با شناسه ناپایدار")
                        .put("type", "ورود_دستی")
                        .put("quantity", 3.0)
                        .put("previousStock", 0.0)
                        .put("newStock", 3.0)
                )
            )

        assertFalse(BackupHelper.restoreBackupFromJson(malformedBackup.toString(), repository))
        assertTrue(db.accountAndSettingsDao().getAllAccountsDirect().isEmpty())
        assertTrue(db.productDao().getAllProductsDirect().isEmpty())
        assertTrue(db.invoiceDao().getAllInvoicesDirect().isEmpty())
        assertTrue(db.invoiceDao().getAllInvoiceItemsDirect().isEmpty())
        assertTrue(db.stockDao().getAllMovementsDirect().isEmpty())

        val negativeIdBackup = JSONObject().put(
            "products",
            JSONArray().put(
                JSONObject()
                    .put("id", -7L)
                    .put("name", "کالای دارای شناسه منفی")
                    .put("code", "NEGATIVE-PRODUCT-ID")
            )
        )
        assertFalse(BackupHelper.restoreBackupFromJson(negativeIdBackup.toString(), repository))
        assertTrue(db.productDao().getAllProductsDirect().isEmpty())
    }

    @Test
    fun test_restore_rejects_duplicate_invoice_number_with_different_id() = runBlocking {
        val existingId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "UNIQUE-INVOICE-200",
                type = "فروش",
                customerName = "مشتری فعلی",
                dateShamsi = "1405/09/02",
                finalTotal = 50_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val conflictingBackup = JSONObject().put(
            "invoices",
            JSONArray().put(
                JSONObject()
                    .put("id", existingId + 1000L)
                    .put("invoiceNumber", "UNIQUE-INVOICE-200")
                    .put("type", "خرید")
                    .put("customerName", "تأمین‌کننده دیگر")
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        assertEquals(
            existingId,
            db.invoiceDao().getInvoiceByNumberDirect("UNIQUE-INVOICE-200")!!.id
        )
    }


    @Test
    fun test_restore_rejects_same_invoice_number_linked_to_different_customer() = runBlocking {
        val existingCustomerId = repository.saveCustomer(
            Customer(name = "مشتری مقصد", code = "PARTY-TARGET-01", phone = "09120000001")
        )
        val incomingCustomerId = repository.saveCustomer(
            Customer(name = "مشتری دیگر", code = "PARTY-SOURCE-02", phone = "09120000002")
        )
        val existingInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PARTY-MISMATCH-INVOICE-01",
                type = "فروش",
                customerId = existingCustomerId,
                customerName = "مشتری مقصد",
                finalTotal = 125_000L,
                paidAmount = 25_000L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList()
        )

        val conflictingBackup = JSONObject().put(
            "invoices",
            JSONArray().put(
                JSONObject()
                    .put("id", existingInvoiceId + 5000L)
                    .put("invoiceNumber", "PARTY-MISMATCH-INVOICE-01")
                    .put("type", "فروش")
                    .put("customerId", incomingCustomerId)
                    .put("customerName", "مشتری دیگر")
                    .put("finalTotal", 900_000L)
                    .put("paidAmount", 0L)
                    .put("remainingBalance", 900_000L)
                    .put("status", "قطعی")
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = db.invoiceDao().getInvoiceByIdDirect(existingInvoiceId)!!
        assertEquals(existingCustomerId, preserved.customerId)
        assertEquals(125_000L, preserved.finalTotal)
        assertEquals(25_000L, preserved.paidAmount)
        assertEquals(100_000L, preserved.remainingBalance)
        assertEquals(2, db.customerDao().getAllCustomersDirect().size)
    }

    @Test
    fun test_restore_rejects_duplicate_invoice_ids_inside_same_backup_file() = runBlocking {
        val duplicatedId = 7001L
        val malformedBackup = JSONObject().put(
            "invoices",
            JSONArray()
                .put(
                    JSONObject()
                        .put("id", duplicatedId)
                        .put("invoiceNumber", "DUPLICATE-INVOICE-A")
                        .put("type", "فروش")
                        .put("customerName", "مشتری اول")
                )
                .put(
                    JSONObject()
                        .put("id", duplicatedId)
                        .put("invoiceNumber", "DUPLICATE-INVOICE-B")
                        .put("type", "خرید")
                        .put("customerName", "تأمین‌کننده دوم")
                )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(malformedBackup.toString(), repository))
        assertTrue(db.invoiceDao().getAllInvoicesDirect().isEmpty())
    }



    @Test
    fun test_restore_rejects_loan_installment_id_collision_when_amount_differs() = runBlocking {
        val loanId = repository.saveLoan(
            Loan(loanName = "وام بازیابی", bankName = "بانک آزمون", totalAmount = 5_000L)
        )
        val installmentId = repository.addLoanInstallment(
            LoanInstallment(loanId = loanId, dueDateShamsi = "1405/10/20", amount = 1_000L)
        )
        val existing = db.loanDao().getAllInstallmentsDirect().single()
        val conflictingBackup = JSONObject()
            .put(
                "loans",
                JSONArray().put(
                    JSONObject()
                        .put("id", loanId)
                        .put("loanName", "وام بازیابی")
                        .put("bankName", "بانک آزمون")
                        .put("totalAmount", 5_000L)
                )
            )
            .put(
                "loan_installments",
                JSONArray().put(
                    JSONObject()
                        .put("id", installmentId)
                        .put("loanId", loanId)
                        .put("dueDateShamsi", existing.dueDateShamsi)
                        .put("amount", 2_000L)
                )
            )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        assertEquals(1_000L, db.loanDao().getAllInstallmentsDirect().single().amount)
    }

    @Test
    fun test_restore_maps_cross_device_loan_after_local_metadata_was_edited() = runBlocking {
        val createdAt = 1_735_689_600_123L
        val createdDate = "1403/10/20"
        val localLoanId = repository.saveLoan(
            Loan(
                loanName = "وام اولیه",
                bankName = "بانک اولیه",
                totalAmount = 8_000_000L,
                notes = "توضیحات اولیه",
                createdAt = createdAt,
                createdDateShamsi = createdDate
            )
        )
        repository.saveLoan(
            Loan(
                id = localLoanId,
                loanName = "وام ویرایش‌شده",
                bankName = "بانک جدید",
                totalAmount = 9_500_000L,
                notes = "توضیحات اصلاح‌شده",
                createdAt = createdAt,
                createdDateShamsi = createdDate
            )
        )
        val backup = JSONObject()
            .put("loans", JSONArray().put(
                JSONObject()
                    .put("id", 991_001L)
                    .put("loanName", "وام اولیه")
                    .put("bankName", "بانک اولیه")
                    .put("totalAmount", 8_000_000L)
                    .put("notes", "توضیحات اولیه")
                    .put("createdAt", createdAt)
                    .put("createdDateShamsi", createdDate)
            ))
            .put("loan_installments", JSONArray().put(
                JSONObject()
                    .put("id", 991_002L)
                    .put("loanId", 991_001L)
                    .put("dueDateShamsi", "1405/10/20")
                    .put("amount", 750_000L)
                    .put("isPaid", false)
                    .put("notes", "قسط بازیابی‌شده")
            ))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val loans = db.loanDao().getAllLoansDirect()
        val installments = db.loanDao().getAllInstallmentsDirect()
        assertEquals(1, loans.size)
        assertEquals(localLoanId, loans.single().id)
        assertEquals("وام ویرایش‌شده", loans.single().loanName)
        assertEquals(9_500_000L, loans.single().totalAmount)
        assertEquals(1, installments.size)
        assertEquals(localLoanId, installments.single().loanId)
    }

    @Test
    fun test_restore_refuses_ambiguous_cross_device_loan_timestamp_without_attaching_installments() = runBlocking {
        val createdAt = 1_735_689_600_456L
        val createdDate = "1403/10/20"
        repository.saveLoan(
            Loan(
                loanName = "وام اول",
                bankName = "بانک الف",
                totalAmount = 5_000_000L,
                createdAt = createdAt,
                createdDateShamsi = createdDate
            )
        )
        repository.saveLoan(
            Loan(
                loanName = "وام دوم",
                bankName = "بانک ب",
                totalAmount = 7_000_000L,
                createdAt = createdAt,
                createdDateShamsi = createdDate
            )
        )
        val backup = JSONObject()
            .put("loans", JSONArray().put(
                JSONObject()
                    .put("id", 992_001L)
                    .put("loanName", "وام مبدأ")
                    .put("bankName", "بانک مبدأ")
                    .put("totalAmount", 6_000_000L)
                    .put("createdAt", createdAt)
                    .put("createdDateShamsi", createdDate)
            ))
            .put("loan_installments", JSONArray().put(
                JSONObject()
                    .put("id", 992_002L)
                    .put("loanId", 992_001L)
                    .put("dueDateShamsi", "1405/10/20")
                    .put("amount", 500_000L)
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(2, db.loanDao().getAllLoansDirect().size)
        assertTrue(db.loanDao().getAllInstallmentsDirect().isEmpty())
    }

    @Test
    fun test_restore_maps_cross_device_loan_id_and_keeps_installment_attached_to_existing_loan() = runBlocking {
        val sourceLoan = Loan(
            id = 901L,
            loanName = "وام تجهیز",
            bankName = "بانک آزمون",
            totalAmount = 8_000_000L,
            notes = "تسهیلات توسعه",
            createdAt = 1_735_689_600_000L,
            createdDateShamsi = "1403/10/20"
        )
        val localLoanId = repository.saveLoan(sourceLoan.copy(id = 0L))
        val backup = JSONObject()
            .put(
                "loans",
                JSONArray().put(
                    JSONObject()
                        .put("id", sourceLoan.id)
                        .put("loanName", sourceLoan.loanName)
                        .put("bankName", sourceLoan.bankName)
                        .put("totalAmount", sourceLoan.totalAmount)
                        .put("notes", sourceLoan.notes)
                        .put("createdAt", sourceLoan.createdAt)
                        .put("createdDateShamsi", sourceLoan.createdDateShamsi)
                )
            )
            .put(
                "loan_installments",
                JSONArray().put(
                    JSONObject()
                        .put("id", 902L)
                        .put("loanId", sourceLoan.id)
                        .put("dueDateShamsi", "1405/10/20")
                        .put("amount", 750_000L)
                        .put("isPaid", false)
                        .put("notes", "قسط اول")
                )
            )

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val loans = db.loanDao().getAllLoansDirect()
        val installments = db.loanDao().getAllInstallmentsDirect()
        assertEquals(1, loans.size)
        assertEquals(localLoanId, loans.single().id)
        assertEquals(1, installments.size)
        assertEquals(localLoanId, installments.single().loanId)
        assertEquals(750_000L, installments.single().amount)
    }

    @Test
    fun test_restore_rejects_cheque_identity_collision_with_different_owner_or_account() = runBlocking {
        val ownerId = repository.saveCustomer(Customer(name = "صاحب اصلی چک", type = "مشتری"))
        val otherOwnerId = repository.saveCustomer(Customer(name = "صاحب متفاوت چک", type = "مشتری"))
        val bankId = repository.saveAccount(BankAccount(title = "حساب اصلی چک", type = "بانک"))
        val otherBankId = repository.saveAccount(BankAccount(title = "حساب متفاوت چک", type = "بانک"))
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RESTORE-CHEQUE-IDENTITY-01",
                amount = 75_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/25",
                customerId = ownerId,
                customerName = "صاحب اصلی چک",
                depositedBankAccountId = bankId
            )
        )
        val existing = db.chequeDao().getChequeByIdDirect(chequeId)!!
        fun conflictingBackup(customerId: Long, accountId: Long, dueDate: String = existing.dueDateShamsi) = JSONObject().put(
            "cheques",
            JSONArray().put(
                JSONObject()
                    .put("id", existing.id)
                    .put("chequeNumber", existing.chequeNumber)
                    .put("amount", existing.amount)
                    .put("bankName", existing.bankName)
                    .put("issueDateShamsi", existing.issueDateShamsi)
                    .put("dueDateShamsi", dueDate)
                    .put("type", existing.type)
                    .put("customerId", customerId)
                    .put("customerName", existing.customerName)
                    .put("depositedBankAccountId", accountId)
                    .put("invoiceNumber", existing.invoiceNumber)
            )
        )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(otherOwnerId, bankId).toString(),
                repository
            )
        )
        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(ownerId, otherBankId).toString(),
                repository
            )
        )
        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(ownerId, bankId, "1405/10/26").toString(),
                repository
            )
        )
        val preserved = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ownerId, preserved.customerId)
        assertEquals(bankId, preserved.depositedBankAccountId)
        assertEquals(ChequeStatus.PENDING, preserved.status)
    }

    @Test
    fun test_restore_rejects_cheque_book_identity_collision_when_range_changes() = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب دسته‌چک بازیابی", type = "بانک")
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = accountId,
                bankTitle = "بانک آزمون",
                seriesNumber = "RESTORE-BOOK-IDENTITY-01",
                startNumber = 9201L,
                endNumber = 9210L,
                totalLeaves = 10
            )
        )

        val conflictingBackup = JSONObject().put(
            "cheque_books",
            JSONArray().put(
                JSONObject()
                    .put("id", bookId)
                    .put("bankAccountId", accountId)
                    .put("bankTitle", "بانک آزمون")
                    .put("seriesNumber", "RESTORE-BOOK-IDENTITY-01")
                    .put("startNumber", 9201L)
                    .put("endNumber", 9299L)
                    .put("totalLeaves", 99)
                    .put("usedLeaves", 0)
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = repository.getChequeBookById(bookId)!!
        assertEquals(9201L, preserved.startNumber)
        assertEquals(9210L, preserved.endNumber)
        assertEquals(10, preserved.totalLeaves)
        assertEquals(accountId, preserved.bankAccountId)
    }


    @Test
    fun test_restore_rejects_duplicate_cheque_book_series_for_same_account_atomically() = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب سری دسته‌چک", type = "بانک")
        )
        val existingBookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = accountId,
                bankTitle = "بانک آزمون",
                seriesNumber = "SERIES-BOOK-۰۱",
                startNumber = 9301L,
                endNumber = 9302L,
                totalLeaves = 2
            )
        )

        val conflictWithExisting = JSONObject().put(
            "cheque_books",
            JSONArray().put(
                JSONObject()
                    .put("id", existingBookId + 1000L)
                    .put("bankAccountId", accountId)
                    .put("bankTitle", "بانک آزمون")
                    .put("seriesNumber", "series-book-01")
                    .put("startNumber", 9401L)
                    .put("endNumber", 9402L)
                    .put("totalLeaves", 2)
            )
        )
        assertFalse(BackupHelper.restoreBackupFromJson(conflictWithExisting.toString(), repository))
        assertEquals(1, db.chequeBookDao().getAllChequeBooksDirect().size)
        assertEquals(existingBookId, db.chequeBookDao().getAllChequeBooksDirect().single().id)

        val duplicateInsideBackup = JSONObject().put(
            "cheque_books",
            JSONArray()
                .put(
                    JSONObject()
                        .put("id", existingBookId + 2000L)
                        .put("bankAccountId", accountId)
                        .put("bankTitle", "بانک آزمون")
                        .put("seriesNumber", "SERIES-BOOK-02")
                        .put("startNumber", 9501L)
                        .put("endNumber", 9502L)
                        .put("totalLeaves", 2)
                )
                .put(
                    JSONObject()
                        .put("id", existingBookId + 2001L)
                        .put("bankAccountId", accountId)
                        .put("bankTitle", "بانک آزمون")
                        .put("seriesNumber", "series-book-۰۲")
                        .put("startNumber", 9601L)
                        .put("endNumber", 9602L)
                        .put("totalLeaves", 2)
                )
        )
        assertFalse(BackupHelper.restoreBackupFromJson(duplicateInsideBackup.toString(), repository))
        assertEquals(1, db.chequeBookDao().getAllChequeBooksDirect().size)
    }


    @Test
    fun test_cancelling_invoice_with_cleared_cheque_is_blocked_and_history_preserved() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون ابطال", type = "بانک", currentBalance = 1_000_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون ابطال", type = "تأمین‌کننده")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-CLEARED-CANCEL-GUARD",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون ابطال",
                dateShamsi = "1405/09/03",
                finalTotal = 300_000L,
                paidAmount = 300_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 300_000L,
                    trackingNumber = "OWN-CLEAR-CANCEL-01",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمون ابطال",
                    notes = "سررسید: 1405/10/20"
                )
            )
        )
        val cheque = db.chequeDao()
            .getChequesForInvoiceDirect("PUR-CLEARED-CANCEL-GUARD").single()
        repository.clearCheque(cheque.id, bankId, "1405/10/20")

        val balanceAfterClearing = repository.getAccountByIdDirect(bankId)!!.currentBalance
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)
            }
        }

        assertEquals(
            ChequeStatus.CLEARED,
            db.chequeDao().getChequeByIdDirect(cheque.id)!!.status
        )
        assertEquals(
            balanceAfterClearing,
            repository.getAccountByIdDirect(bankId)!!.currentBalance
        )
        assertEquals(
            "قطعی",
            db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status
        )
        assertEquals(
            1,
            db.transactionDao().getTransactionsForInvoiceDirect("PUR-CLEARED-CANCEL-GUARD")
                .count { it.paymentMethod == PaymentMethod.CHEQUE }
        )
    }


    @Test
    fun test_bounced_own_cheques_restore_supplier_debt_and_reverse_bank_only_if_cleared_35(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون برگشت چک", type = "بانک", currentBalance = 1_000_000L)
        )

        val pendingSupplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک در انتظار", type = "تأمین‌کننده")
        )
        val pendingInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-OWN-BOUNCE-PENDING-35",
                type = "خرید",
                customerId = pendingSupplierId,
                customerName = "تأمین‌کننده چک در انتظار",
                dateShamsi = "1405/09/03",
                finalTotal = 400_000L,
                paidAmount = 150_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 150_000L,
                    trackingNumber = "OWN-BOUNCE-PENDING-35",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمون برگشت چک"
                )
            )
        )
        val pendingCheque = db.chequeDao()
            .getChequesForInvoiceDirect("PUR-OWN-BOUNCE-PENDING-35").single()
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        repository.updateChequeStatusWithFinancialEffect(
            pendingCheque.id,
            ChequeStatus.BOUNCED,
            actionDateShamsi = "1405/10/20",
            reasonOrNotes = "عدم پرداخت"
        )
        val pendingInvoice = db.invoiceDao().getInvoiceByIdDirect(pendingInvoiceId)!!
        assertEquals(0L, pendingInvoice.paidAmount)
        assertEquals(400_000L, pendingInvoice.remainingBalance)
        assertEquals(-400_000L, db.customerDao().getCustomerByIdDirect(pendingSupplierId)!!.currentBalance)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val clearedSupplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک وصول‌شده", type = "تأمین‌کننده")
        )
        val clearedInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-OWN-BOUNCE-CLEARED-35",
                type = "خرید",
                customerId = clearedSupplierId,
                customerName = "تأمین‌کننده چک وصول‌شده",
                dateShamsi = "1405/09/03",
                finalTotal = 300_000L,
                paidAmount = 200_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 200_000L,
                    trackingNumber = "OWN-BOUNCE-CLEARED-35",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمون برگشت چک"
                )
            )
        )
        val clearedCheque = db.chequeDao()
            .getChequesForInvoiceDirect("PUR-OWN-BOUNCE-CLEARED-35").single()
        repository.clearCheque(clearedCheque.id, bankId, "1405/10/19")
        assertEquals(800_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.updateChequeStatusWithFinancialEffect(
            clearedCheque.id,
            ChequeStatus.BOUNCED,
            actionDateShamsi = "1405/10/21",
            reasonOrNotes = "برگشت پس از وصول"
        )
        val clearedInvoice = db.invoiceDao().getInvoiceByIdDirect(clearedInvoiceId)!!
        assertEquals(0L, clearedInvoice.paidAmount)
        assertEquals(300_000L, clearedInvoice.remainingBalance)
        assertEquals(-300_000L, db.customerDao().getCustomerByIdDirect(clearedSupplierId)!!.currentBalance)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(
            1,
            repository.getTransactionsForAccountDirect(bankId).count { it.type == "برگشت_پرداخت_چک" }
        )
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(clearedCheque.id)!!.status)
    }


    @Test
    fun test_paid_sales_invoice_rejects_removing_all_items_and_preserves_financial_state_36(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری حذف کامل اقلام", type = "مشتری"))
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب دریافت فروش", type = "بانک", currentBalance = 1_000_000L)
        )
        val productId = repository.saveProduct(
            Product(name = "کالای حذف‌شونده", salePrice = 100_000L, currentStock = 5.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "EDIT-REMOVE-ALL-ITEMS-36",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری حذف کامل اقلام",
                dateShamsi = "1405/10/20",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 40_000L,
                remainingBalance = 60_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای حذف‌شونده",
                    quantity = 1.0,
                    unitPrice = 100_000L,
                    totalPrice = 100_000L
                )
            ),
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
        val loaded = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val edited = loaded.invoice.copy(
            subtotal = 0L,
            finalTotal = 0L,
            paidAmount = 40_000L,
            remainingBalance = 0L
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(edited, emptyList(), loaded.payments)
            }
        }

        // Rejected edits must be atomic: invoice, receipt, account and stock remain unchanged.
        val unchanged = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(1, unchanged.items.size)
        assertEquals(loaded.items.single().id, unchanged.items.single().id)
        assertEquals(1, unchanged.payments.size)
        assertEquals(loaded.payments.single().id, unchanged.payments.single().id)
        assertEquals(100_000L, unchanged.invoice.finalTotal)
        assertEquals(40_000L, unchanged.invoice.paidAmount)
        assertEquals(60_000L, unchanged.invoice.remainingBalance)
        assertEquals(60_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_040_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(
            1,
            db.transactionDao().getTransactionsForInvoiceDirect("EDIT-REMOVE-ALL-ITEMS-36").size
        )
    }

    @Test
    fun test_repeated_backup_restore_is_idempotent_and_preserves_newer_balance_37(): Unit = runBlocking {
        val sourceCustomerId = repository.saveCustomer(
            Customer(name = "مشتری پشتیبان", code = "BACKUP-IDEMPOTENT-37", currentBalance = 450_000L)
        )
        val backupJson = BackupHelper.createBackupJson(repository)

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val restoredRepository = BusinessRepository(restoredDb)
        try {
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))
            val firstRestore = restoredDb.customerDao().getCustomerByIdDirect(sourceCustomerId)!!
            assertEquals(450_000L, firstRestore.currentBalance)

            // Simulate a later ledger posting on this device. Editing customer details
            // must not be used to change a ledger-controlled balance.
            restoredDb.customerDao().adjustCustomerBalance(sourceCustomerId, 450_000L)
            assertEquals(
                900_000L,
                restoredDb.customerDao().getCustomerByIdDirect(sourceCustomerId)!!.currentBalance
            )
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))

            val customers = restoredRepository.allCustomers.first()
            assertEquals(1, customers.count { it.code == "BACKUP-IDEMPOTENT-37" })
            assertEquals(
                900_000L,
                restoredDb.customerDao().getCustomerByIdDirect(sourceCustomerId)!!.currentBalance
            )
        } finally {
            restoredDb.close()
        }
    }


    @Test
    fun test_account_transfer_is_one_row_and_appears_outgoing_and_incoming_in_account_ledgers_38(): Unit = runBlocking {
        val sourceId = repository.saveAccount(
            BankAccount(title = "حساب مبدأ", type = "بانک", currentBalance = 1_000L)
        )
        val destinationId = repository.saveAccount(
            BankAccount(title = "حساب مقصد", type = "بانک", currentBalance = 500L)
        )

        repository.transferBetweenAccounts(sourceId, destinationId, 200L, "آزمایش انتقال")

        assertEquals(800L, repository.getAccountByIdDirect(sourceId)!!.currentBalance)
        assertEquals(700L, repository.getAccountByIdDirect(destinationId)!!.currentBalance)

        val sourceLedger = db.transactionDao().getTransactionsForAccountDirect(sourceId)
        val destinationLedger = db.transactionDao().getTransactionsForAccountDirect(destinationId)
        assertEquals(1, sourceLedger.size)
        assertEquals(1, destinationLedger.size)
        assertEquals(sourceLedger.single().id, destinationLedger.single().id)
        assertEquals(sourceId, sourceLedger.single().bankAccountId)
        assertEquals(destinationId, destinationLedger.single().toBankAccountId)

        val globalTransfers = repository.allTransactions.first().filter { it.type == "انتقال_حساب" }
        assertEquals("فهرست کلی باید فقط یک ردیف انتقال داشته باشد", 1, globalTransfers.size)
    }

    @Test
    fun test_confirmed_overdraft_expense_and_transfer_preserve_negative_account_balances_46(): Unit = runBlocking {
        val expenseAccountId = repository.saveAccount(
            BankAccount(title = "حساب هزینه", type = "بانک", currentBalance = 100L)
        )
        repository.recordTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 250L,
                bankAccountId = expenseAccountId,
                bankAccountName = "حساب هزینه",
                category = "آزمایش کسری",
                description = "برداشت بیش از موجودی"
            )
        )
        assertEquals(-150L, repository.getAccountByIdDirect(expenseAccountId)!!.currentBalance)

        val sourceId = repository.saveAccount(
            BankAccount(title = "مبدأ کسری", type = "بانک", currentBalance = 50L)
        )
        val destinationId = repository.saveAccount(
            BankAccount(title = "مقصد کسری", type = "بانک", currentBalance = 0L)
        )
        repository.transferBetweenAccounts(sourceId, destinationId, 90L, "انتقال بیش از موجودی")

        assertEquals(-40L, repository.getAccountByIdDirect(sourceId)!!.currentBalance)
        assertEquals(90L, repository.getAccountByIdDirect(destinationId)!!.currentBalance)
        assertEquals(
            1,
            db.transactionDao().getTransactionsForAccountDirect(sourceId)
                .count { it.type == "انتقال_حساب" }
        )
        assertEquals(
            1,
            db.transactionDao().getTransactionsForAccountDirect(destinationId)
                .count { it.type == "انتقال_حساب" }
        )
    }

    @Test
    fun test_clearing_payable_cheque_can_create_negative_balance_and_records_outflow_47(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک پرداختی کسری", type = "بانک", currentBalance = 50L)
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "OVERDRAFT-PAYABLE-47",
                amount = 120L,
                bankName = "بانک آزمایشی",
                dueDateShamsi = "1405/09/20",
                type = ChequeType.PAYABLE
            )
        )

        repository.clearCheque(chequeId, bankId, "1405/09/20")

        assertEquals(-70L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.CLEARED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)
        val ledger = repository.getTransactionsForAccountDirect(bankId)
        assertEquals(1, ledger.count { it.trackingNumber == "OVERDRAFT-PAYABLE-47" })
        assertEquals("پرداخت_به_تأمین_کننده", ledger.single().type)
    }

    @Test
    fun test_purchase_invoice_cash_payment_can_overdraw_selected_account_48(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده کسری", type = "تأمین‌کننده")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب پرداخت خرید", type = "بانک", currentBalance = 100L)
        )

        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-OVERDRAFT-48",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده کسری",
                dateShamsi = "1405/09/20",
                finalTotal = 250L,
                paidAmount = 250L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    invoiceNumber = "PURCHASE-OVERDRAFT-48",
                    method = PaymentMethod.CASH,
                    amount = 250L,
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب پرداخت خرید"
                )
            )
        )

        assertTrue(invoiceId > 0L)
        assertEquals(-150L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(
            1,
            repository.getTransactionsForAccountDirect(bankId)
                .count { it.referenceInvoiceNumber == "PURCHASE-OVERDRAFT-48" && it.amount == 250L }
        )
    }

    @Test
    fun test_transfer_destination_survives_backup_restore_and_legacy_transactions_default_to_null_39(): Unit = runBlocking {
        val sourceId = repository.saveAccount(BankAccount(title = "مبدأ پشتیبان", type = "بانک", currentBalance = 2_000L))
        val destinationId = repository.saveAccount(BankAccount(title = "مقصد پشتیبان", type = "بانک", currentBalance = 0L))
        repository.transferBetweenAccounts(sourceId, destinationId, 350L, "انتقال قابل پشتیبان‌گیری")
        val backup = BackupHelper.createBackupJson(repository)

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backup, restoredRepository))
            val restoredTransfer = restoredDb.transactionDao().getAllTransactionsDirect().single { it.type == "انتقال_حساب" }
            assertEquals(sourceId, restoredTransfer.bankAccountId)
            assertEquals(destinationId, restoredTransfer.toBankAccountId)
            assertEquals(1, restoredDb.transactionDao().getTransactionsForAccountDirect(sourceId).size)
            assertEquals(1, restoredDb.transactionDao().getTransactionsForAccountDirect(destinationId).size)

            val legacyTransactionBackup = JSONObject().put(
                "transactions",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9001L)
                        .put("type", "درآمد_متفرقه")
                        .put("amount", 125L)
                        .put("bankAccountId", sourceId)
                        .put("bankAccountName", "مبدأ پشتیبان")
                )
            ).toString()
            assertTrue(BackupHelper.restoreBackupFromJson(legacyTransactionBackup, restoredRepository))
            // Restore assigns a destination-local primary key; source backup IDs are not retained.
            val legacyTransaction = restoredDb.transactionDao().getAllTransactionsDirect()
                .single { it.type == "درآمد_متفرقه" && it.amount == 125L }
            assertNotEquals(9001L, legacyTransaction.id)
            assertNull(legacyTransaction.toBankAccountId)
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun test_room_migration_8_to_9_adds_invoice_payment_identity_without_losing_transactions(): Unit {
        val dbName = "migration_test_v8_v9.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `financial_transactions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `type` TEXT NOT NULL,
                                `amount` INTEGER NOT NULL,
                                `bankAccountId` INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL("INSERT INTO financial_transactions (id, type, amount, bankAccountId) VALUES (1, 'دریافت_از_مشتری', 450, 12)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_8_9.migrate(sqliteDb)

            val columns = mutableSetOf<String>()
            sqliteDb.query("PRAGMA table_info(`financial_transactions`)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) columns.add(cursor.getString(nameIndex))
            }
            assertTrue(columns.contains("invoicePaymentId"))

            sqliteDb.query("SELECT id, type, amount, bankAccountId, invoicePaymentId FROM financial_transactions WHERE id = 1").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1L, cursor.getLong(0))
                assertEquals("دریافت_از_مشتری", cursor.getString(1))
                assertEquals(450L, cursor.getLong(2))
                assertEquals(12L, cursor.getLong(3))
                assertTrue(cursor.isNull(4))
            }

            sqliteDb.query("PRAGMA index_list(`financial_transactions`)").use { cursor ->
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("name")) == "index_financial_transactions_invoicePaymentId") found = true
                }
                assertTrue(found)
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }


    @Test
    fun test_room_migration_9_to_10_adds_transfer_destination_without_losing_transactions_40(): Unit {
        val dbName = "migration_test_v9_v10.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `financial_transactions` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `type` TEXT NOT NULL,
                                `amount` INTEGER NOT NULL,
                                `bankAccountId` INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL("INSERT INTO financial_transactions (id, type, amount, bankAccountId) VALUES (1, 'انتقال_حساب', 250, 10)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_9_10.migrate(sqliteDb)
            val columns = mutableSetOf<String>()
            sqliteDb.query("PRAGMA table_info(`financial_transactions`)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) columns.add(cursor.getString(nameIndex))
            }
            assertTrue(columns.contains("toBankAccountId"))
            sqliteDb.query("SELECT id, amount, toBankAccountId FROM financial_transactions WHERE id = 1").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1L, cursor.getLong(0))
                assertEquals(250L, cursor.getLong(1))
                assertTrue(cursor.isNull(2))
            }
            sqliteDb.query("PRAGMA index_list(`financial_transactions`)").use { cursor ->
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("name")) == "index_financial_transactions_toBankAccountId") found = true
                }
                assertTrue(found)
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }



    @Test
    fun test_manual_stock_adjustment_audit_is_atomic_43(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون تاریخچه", currentStock = 4.0)
        )
        val auditCountAfterProductCreation = db.auditLogDao().getAllDirect().size
        val initialMovementCount = db.stockDao().getAllMovementsDirect().size

        // Invalid manual adjustments must not alter stock, movement history, or audit history.
        for (invalidDelta in listOf(0.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.recordManualStockAdjustment(
                        productId = productId,
                        quantityDelta = invalidDelta,
                        type = "ورود_دستی",
                        reason = "ورودی نامعتبر"
                    )
                }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = productId,
                    quantityDelta = 1.0,
                    type = "نوع_نامعتبر",
                    reason = "آزمون"
                )
            }
        }
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(initialMovementCount, db.stockDao().getAllMovementsDirect().size)
        assertEquals(auditCountAfterProductCreation, db.auditLogDao().getAllDirect().size)

        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = -1.0,
            type = "خروج_دستی",
            reason = "مصرف آزمایشی"
        )

        val product = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(3.0, product.currentStock, 0.001)
        val logs = db.auditLogDao().getAllDirect()
        assertEquals(auditCountAfterProductCreation + 1, logs.size)
        val adjustmentLog = logs.single { it.action == "اصلاح موجودی" }
        assertEquals(productId, adjustmentLog.entityId)
        assertTrue(adjustmentLog.description.contains("مصرف آزمایشی"))

        repository.recordManualStockAdjustment(
            productId = Long.MAX_VALUE,
            quantityDelta = 5.0,
            type = "ورود_دستی",
            reason = "کالای ناموجود"
        )
        assertEquals(
            "عملیات نامعتبر نباید سابقه ایجاد کند",
            auditCountAfterProductCreation + 1,
            db.auditLogDao().getAllDirect().size
        )
    }

    @Test
    fun test_cheque_audit_events_are_atomic_and_not_duplicated_42(): Unit = runBlocking {
        val transferableId = repository.saveCheque(
            Cheque(
                chequeNumber = "AUDIT-TRANSFER-42",
                amount = 100_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )
        var logs = db.auditLogDao().getAllDirect()
        assertEquals(1, logs.size)
        assertEquals("ثبت چک", logs.single().action)

        val transferable = db.chequeDao().getChequeByIdDirect(transferableId)!!
        repository.saveCheque(transferable.copy(notes = "ویرایش توضیحات"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.action == "ویرایش چک" })

        repository.transferReceivableCheque(transferableId, "تأمین‌کننده آزمون", "1405/09/05")
        logs = db.auditLogDao().getAllDirect()
        assertEquals(3, logs.size)
        assertTrue(logs.any { it.action == "واگذاری چک مشتری" })

        val bankId = repository.saveAccount(BankAccount(title = "بانک وصول آزمون", type = "بانک", currentBalance = 500_000L))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(4, logs.size)
        assertTrue(logs.any { it.action == "ایجاد حساب" })
        val clearingId = repository.saveCheque(
            Cheque(
                chequeNumber = "AUDIT-CLEAR-42",
                amount = 50_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )
        repository.clearCheque(clearingId, bankId, "1405/10/21")
        logs = db.auditLogDao().getAllDirect()
        assertEquals(6, logs.size)
        assertTrue(logs.any { it.action == "وصول چک" && it.entityId == clearingId })

        repository.bounceCheque(clearingId, "آزمایش برگشت")
        logs = db.auditLogDao().getAllDirect()
        assertEquals(7, logs.size)
        assertTrue(logs.any { it.action == "برگشت چک" && it.entityId == clearingId })

        val expenseId = repository.saveCheque(
            Cheque(
                chequeNumber = "AUDIT-EXPENSE-42",
                amount = 25_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )
        repository.spendReceivableChequeForExpense(expenseId, "هزینه آزمون", "1405/10/22")
        logs = db.auditLogDao().getAllDirect()
        assertEquals(9, logs.size)
        assertTrue(logs.any { it.action == "خرج چک دریافتی بابت هزینه" && it.entityId == expenseId })

        val deleteId = repository.saveCheque(
            Cheque(
                chequeNumber = "AUDIT-DELETE-42",
                amount = 10_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )
        repository.deleteCheque(db.chequeDao().getChequeByIdDirect(deleteId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(11, logs.size)
        assertTrue(logs.any { it.action == "حذف چک" && it.entityId == deleteId })
        assertNull(db.chequeDao().getChequeByIdDirect(deleteId))
    }

    @Test
    fun test_cheque_book_save_and_delete_audit_are_atomic_43(): Unit = runBlocking {
        val savedId = repository.saveChequeBook(
            ChequeBook(
                bankTitle = "بانک آزمون",
                seriesNumber = "AUDIT-BOOK-43",
                startNumber = 1001L,
                endNumber = 1050L,
                totalLeaves = 50,
                issueDateShamsi = "1405/10/20"
            )
        )
        var logs = db.auditLogDao().getAllDirect()
        assertEquals(1, logs.size)
        assertEquals("ثبت دسته‌چک", logs.single().action)
        assertEquals(savedId, logs.single().entityId)

        val book = db.chequeBookDao().getChequeBookByIdDirect(savedId)!!
        repository.saveChequeBook(book.copy(notes = "ویرایش آزمایشی"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.action == "ویرایش دسته‌چک" && it.entityId == savedId })

        repository.deleteChequeBook(db.chequeBookDao().getChequeBookByIdDirect(savedId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(3, logs.size)
        assertTrue(logs.any { it.action == "حذف دسته‌چک" && it.entityId == savedId })
        assertNull(db.chequeBookDao().getChequeBookByIdDirect(savedId))
    }

    @Test
    fun test_invoice_audit_is_atomic_with_save_and_cancel_41(): Unit = runBlocking {
        val invoice = Invoice(
            invoiceNumber = "AUDIT-ATOMIC-41",
            type = "خرید",
            dateShamsi = "1405/08/01",
            subtotal = 0L,
            finalTotal = 0L,
            paidAmount = 0L,
            remainingBalance = 0L
        )

        val invoiceId = repository.saveInvoiceWithItems(invoice, emptyList())
        var logs = db.auditLogDao().getAllDirect()
        assertEquals(1, logs.size)
        assertEquals("ثبت فاکتور", logs.single().action)
        assertEquals(invoiceId, logs.single().entityId)

        repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.action == "ابطال" })

        val duplicate = invoice.copy(id = 0, invoiceNumber = "AUDIT-ATOMIC-41")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(duplicate, emptyList()) }
        }
        assertEquals("شکست عملیات نباید رویداد تاریخچه نیمه‌کاره بسازد", 2, db.auditLogDao().getAllDirect().size)

        repository.recordTransaction(
            FinancialTransaction(type = "هزینه", amount = 1_250L, category = "آزمایش")
        )
        val afterTransaction = db.auditLogDao().getAllDirect()
        assertEquals(3, afterTransaction.size)
        assertTrue(afterTransaction.any { it.action == "ثبت تراکنش" && it.description.contains("1250") })
    }


    @Test
    fun test_loan_and_installment_audit_events_are_atomic_and_not_duplicated_44(): Unit = runBlocking {
        val loanId = repository.saveLoan(
            Loan(loanName = "وام تاریخچه", bankName = "بانک آزمون", totalAmount = 3_000_000L)
        )
        var logs = db.auditLogDao().getAllDirect()
        assertEquals(1, logs.size)
        assertEquals("ثبت وام", logs.single().action)

        val loan = db.loanDao().getAllLoansDirect().single()
        repository.saveLoan(loan.copy(loanName = "وام ویرایش‌شده"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.action == "ویرایش وام" && it.entityId == loanId })

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addLoanInstallment(
                    LoanInstallment(loanId = loanId, dueDateShamsi = "1405/10/31", amount = 300_000L)
                )
            }
        }
        assertEquals("تاریخ نامعتبر نباید سابقه ناقص بسازد", 2, db.auditLogDao().getAllDirect().size)

        for (invalidAmount in listOf(0L, -1L)) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.addLoanInstallment(
                        LoanInstallment(loanId = loanId, dueDateShamsi = "1405/10/20", amount = invalidAmount)
                    )
                }
            }
        }
        assertTrue("قسط با مبلغ نامعتبر نباید ذخیره شود", db.loanDao().getAllInstallmentsDirect().isEmpty())
        assertEquals("مبلغ نامعتبر نباید سابقه بسازد", 2, db.auditLogDao().getAllDirect().size)

        val installmentId = repository.addLoanInstallment(
            LoanInstallment(loanId = loanId, dueDateShamsi = "1405/10/20", amount = 300_000L)
        )
        logs = db.auditLogDao().getAllDirect()
        assertEquals(3, logs.size)
        assertTrue(logs.any { it.action == "ثبت قسط" && it.entityId == installmentId })

        val installment = db.loanDao().getAllInstallmentsDirect().single()
        repository.updateLoanInstallment(installment.copy(amount = 350_000L, dueDateShamsi = "1405/10/21"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(4, logs.size)
        assertTrue(logs.any { it.action == "ویرایش قسط" && it.entityId == installmentId })

        for (invalidAmount in listOf(0L, -1L)) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.updateLoanInstallment(installment.copy(amount = invalidAmount))
                }
            }
        }
        assertEquals("ویرایش نامعتبر نباید مبلغ قسط را تغییر دهد", 350_000L, db.loanDao().getAllInstallmentsDirect().single().amount)
        assertEquals("ویرایش نامعتبر نباید سابقه بسازد", 4, db.auditLogDao().getAllDirect().size)

        val updated = db.loanDao().getAllInstallmentsDirect().single()
        repository.setLoanInstallmentPaid(updated, true)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(5, logs.size)
        assertTrue(logs.any { it.action == "پرداخت قسط" && it.entityId == installmentId })

        repository.setLoanInstallmentPaid(updated, true)
        assertEquals("تکرار همان وضعیت نباید سابقه تکراری بسازد", 5, db.auditLogDao().getAllDirect().size)

        repository.setLoanInstallmentPaid(updated, false)
        assertEquals(6, db.auditLogDao().getAllDirect().size)
        repository.deleteLoanInstallment(installmentId)
        assertEquals(7, db.auditLogDao().getAllDirect().size)
        repository.deleteLoan(db.loanDao().getAllLoansDirect().single())
        logs = db.auditLogDao().getAllDirect()
        assertEquals(8, logs.size)
        assertTrue(logs.any { it.action == "حذف قسط" && it.entityId == installmentId })
        assertTrue(logs.any { it.action == "حذف وام" && it.entityId == loanId })
    }



    @Test
    fun editing_customer_and_account_details_preserves_ledger_controlled_balances(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "طرف حساب مانده‌دار", currentBalance = 125_000L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب دارای موجودی", type = "بانک", currentBalance = 875_000L)
        )

        val staleCustomerEdit = db.customerDao().getCustomerByIdDirect(customerId)!!
            .copy(name = "طرف حساب ویرایش‌شده", currentBalance = 0L)
        val staleAccountEdit = repository.getAccountByIdDirect(accountId)!!
            .copy(title = "حساب ویرایش‌شده", currentBalance = 0L)

        repository.saveCustomer(staleCustomerEdit)
        repository.saveAccount(staleAccountEdit)

        assertEquals(125_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(875_000L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertEquals("طرف حساب ویرایش‌شده", db.customerDao().getCustomerByIdDirect(customerId)!!.name)
        assertEquals("حساب ویرایش‌شده", repository.getAccountByIdDirect(accountId)!!.title)
    }


    @Test
    fun test_account_and_settings_audit_events_are_atomic_and_not_duplicated_45(): Unit = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب تاریخچه", type = "بانک")
        )
        var logs = db.auditLogDao().getAllDirect()
        assertEquals("ثبت حساب باید دقیقاً یک سابقه بسازد", 1, logs.size)
        assertTrue(logs.any { it.action == "ایجاد حساب" && it.entityId == accountId })

        val saved = repository.getAccountByIdDirect(accountId)!!
        repository.saveAccount(saved.copy(title = "حساب ویرایش‌شده"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.action == "ویرایش حساب" && it.entityId == accountId })

        repository.setAccountActiveStatus(accountId, false)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(3, logs.size)
        assertTrue(logs.any { it.action == "غیرفعال‌سازی حساب" && it.entityId == accountId })

        repository.setAccountActiveStatus(accountId, false)
        assertEquals("تکرار وضعیت یکسان نباید سابقه تکراری بسازد", 3, db.auditLogDao().getAllDirect().size)

        repository.setAccountActiveStatus(accountId, true)
        assertEquals(4, db.auditLogDao().getAllDirect().size)
        repository.deleteAccount(repository.getAccountByIdDirect(accountId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(5, logs.size)
        assertTrue(logs.any { it.action == "حذف حساب" && it.entityId == accountId })

        repository.updateSettings(BusinessSettings())
        logs = db.auditLogDao().getAllDirect()
        assertEquals(6, logs.size)
        assertTrue(logs.any { it.action == "ویرایش تنظیمات" })
    }



    @Test
    fun test_customer_product_and_note_audit_events_are_atomic_and_not_duplicated_46(): Unit = runBlocking {
        var logs = db.auditLogDao().getAllDirect()
        assertTrue(logs.isEmpty())

        val customerId = repository.saveCustomer(Customer(name = "طرف حساب ممیزی"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(1, logs.size)
        assertTrue(logs.any { it.action == "ایجاد طرف حساب" && it.entityId == customerId })

        repository.saveCustomer(db.customerDao().getCustomerByIdDirect(customerId)!!.copy(name = "طرف حساب ویرایش‌شده"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.action == "ویرایش طرف حساب" && it.entityId == customerId })

        repository.deleteCustomer(db.customerDao().getCustomerByIdDirect(customerId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(3, logs.size)
        assertTrue(logs.any { it.action == "حذف طرف حساب" && it.entityId == customerId })
        assertNull(db.customerDao().getCustomerByIdDirect(customerId))

        val protectedCustomerId = repository.saveCustomer(Customer(name = "طرف حساب دارای مانده", currentBalance = 1L))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteCustomer(db.customerDao().getCustomerByIdDirect(protectedCustomerId)!!) }
        }
        assertEquals("حذف نامعتبر طرف حساب نباید سابقه حذف بسازد", 4, db.auditLogDao().getAllDirect().size)
        assertNotNull(db.customerDao().getCustomerByIdDirect(protectedCustomerId))

        val productId = repository.saveProduct(Product(name = "کالای ممیزی", currentStock = 0.0))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(5, logs.size)
        assertTrue(logs.any { it.action == "ایجاد کالا" && it.entityId == productId })

        repository.saveProduct(db.productDao().getProductByIdDirect(productId)!!.copy(name = "کالای ویرایش‌شده"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(6, logs.size)
        assertTrue(logs.any { it.action == "ویرایش کالا" && it.entityId == productId })

        repository.deleteProduct(db.productDao().getProductByIdDirect(productId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(7, logs.size)
        assertTrue(logs.any { it.action == "حذف کالا" && it.entityId == productId })
        assertNull(db.productDao().getProductByIdDirect(productId))

        val stockedProductId = repository.saveProduct(Product(name = "کالای دارای موجودی", currentStock = 2.0))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteProduct(db.productDao().getProductByIdDirect(stockedProductId)!!) }
        }
        assertEquals("حذف کالای دارای موجودی نباید سابقه حذف بسازد", 8, db.auditLogDao().getAllDirect().size)
        assertNotNull(db.productDao().getProductByIdDirect(stockedProductId))

        val noteId = repository.saveNote(
            Note(title = "یادداشت ممیزی", content = "متن", dateShamsi = "1405/10/20")
        )
        logs = db.auditLogDao().getAllDirect()
        assertEquals(9, logs.size)
        assertTrue(logs.any { it.action == "ایجاد یادداشت" && it.entityId == noteId })

        repository.saveNote(db.noteDao().getNoteByIdDirect(noteId)!!.copy(title = "یادداشت ویرایش‌شده"))
        logs = db.auditLogDao().getAllDirect()
        assertEquals(10, logs.size)
        assertTrue(logs.any { it.action == "ویرایش یادداشت" && it.entityId == noteId })

        repository.setNoteStatus(noteId, true)
        assertEquals(11, db.auditLogDao().getAllDirect().size)
        assertTrue(db.auditLogDao().getAllDirect().any { it.action == "تکمیل یادداشت" && it.entityId == noteId })
        repository.setNoteStatus(noteId, true)
        assertEquals("تکرار وضعیت یادداشت نباید سابقه تکراری بسازد", 11, db.auditLogDao().getAllDirect().size)

        repository.setNotePinned(noteId, true)
        assertEquals(12, db.auditLogDao().getAllDirect().size)
        repository.setNotePinned(noteId, true)
        assertEquals("تکرار وضعیت سنجاق نباید سابقه تکراری بسازد", 12, db.auditLogDao().getAllDirect().size)
        repository.setNotePinned(noteId, false)
        assertEquals(13, db.auditLogDao().getAllDirect().size)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveNote(Note(title = "یادداشت تاریخ نامعتبر", content = "", dateShamsi = "1405/10/31"))
            }
        }
        assertEquals("ذخیره نامعتبر یادداشت نباید سابقه ناقص بسازد", 13, db.auditLogDao().getAllDirect().size)

        repository.deleteNote(db.noteDao().getNoteByIdDirect(noteId)!!)
        logs = db.auditLogDao().getAllDirect()
        assertEquals(14, logs.size)
        assertTrue(logs.any { it.action == "حذف یادداشت" && it.entityId == noteId })
        assertNull(db.noteDao().getNoteByIdDirect(noteId))
        repository.deleteNote(Note(id = noteId, title = "حذف تکراری", content = "", dateShamsi = ""))
        assertEquals("حذف دوباره یادداشت حذف‌شده نباید سابقه بسازد", 14, db.auditLogDao().getAllDirect().size)
    }


    @Test
    fun test_restore_rejects_orphan_invoice_and_loan_children_before_writing_anything() = runBlocking {
        fun accountBackup(id: Long) = JSONArray().put(
            JSONObject()
                .put("id", id)
                .put("title", "حساب آزمایشی")
                .put("type", "بانک")
                .put("currentBalance", 50_000L)
        )

        val orphanInstallmentBackup = JSONObject()
            .put("accounts", accountBackup(901L))
            .put(
                "loan_installments",
                JSONArray().put(
                    JSONObject()
                        .put("id", 902L)
                        .put("loanId", 999L)
                        .put("dueDateShamsi", "1405/10/20")
                        .put("amount", 1_000L)
                )
            )
        assertFalse(BackupHelper.restoreBackupFromJson(orphanInstallmentBackup.toString(), repository))
        assertTrue(db.accountAndSettingsDao().getAllAccountsDirect().isEmpty())

        val orphanInvoiceItemBackup = JSONObject()
            .put("accounts", accountBackup(903L))
            .put(
                "invoice_items",
                JSONArray().put(
                    JSONObject()
                        .put("id", 904L)
                        .put("invoiceId", 999L)
                        .put("productId", 0L)
                        .put("productName", "کالای آزمایشی")
                        .put("quantity", 1.0)
                        .put("unitPrice", 1_000L)
                        .put("totalPrice", 1_000L)
                )
            )
        assertFalse(BackupHelper.restoreBackupFromJson(orphanInvoiceItemBackup.toString(), repository))
        assertTrue(db.accountAndSettingsDao().getAllAccountsDirect().isEmpty())

        val orphanPaymentBackup = JSONObject()
            .put("accounts", accountBackup(905L))
            .put(
                "payments",
                JSONArray().put(
                    JSONObject()
                        .put("id", 906L)
                        .put("invoiceId", 999L)
                        .put("invoiceNumber", "ORPHAN-PAYMENT")
                        .put("method", PaymentMethod.CASH)
                        .put("amount", 1_000L)
                )
            )
        assertFalse(BackupHelper.restoreBackupFromJson(orphanPaymentBackup.toString(), repository))
        assertTrue(db.accountAndSettingsDao().getAllAccountsDirect().isEmpty())
        // Cheque-book/account and cheque/cheque-book IDs are nullable historical links,
        // not Room foreign keys; legacy backups may retain them after related records are removed.
    }

 
    @Test
    fun test_cancelling_invoice_preserves_items_and_payment_history_and_is_idempotent() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "صندوق آزمون حفظ سابقه", type = "صندوق", currentBalance = 0L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون حفظ سابقه", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون ابطال", salePrice = 1_000L, currentStock = 5.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CANCEL-HISTORY-KEEP-01",
                type = "خرید",
                customerId = customerId,
                customerName = "تأمین‌کننده آزمون حفظ سابقه",
                dateShamsi = "1405/09/10",
                subtotal = 2_000L,
                finalTotal = 2_000L,
                paidAmount = 1_000L,
                remainingBalance = 1_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون ابطال",
                    quantity = 2.0,
                    unitPrice = 1_000L,
                    totalPrice = 2_000L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 1_000L,
                    bankAccountId = bankId,
                    bankAccountTitle = "صندوق آزمون حفظ سابقه"
                )
            )
        )

        assertEquals(7.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)

        val cancelled = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals("باطل شده", cancelled.status)
        assertEquals(1, db.invoiceDao().getItemsForInvoiceDirect(invoiceId).size)
        assertEquals(1, db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).size)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(0L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.cancelInvoice(cancelled)

        assertEquals(1, db.invoiceDao().getItemsForInvoiceDirect(invoiceId).size)
        assertEquals(1, db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).size)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(0L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(2, db.auditLogDao().getAllDirect().count { it.entityType == "فاکتور" && it.entityId == invoiceId })
    }

    @Test
    fun test_cancelling_draft_invoice_preserves_items_and_payment_history() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری پیش‌نویس", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای پیش‌نویس", currentStock = 3.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CANCEL-DRAFT-HISTORY-01",
                type = "خرید",
                customerId = customerId,
                customerName = "مشتری پیش‌نویس",
                dateShamsi = "1405/09/10",
                status = "پیش‌نویس"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای پیش‌نویس",
                    quantity = 1.0,
                    unitPrice = 500L,
                    totalPrice = 500L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100L
                )
            )
        )

        repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)

        assertEquals("باطل شده", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
        assertEquals(1, db.invoiceDao().getItemsForInvoiceDirect(invoiceId).size)
        assertEquals(1, db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).size)
        assertEquals(3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
    }


    @Test
    fun test_cancelling_invoice_voids_pending_cheque_without_orphaning_payment_history() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک ابطال", type = "تأمین‌کننده")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CANCEL-CHEQUE-HISTORY-01",
                type = "خرید",
                customerId = customerId,
                customerName = "تأمین‌کننده چک ابطال",
                dateShamsi = "1405/09/10",
                finalTotal = 500_000L,
                paidAmount = 500_000L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 500_000L,
                    trackingNumber = "CANCEL-CHEQUE-001",
                    notes = "سررسید: 1405/10/20"
                )
            )
        )
        val paymentBefore = db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).single()
        val chequeBefore = db.chequeDao().getChequesForInvoiceDirect("CANCEL-CHEQUE-HISTORY-01").single()
        assertEquals(chequeBefore.id, paymentBefore.chequeId)
        assertEquals(ChequeStatus.PENDING, chequeBefore.status)

        repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)

        val retainedPayment = db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).single()
        val retainedCheque = db.chequeDao().getChequeByIdDirect(chequeBefore.id)!!
        assertEquals(chequeBefore.id, retainedPayment.chequeId)
        assertEquals(ChequeStatus.VOIDED, retainedCheque.status)
        assertTrue(retainedCheque.notes.contains("ابطال فاکتور"))
        assertEquals("باطل شده", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
    }


    @Test
    fun test_bank_account_cannot_be_deleted_while_a_cheque_book_references_it() = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب متصل به دسته‌چک", type = "بانک", currentBalance = 0L)
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = accountId,
                bankTitle = "بانک آزمایشی",
                seriesNumber = "LINKED-ACCOUNT-BOOK-01",
                startNumber = 7001L,
                endNumber = 7010L,
                totalLeaves = 10
            )
        )

        val account = repository.getAccountByIdDirect(accountId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteAccount(account) }
        }
        assertNotNull(repository.getAccountByIdDirect(accountId))
        assertEquals(accountId, repository.getChequeBookById(bookId)!!.bankAccountId)

        repository.deleteChequeBook(repository.getChequeBookById(bookId)!!)
        repository.deleteAccount(repository.getAccountByIdDirect(accountId)!!)
        assertNull(repository.getAccountByIdDirect(accountId))
    }


    @Test
    fun test_cheque_book_rejects_missing_account_and_prevents_relinking_after_cheques_exist() = runBlocking {
        val missingAccountBook = ChequeBook(
            bankAccountId = 999_999L,
            bankTitle = "بانک ناموجود",
            seriesNumber = "MISSING-ACCOUNT-BOOK",
            startNumber = 8001L,
            endNumber = 8010L,
            totalLeaves = 10
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveChequeBook(missingAccountBook) }
        }

        val firstAccountId = repository.saveAccount(
            BankAccount(title = "حساب اول دسته‌چک", type = "بانک")
        )
        val secondAccountId = repository.saveAccount(
            BankAccount(title = "حساب دوم دسته‌چک", type = "بانک")
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = firstAccountId,
                bankTitle = "بانک اول",
                seriesNumber = "ACCOUNT-LINK-LOCK-01",
                startNumber = 8101L,
                endNumber = 8110L,
                totalLeaves = 10
            )
        )
        repository.saveCheque(
            Cheque(
                chequeNumber = "8101",
                amount = 10_000L,
                bankName = "بانک اول",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.PAYABLE,
                chequeBookId = bookId
            )
        )

        val book = repository.getChequeBookById(bookId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveChequeBook(book.copy(bankAccountId = secondAccountId))
            }
        }
        assertEquals(firstAccountId, repository.getChequeBookById(bookId)!!.bankAccountId)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveChequeBook(book.copy(seriesNumber = "CHANGED-SERIES"))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveChequeBook(book.copy(endNumber = 8120L, totalLeaves = 20))
            }
        }
        val unchangedBook = repository.getChequeBookById(bookId)!!
        assertEquals("ACCOUNT-LINK-LOCK-01", unchangedBook.seriesNumber)
        assertEquals(8101L, unchangedBook.startNumber)
        assertEquals(8110L, unchangedBook.endNumber)
        assertEquals(10, unchangedBook.totalLeaves)
        assertEquals(1, unchangedBook.usedLeaves)
    }


    @Test
    fun test_legacy_invoice_payment_without_cheque_id_cannot_orphan_transferred_cheque_history() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک قدیمی", type = "تأمین‌کننده")
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "LEGACY-RCV-CHEQUE-01",
                amount = 315_000L,
                bankName = "بانک صادرکننده",
                drawerName = "مشتری واگذارکننده",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-RCV-PAYMENT-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده چک قدیمی",
                dateShamsi = "1405/09/04",
                finalTotal = 315_000L,
                paidAmount = 315_000L,
                remainingBalance = 0L,
                paymentMethod = "ترکیبی_همزمان",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.RECEIVED_CHEQUE,
                    amount = 315_000L,
                    chequeId = chequeId,
                    trackingNumber = "LEGACY-RCV-CHEQUE-01"
                )
            )
        )

        val savedPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val legacyPayment = savedPayment.copy(chequeId = null)
        db.invoiceDao().updatePayment(legacyPayment)

        assertEquals(
            ChequeStatus.TRANSFERRED,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteInvoicePayment(legacyPayment) }
        }

        assertEquals(chequeId, db.chequeDao().getChequeByIdDirect(chequeId)!!.id)
        assertEquals(
            savedPayment.id,
            repository.getPaymentsForInvoiceDirect(invoiceId).single().id
        )
        assertEquals(315_000L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
    }


    @Test
    fun test_ambiguous_legacy_cheque_match_blocks_invoice_payment_deletion() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری چک‌های مشابه", type = "مشتری")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "AMBIGUOUS-LEGACY-CHEQUE-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری چک‌های مشابه",
                dateShamsi = "1405/09/05",
                finalTotal = 200_000L,
                paidAmount = 200_000L,
                remainingBalance = 0L,
                paymentMethod = "ترکیبی_همزمان",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(method = PaymentMethod.CHEQUE, amount = 100_000L),
                InvoicePayment(method = PaymentMethod.CHEQUE, amount = 100_000L)
            )
        )

        val payments = repository.getPaymentsForInvoiceDirect(invoiceId)
        assertEquals(2, payments.size)
        val legacyPayment = payments.first().copy(chequeId = null, trackingNumber = "")
        db.invoiceDao().updatePayment(legacyPayment)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteInvoicePayment(legacyPayment) }
        }

        assertEquals(2, repository.getPaymentsForInvoiceDirect(invoiceId).size)
        assertEquals(
            2,
            db.chequeDao().getChequesForInvoiceDirect("AMBIGUOUS-LEGACY-CHEQUE-01").size
        )
    }



    @Test
    fun test_deleting_pending_invoice_cheque_reverses_customer_settlement_and_keeps_ledger_consistent() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری حذف چک فاکتور", type = "مشتری")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "DELETE-PENDING-INVOICE-CHEQUE-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری حذف چک فاکتور",
                dateShamsi = "1405/09/08",
                finalTotal = 250_000L,
                paidAmount = 250_000L,
                remainingBalance = 0L,
                paymentMethod = "چک",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 250_000L,
                    trackingNumber = "DELETE-PENDING-CHEQUE-01",
                    notes = "سررسید: 1405/10/20"
                )
            )
        )

        val paymentBefore = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val chequeBefore = db.chequeDao()
            .getChequeByIdDirect(paymentBefore.chequeId!!)!!
        val balanceBefore = db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        val transactionsBefore = db.transactionDao()
            .getTransactionsForInvoiceDirect("DELETE-PENDING-INVOICE-CHEQUE-01")

        assertEquals(ChequeStatus.PENDING, chequeBefore.status)
        assertEquals(250_000L, paymentBefore.amount)

        repository.deleteCheque(chequeBefore)

        val updatedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertNull(db.chequeDao().getChequeByIdDirect(chequeBefore.id))
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
        assertEquals(0L, updatedInvoice.paidAmount)
        assertEquals(250_000L, updatedInvoice.remainingBalance)
        assertEquals(
            balanceBefore + 250_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
        assertEquals(
            transactionsBefore.map { it.id },
            db.transactionDao().getTransactionsForInvoiceDirect("DELETE-PENDING-INVOICE-CHEQUE-01").map { it.id }
        )
        assertTrue(
            db.auditLogDao().getAllDirect().any {
                it.action == "حذف پرداخت فاکتور" && it.entityType == "پرداخت فاکتور"
            }
        )
        assertTrue(
            db.auditLogDao().getAllDirect().any {
                it.action == "حذف چک" && it.entityId == chequeBefore.id
            }
        )
    }



    @Test
    fun test_deleting_pending_payable_cheque_from_purchase_invoice_restores_supplier_balance_and_cheque_book_leaf() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب دسته‌چک خرید", type = "بانک", currentBalance = 900_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده حذف چک", type = "تأمین‌کننده")
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId,
                bankTitle = "بانک آزمایش",
                seriesNumber = "DELETE-PAYABLE-BOOK-01",
                startNumber = 9101L,
                endNumber = 9110L,
                totalLeaves = 10
            )
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "DELETE-PAYABLE-INVOICE-CHEQUE-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده حذف چک",
                dateShamsi = "1405/09/09",
                finalTotal = 300_000L,
                paidAmount = 100_000L,
                remainingBalance = 200_000L,
                paymentMethod = "چک",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100_000L,
                    trackingNumber = "9101",
                    notes = "سررسید: 1405/10/20 | دسته‌چک: $bookId",
                    bankAccountId = bankId
                )
            )
        )

        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val cheque = db.chequeDao().getChequeByIdDirect(payment.chequeId!!)!!
        assertEquals(ChequeType.PAYABLE, cheque.type)
        assertEquals(ChequeStatus.PENDING, cheque.status)
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertEquals(900_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-200_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)

        repository.deleteCheque(cheque)

        val updatedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertNull(db.chequeDao().getChequeByIdDirect(cheque.id))
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
        assertEquals(0L, updatedInvoice.paidAmount)
        assertEquals(300_000L, updatedInvoice.remainingBalance)
        assertEquals(
            -300_000L,
            db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance
        )
        assertEquals(900_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(0, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertTrue(
            db.transactionDao().getTransactionsForInvoiceDirect("DELETE-PAYABLE-INVOICE-CHEQUE-01").isEmpty()
        )
    }


    @Test
    fun test_editing_purchase_invoice_replaces_pending_payable_cheque_without_double_counting_cheque_book_leaf() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب ویرایش دسته‌چک", type = "بانک", currentBalance = 750_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده ویرایش چک", type = "تأمین‌کننده")
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId,
                bankTitle = "بانک آزمایش",
                seriesNumber = "EDIT-PAYABLE-BOOK-01",
                startNumber = 9201L,
                endNumber = 9210L,
                totalLeaves = 10
            )
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "EDIT-PAYABLE-INVOICE-CHEQUE-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده ویرایش چک",
                dateShamsi = "1405/09/10",
                finalTotal = 300_000L,
                paidAmount = 100_000L,
                remainingBalance = 200_000L,
                paymentMethod = "چک",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100_000L,
                    trackingNumber = "9201",
                    notes = "سررسید: 1405/10/20 | دسته‌چک: $bookId",
                    bankAccountId = bankId
                )
            )
        )

        val originalPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val originalCheque = db.chequeDao().getChequeByIdDirect(originalPayment.chequeId!!)!!
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)

        val originalInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        repository.saveInvoiceWithItems(
            originalInvoice.copy(
                finalTotal = 350_000L,
                remainingBalance = 250_000L
            ),
            emptyList(),
            repository.getPaymentsForInvoiceDirect(invoiceId)
        )

        val editedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val editedPayments = repository.getPaymentsForInvoiceDirect(invoiceId)
        val editedCheques = db.chequeDao()
            .getChequesForInvoiceDirect("EDIT-PAYABLE-INVOICE-CHEQUE-01")

        assertEquals(350_000L, editedInvoice.finalTotal)
        assertEquals(100_000L, editedInvoice.paidAmount)
        assertEquals(250_000L, editedInvoice.remainingBalance)
        assertEquals(1, editedPayments.size)
        assertEquals(1, editedCheques.size)
        assertTrue(editedCheques.single().id != originalCheque.id)
        assertEquals(ChequeType.PAYABLE, editedCheques.single().type)
        assertEquals(ChequeStatus.PENDING, editedCheques.single().status)
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertEquals(750_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-250_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertTrue(
            db.transactionDao()
                .getTransactionsForInvoiceDirect("EDIT-PAYABLE-INVOICE-CHEQUE-01").isEmpty()
        )
    }


    @Test
    fun test_restore_preserves_legacy_invoice_and_stock_snapshots_with_deleted_parent_records() = runBlocking {
        val legacyInvoice = JSONObject()
            .put("id", 9401L)
            .put("invoiceNumber", "LEGACY-DELETED-PARENTS-9401")
            .put("type", "فروش")
            .put("customerId", 9991L)
            .put("customerName", "طرف حساب حذف‌شده")
            .put("bankAccountId", 9992L)
            .put("finalTotal", 1_000L)
            .put("paidAmount", 0L)
            .put("remainingBalance", 1_000L)
            .put("status", "قطعی")

        // Older versions permitted deleting a product/customer/account while keeping
        // historical invoice and stock rows. These snapshot references must remain restorable.
        val legacyBackup = JSONObject()
            .put("invoices", JSONArray().put(legacyInvoice))
            .put(
                "invoice_items",
                JSONArray().put(
                    JSONObject().put("id", 9402L).put("invoiceId", 9401L)
                        .put("productId", 9993L).put("productName", "کالای حذف‌شده")
                        .put("quantity", 2.0).put("unitPrice", 500L).put("totalPrice", 1_000L)
                )
            )
            .put(
                "stock_movements",
                JSONArray().put(
                    JSONObject().put("id", 9403L).put("productId", 9994L)
                        .put("productName", "کالای قدیمی حذف‌شده").put("type", "خروج_فروش")
                        .put("quantity", -1.0).put("previousStock", 2.0).put("newStock", 1.0)
                )
            )

        assertTrue(BackupHelper.restoreBackupFromJson(legacyBackup.toString(), repository))
        val restoredInvoice = db.invoiceDao().getInvoiceByIdDirect(9401L)!!
        assertEquals(9991L, restoredInvoice.customerId)
        assertEquals(9992L, restoredInvoice.bankAccountId!!)
        val restoredItem = db.invoiceDao().getAllInvoiceItemsDirect().single()
        assertEquals(9993L, restoredItem.productId)
        assertEquals("کالای حذف‌شده", restoredItem.productName)
        val restoredMovement = db.stockDao().getAllMovementsDirect().single()
        assertEquals(9994L, restoredMovement.productId)
        assertEquals("کالای قدیمی حذف‌شده", restoredMovement.productName)
    }


    @Test
    fun test_restore_preserves_legacy_cheque_and_transaction_links_to_deleted_records() = runBlocking {
        val legacyBackup = JSONObject()
            .put(
                "cheques",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9501L)
                        .put("chequeNumber", "LEGACY-CHEQUE-9501")
                        .put("amount", 250_000L)
                        .put("bankName", "بانک قدیمی")
                        .put("dueDateShamsi", "1405/12/01")
                        .put("status", ChequeStatus.PENDING)
                        .put("type", ChequeType.RECEIVABLE)
                        .put("customerId", 9591L)
                        .put("customerName", "مشتری حذف‌شده")
                        .put("invoiceId", 9592L)
                        .put("invoiceNumber", "OLD-INVOICE-9592")
                        .put("depositedBankAccountId", 9593L)
                        .put("chequeBookId", 9594L)
                )
            )
            .put(
                "transactions",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9505L)
                        .put("type", "دریافت_از_مشتری")
                        .put("amount", 250_000L)
                        .put("customerId", 9591L)
                        .put("customerName", "مشتری حذف‌شده")
                        .put("bankAccountId", 9593L)
                        .put("bankAccountName", "حساب حذف‌شده")
                        .put("toBankAccountId", 9596L)
                        .put("invoicePaymentId", 9597L)
                        .put("description", "سابقه مالی قدیمی")
                )
            )

        assertTrue(BackupHelper.restoreBackupFromJson(legacyBackup.toString(), repository))

        val restoredCheque = db.chequeDao().getAllChequesDirect().single()
        assertEquals(9591L, restoredCheque.customerId)
        assertEquals(9592L, restoredCheque.invoiceId)
        assertEquals(9593L, restoredCheque.depositedBankAccountId)
        assertEquals(9594L, restoredCheque.chequeBookId)
        assertEquals("مشتری حذف‌شده", restoredCheque.customerName)

        val restoredTransaction = db.transactionDao().getAllTransactionsDirect().single()
        assertEquals(9591L, restoredTransaction.customerId)
        assertEquals(9593L, restoredTransaction.bankAccountId)
        assertEquals(9596L, restoredTransaction.toBankAccountId)
        assertEquals(9597L, restoredTransaction.invoicePaymentId)
        assertEquals("حساب حذف‌شده", restoredTransaction.bankAccountName)
    }


    @Test
    fun test_sales_return_uses_original_historical_cost_and_rejects_excess_quantity() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون برگشت تاریخی", purchasePrice = 70L, salePrice = 100L, currentStock = 5.0)
        )
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-SOURCE-HISTORICAL-01",
                type = "فروش",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت تاریخی",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 70L
                )
            )
        )
        val sourceItem = db.invoiceDao().getItemsForInvoiceDirect(sourceInvoiceId).single()
        val productAfterSale = db.productDao().getProductByIdDirect(productId)!!
        repository.saveProduct(productAfterSale.copy(purchasePrice = 120L))

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-HISTORICAL-01",
                type = "برگشت_فروش",
                subtotal = 50L,
                finalTotal = 50L,
                status = "قطعی",
                sourceInvoiceId = sourceInvoiceId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت تاریخی",
                    quantity = 0.5,
                    unitPrice = 100L,
                    totalPrice = 50L,
                    purchaseUnitCost = 120L,
                    sourceInvoiceItemId = sourceItem.id
                )
            )
        )
        val returnedItem = db.invoiceDao().getItemsForInvoiceDirect(returnId).single()
        assertEquals(70L, returnedItem.purchaseUnitCost)
        assertEquals(sourceItem.id, returnedItem.sourceInvoiceItemId)
        assertEquals(
            15L,
            calculateGrossProfit(
                db.invoiceDao().getAllInvoicesDirect(),
                db.invoiceDao().getAllInvoiceItemsDirect()
            ).knownAmount
        )

        val sourceInvoice = db.invoiceDao().getInvoiceByIdDirect(sourceInvoiceId)!!
        var sourceEditRejected = false
        try {
            repository.saveInvoiceWithItems(
                sourceInvoice,
                db.invoiceDao().getItemsForInvoiceDirect(sourceInvoiceId)
            )
        } catch (_: IllegalArgumentException) {
            sourceEditRejected = true
        }
        assertTrue(sourceEditRejected)
        var sourceCancelRejected = false
        try {
            repository.cancelInvoice(sourceInvoice)
        } catch (_: IllegalArgumentException) {
            sourceCancelRejected = true
        }
        assertTrue(sourceCancelRejected)
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(sourceInvoiceId)!!.status)

        val stockAfterValidReturn = db.productDao().getProductByIdDirect(productId)!!.currentStock
        val invoiceCountAfterValidReturn = db.invoiceDao().getAllInvoicesDirect().size
        var rejected = false
        try {
            repository.saveInvoiceWithItems(
                Invoice(
                    invoiceNumber = "RETURN-OVER-QUANTITY-01",
                    type = "برگشت_فروش",
                    subtotal = 60L,
                    finalTotal = 60L,
                    status = "قطعی",
                    sourceInvoiceId = sourceInvoiceId
                ),
                listOf(
                    InvoiceItem(
                        productId = productId,
                        productName = "کالای آزمون برگشت تاریخی",
                        quantity = 0.6,
                        unitPrice = 100L,
                        totalPrice = 60L,
                        sourceInvoiceItemId = sourceItem.id
                    )
                )
            )
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
        assertEquals(stockAfterValidReturn, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(invoiceCountAfterValidReturn, db.invoiceDao().getAllInvoicesDirect().size)
    }

    @Test
    fun test_migration_11_12_adds_nullable_original_invoice_reference_columns() {
        val dbName = "migration_11_12_sales_return_links_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(11) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `invoices` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                        db.execSQL("CREATE TABLE `invoice_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_11_12.migrate(sqliteDb)
            val expected = mapOf(
                "invoices" to "sourceInvoiceId",
                "invoice_items" to "sourceInvoiceItemId"
            )
            expected.forEach { (table, column) ->
                sqliteDb.query("PRAGMA table_info(" + table + ")").use { cursor ->
                    var foundNullable = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(cursor.getColumnIndex("name")) == column) {
                            foundNullable = cursor.getInt(cursor.getColumnIndex("notnull")) == 0
                        }
                    }
                    assertTrue(foundNullable)
                }
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun test_gross_profit_uses_each_item_purchase_cost_and_reverses_sales_returns() {
        val products = listOf(
            Product(id = 1L, name = "کالای با حاشیه ۱۰ درصد", purchasePrice = 90L, salePrice = 100L),
            Product(id = 2L, name = "کالای با افزایش قیمت ۱۰۰ درصد", purchasePrice = 50L, salePrice = 100L)
        )
        val invoices = listOf(
            Invoice(id = 1L, invoiceNumber = "PROFIT-10", type = "فروش", finalTotal = 100L, status = "قطعی"),
            Invoice(id = 2L, invoiceNumber = "PROFIT-100", type = "فروش", finalTotal = 100L, status = "قطعی"),
            Invoice(id = 3L, invoiceNumber = "PROFIT-RETURN", type = "برگشت_فروش", finalTotal = 20L, status = "قطعی"),
            Invoice(id = 4L, invoiceNumber = "PROFIT-LEGACY", type = "فروش", finalTotal = 100L, status = "قطعی"),
            Invoice(
                id = 5L,
                invoiceNumber = "PROFIT-TAX-DISCOUNT",
                type = "فروش",
                subtotal = 100L,
                discountAmount = 10L,
                taxAmount = 9L,
                finalTotal = 99L,
                status = "قطعی"
            )
        )
        val items = listOf(
            InvoiceItem(invoiceId = 1L, productId = 1L, quantity = 1.0, unitPrice = 100L, purchaseUnitCost = 90L, totalPrice = 100L),
            InvoiceItem(invoiceId = 2L, productId = 2L, quantity = 1.0, unitPrice = 100L, purchaseUnitCost = 50L, totalPrice = 100L),
            InvoiceItem(invoiceId = 3L, productId = 1L, quantity = 1.0, unitPrice = 20L, purchaseUnitCost = 10L, totalPrice = 20L),
            // Legacy invoice line without a historical cost must remain unknown.
            InvoiceItem(invoiceId = 4L, productId = 1L, quantity = 1.0, unitPrice = 100L, totalPrice = 100L),
            InvoiceItem(invoiceId = 5L, productId = 2L, quantity = 1.0, unitPrice = 100L, purchaseUnitCost = 50L, totalPrice = 100L)
        )

        // Exact recognized COGS snapshots take precedence over a unit-cost estimate.
        val snapshotProfit = calculateGrossProfit(
            listOf(
                Invoice(id = 6L, invoiceNumber = "PROFIT-SNAPSHOT", type = "فروش", finalTotal = 100L, status = "قطعی"),
                Invoice(id = 7L, invoiceNumber = "PROFIT-SNAPSHOT-RETURN", type = "برگشت_فروش", finalTotal = 20L, status = "قطعی")
            ),
            listOf(
                InvoiceItem(
                    invoiceId = 6L, productId = 1L, quantity = 2.0, unitPrice = 50L,
                    purchaseUnitCost = 30L, recognizedCost = 47L, recognizedCostKnown = true,
                    totalPrice = 100L
                ),
                InvoiceItem(
                    invoiceId = 7L, productId = 1L, quantity = 1.0, unitPrice = 20L,
                    purchaseUnitCost = 30L, recognizedCost = 23L, recognizedCostKnown = true,
                    totalPrice = 20L
                )
            )
        )
        assertEquals(56L, snapshotProfit.knownAmount)
        assertTrue(snapshotProfit.isComplete)
        assertEquals(0, snapshotProfit.unknownCostLineCount)

        // Exact Long snapshots above 2^53 must not lose units through Double conversion.
        val largeSnapshotProfit = calculateGrossProfit(
            listOf(
                Invoice(
                    id = 8L,
                    invoiceNumber = "PROFIT-LARGE-EXACT-SNAPSHOT",
                    type = "فروش",
                    finalTotal = 0L,
                    status = "قطعی"
                )
            ),
            listOf(
                InvoiceItem(
                    invoiceId = 8L, productId = 1L, quantity = 1.0, unitPrice = 0L,
                    recognizedCost = 9_007_199_254_740_993L, recognizedCostKnown = true,
                    totalPrice = 0L
                ),
                InvoiceItem(
                    invoiceId = 8L, productId = 1L, quantity = 1.0, unitPrice = 0L,
                    recognizedCost = 7L, recognizedCostKnown = true,
                    totalPrice = 0L
                )
            )
        )
        assertEquals(-9_007_199_254_741_000L, largeSnapshotProfit.knownAmount)
        assertTrue(largeSnapshotProfit.isComplete)
        assertEquals(0, largeSnapshotProfit.unknownCostLineCount)

        // Per-invoice detail preserves sales-return sign and never publishes a partial margin.
        val invoiceDetails = calculateInvoiceGrossProfits(invoices, items).associateBy { it.invoiceNumber }
        assertEquals(10L, invoiceDetails["PROFIT-10"]!!.grossProfit)
        assertEquals(50L, invoiceDetails["PROFIT-100"]!!.grossProfit)
        assertEquals(-10L, invoiceDetails["PROFIT-RETURN"]!!.grossProfit)
        assertEquals(40L, invoiceDetails["PROFIT-TAX-DISCOUNT"]!!.grossProfit)
        assertNull(invoiceDetails["PROFIT-LEGACY"]!!.grossProfit)
        assertNull(invoiceDetails["PROFIT-LEGACY"]!!.costOfGoodsSold)
        assertEquals(-20L, invoiceDetails["PROFIT-RETURN"]!!.netRevenue)
        assertEquals(-10L, invoiceDetails["PROFIT-RETURN"]!!.costOfGoodsSold)

        // Known historical costs contribute 10 + 50 - 10 + 40 = 90.
        // The legacy line has no historical cost, so the result must be explicitly incomplete.
        val profit = calculateGrossProfit(invoices, items)
        assertEquals(90L, profit.knownAmount)
        assertFalse(profit.isComplete)
        assertEquals(1, profit.unknownCostLineCount)
        assertEquals(370L, calculateNetSalesAndPurchases(invoices, items).first)
    }

    @Test
    fun test_migration_10_11_adds_nullable_purchase_cost_without_losing_invoice_items() {
        val dbName = "migration_10_11_purchase_cost_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(10) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `invoice_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                        db.execSQL("INSERT INTO `invoice_items` (`id`) VALUES (7)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_10_11.migrate(sqliteDb)
            sqliteDb.query("PRAGMA table_info(`invoice_items`)").use { cursor ->
                var found = false
                var nullable = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("name")) == "purchaseUnitCost") {
                        found = true
                        nullable = cursor.getInt(cursor.getColumnIndex("notnull")) == 0
                    }
                }
                assertTrue(found)
                assertTrue(nullable)
            }
            sqliteDb.query("SELECT id, purchaseUnitCost FROM `invoice_items` WHERE id = 7").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(7L, cursor.getLong(0))
                assertTrue(cursor.isNull(1))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun test_cross_device_restore_remaps_sales_return_invoice_and_source_item_ids() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون نگاشت بین دستگاهی", purchasePrice = 40L, salePrice = 100L)
        )

        // The target device already has the source sale under a different local ID
        // and its matching line under a different local item ID.
        val targetSaleId = 200L
        val targetSaleItemId = 300L
        db.invoiceDao().insertInvoice(
            Invoice(
                id = targetSaleId,
                invoiceNumber = "CROSS-DEVICE-SOURCE-SALE-01",
                type = "فروش",
                dateShamsi = "1405/09/08",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            )
        )
        db.invoiceDao().insertInvoiceItems(
            listOf(
                InvoiceItem(
                    id = targetSaleItemId,
                    invoiceId = targetSaleId,
                    productId = productId,
                    productName = "کالای آزمون نگاشت بین دستگاهی",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 40L
                )
            )
        )

        // The source backup's costing event points to source invoice/item IDs.
        // On this device those records have different local IDs, so the restored
        // ledger must follow the same mapping as the sales-return foreign keys.
        val sourceCostingEvents = listOf(
            MovingAverageCosting.Event(
                sourceKey = "opening:cross-device-costing",
                occurredAt = 100L,
                sequence = 0L,
                kind = MovingAverageCosting.EventKind.OPENING,
                quantity = 1.0,
                unitCost = 40L
            ),
            MovingAverageCosting.Event(
                sourceKey = "invoice:100:line:110",
                occurredAt = 200L,
                sequence = 0L,
                kind = MovingAverageCosting.EventKind.ISSUE,
                quantity = 1.0
            )
        )
        val appliedCostingEvents = MovingAverageCosting.replay(sourceCostingEvents)
        val sourceCostingMovements = appliedCostingEvents.mapIndexed { index, applied ->
            InventoryCostMapper.toMovement(
                productId = productId,
                applied = applied,
                sourceId = if (index == 1) 100L else 0L,
                sourceLineId = if (index == 1) 110L else 0L
            )
        }
        val sourceCostingBalance = InventoryCostMapper.toBalance(
            productId,
            appliedCostingEvents.last().state,
            updatedAt = 300L
        )

        // Backup IDs belong to the source device. The return must be attached to
        // the target's matched sale and matched sale line, not to source IDs.
        val crossDeviceBackup = JSONObject()
            .put(
                "invoices",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 100L)
                            .put("invoiceNumber", "CROSS-DEVICE-SOURCE-SALE-01")
                            .put("type", "فروش")
                            .put("dateShamsi", "1405/09/08")
                            .put("subtotal", 100L)
                            .put("finalTotal", 100L)
                            .put("status", "قطعی")
                    )
                    .put(
                        JSONObject()
                            .put("id", 101L)
                            .put("invoiceNumber", "CROSS-DEVICE-SALES-RETURN-01")
                            .put("type", "برگشت_فروش")
                            .put("dateShamsi", "1405/09/09")
                            .put("subtotal", 25L)
                            .put("finalTotal", 25L)
                            .put("status", "قطعی")
                            .put("sourceInvoiceId", 100L)
                    )
            )
            .put(
                "invoice_items",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 110L)
                            .put("invoiceId", 100L)
                            .put("productId", productId)
                            .put("productName", "کالای آزمون نگاشت بین دستگاهی")
                            .put("unit", "عدد")
                            .put("quantity", 1.0)
                            .put("unitPrice", 100L)
                            .put("purchaseUnitCost", 40L)
                            .put("discount", 0L)
                            .put("totalPrice", 100L)
                    )
                    .put(
                        JSONObject()
                            .put("id", 111L)
                            .put("invoiceId", 101L)
                            .put("productId", productId)
                            .put("productName", "کالای آزمون نگاشت بین دستگاهی")
                            .put("unit", "عدد")
                            .put("quantity", 0.25)
                            .put("unitPrice", 100L)
                            .put("purchaseUnitCost", 40L)
                            .put("sourceInvoiceItemId", 110L)
                            .put("discount", 0L)
                            .put("totalPrice", 25L)
                    )
            )

        // Include the source ledger in the backup itself. The target database must
        // not be pre-seeded with source-device ledger rows; restore must remap them.
        crossDeviceBackup.put(
            "inventory_cost_balances",
            JSONArray().put(JSONObject().apply {
                put("productId", sourceCostingBalance.productId)
                put("quantity", sourceCostingBalance.quantity)
                put("inventoryValue", sourceCostingBalance.inventoryValue)
                put("averageUnitCost", sourceCostingBalance.averageUnitCost)
                put("lastKnownUnitCost", sourceCostingBalance.lastKnownUnitCost)
                put("hasKnownUnitCost", sourceCostingBalance.hasKnownUnitCost)
                put("updatedAt", sourceCostingBalance.updatedAt)
                put("knownQuantity", sourceCostingBalance.knownQuantity)
                put("unknownQuantity", sourceCostingBalance.unknownQuantity)
                put("shortageQuantity", sourceCostingBalance.shortageQuantity)
                put("knownInventoryValue", sourceCostingBalance.knownInventoryValue)
                put("shortageProvisionalValue", sourceCostingBalance.shortageProvisionalValue)
            })
        )
        crossDeviceBackup.put(
            "inventory_cost_movements",
            JSONArray().apply {
                sourceCostingMovements.forEach { movement ->
                    put(JSONObject().apply {
                        put("productId", movement.productId)
                        put("sourceKey", movement.sourceKey)
                        put("sourceType", movement.sourceType)
                        put("sourceId", movement.sourceId)
                        put("sourceLineId", movement.sourceLineId)
                        put("occurredAt", movement.occurredAt)
                        put("sequence", movement.sequence)
                        put("quantityDelta", movement.quantityDelta)
                        put("unitCost", movement.unitCost)
                        movement.totalCost?.let { put("totalCost", it) }
                        put("recognizedCost", movement.recognizedCost)
                        put("costVariance", movement.costVariance)
                        put("unitCostKnown", movement.unitCostKnown)
                        put("recognizedCostKnown", movement.recognizedCostKnown)
                        put("costVarianceKnown", movement.costVarianceKnown)
                        put("resultingQuantity", movement.resultingQuantity)
                        put("resultingInventoryValue", movement.resultingInventoryValue)
                        put("averageUnitCost", movement.averageUnitCost)
                        put("lastKnownUnitCost", movement.lastKnownUnitCost)
                        put("resultingKnownQuantity", movement.resultingKnownQuantity)
                        put("resultingUnknownQuantity", movement.resultingUnknownQuantity)
                        put("resultingShortageQuantity", movement.resultingShortageQuantity)
                        put("resultingKnownInventoryValue", movement.resultingKnownInventoryValue)
                        put("resultingShortageProvisionalValue", movement.resultingShortageProvisionalValue)
                        put("resultingHasKnownUnitCost", movement.resultingHasKnownUnitCost)
                    })
                }
            }
        )

        assertTrue(BackupHelper.restoreBackupFromJson(crossDeviceBackup.toString(), repository))

        val restoredSale = db.invoiceDao().getInvoiceByNumberDirect("CROSS-DEVICE-SOURCE-SALE-01")!!
        val restoredReturn = db.invoiceDao().getInvoiceByNumberDirect("CROSS-DEVICE-SALES-RETURN-01")!!
        val restoredReturnItem = db.invoiceDao()
            .getItemsForInvoiceDirect(restoredReturn.id)
            .single()

        assertEquals(targetSaleId, restoredSale.id)
        assertEquals(targetSaleId, restoredReturn.sourceInvoiceId)
        assertEquals(targetSaleItemId, restoredReturnItem.sourceInvoiceItemId)

        val restoredCostingMovements = db.inventoryCostDao().getMovementsForProduct(productId)
        val restoredInvoiceCostMovement = restoredCostingMovements.single {
            it.sourceType == MovingAverageCosting.EventKind.ISSUE.name
        }
        assertEquals("invoice:$targetSaleId:line:$targetSaleItemId", restoredInvoiceCostMovement.sourceKey)
        assertEquals(targetSaleId, restoredInvoiceCostMovement.sourceId)
        assertEquals(targetSaleItemId, restoredInvoiceCostMovement.sourceLineId)
        assertEquals(
            sourceCostingMovements.map { it.copy(id = 0L, sourceKey = if (it.sourceType == MovingAverageCosting.EventKind.ISSUE.name) "invoice:$targetSaleId:line:$targetSaleItemId" else it.sourceKey, sourceId = if (it.sourceType == MovingAverageCosting.EventKind.ISSUE.name) targetSaleId else it.sourceId, sourceLineId = if (it.sourceType == MovingAverageCosting.EventKind.ISSUE.name) targetSaleItemId else it.sourceLineId) }.toSet(),
            restoredCostingMovements.map { it.copy(id = 0L) }.toSet()
        )
        assertEquals(
            InventoryCostMapper.toBalance(productId, appliedCostingEvents.last().state, updatedAt = 300L),
            db.inventoryCostDao().getBalance(productId)
        )
    }

    @Test
    fun test_cross_device_restore_remaps_purchase_return_supplier_invoice_and_source_item_ids() = runBlocking {
        val createdAt = 1_735_689_612_345L
        val localSupplierId = repository.saveCustomer(
            Customer(
                name = "تأمین‌کننده مقصد",
                phone = "09127778899",
                code = "SUPPLIER-CROSS-DEVICE-RETURN-01",
                type = "تأمین‌کننده",
                currentBalance = -8_000L,
                createdAt = createdAt
            )
        )
        val productId = repository.saveProduct(
            Product(name = "کالای برگشت خرید بین دستگاهی", purchasePrice = 500L, currentStock = 2.0)
        )

        // The destination already owns the source purchase, but both its invoice
        // and item IDs differ from the IDs stored in the source-device backup.
        val targetPurchaseId = 420L
        val targetPurchaseItemId = 640L
        db.invoiceDao().insertInvoice(
            Invoice(
                id = targetPurchaseId,
                invoiceNumber = "CROSS-DEVICE-PURCHASE-SOURCE-01",
                type = "خرید",
                customerId = localSupplierId,
                customerName = "تأمین‌کننده مقصد",
                dateShamsi = "1405/10/01",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                remainingBalance = 1_000L,
                status = "قطعی"
            )
        )
        db.invoiceDao().insertInvoiceItems(
            listOf(
                InvoiceItem(
                    id = targetPurchaseItemId,
                    invoiceId = targetPurchaseId,
                    productId = productId,
                    productName = "کالای برگشت خرید بین دستگاهی",
                    unit = "عدد",
                    quantity = 2.0,
                    unitPrice = 500L,
                    totalPrice = 1_000L
                )
            )
        )

        val sourceSupplierId = 990_101L
        val backup = JSONObject()
            .put(
                "customers",
                JSONArray().put(
                    JSONObject()
                        .put("id", sourceSupplierId)
                        .put("name", "تأمین‌کننده قدیمی در دستگاه مبدأ")
                        .put("phone", "09127778899")
                        .put("code", "SUPPLIER-CROSS-DEVICE-RETURN-01")
                        .put("type", "تأمین‌کننده")
                        .put("createdAt", createdAt)
                        .put("currentBalance", 0L)
                )
            )
            .put(
                "invoices",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 1_200L)
                            .put("invoiceNumber", "CROSS-DEVICE-PURCHASE-SOURCE-01")
                            .put("type", "خرید")
                            .put("customerId", sourceSupplierId)
                            .put("customerName", "تأمین‌کننده قدیمی در دستگاه مبدأ")
                            .put("dateShamsi", "1405/10/01")
                            .put("subtotal", 1_000L)
                            .put("finalTotal", 1_000L)
                            .put("remainingBalance", 1_000L)
                            .put("status", "قطعی")
                    )
                    .put(
                        JSONObject()
                            .put("id", 1_201L)
                            .put("invoiceNumber", "CROSS-DEVICE-PURCHASE-RETURN-01")
                            .put("type", "برگشت_خرید")
                            .put("customerId", sourceSupplierId)
                            .put("customerName", "تأمین‌کننده قدیمی در دستگاه مبدأ")
                            .put("dateShamsi", "1405/10/02")
                            .put("sourceInvoiceId", 1_200L)
                            .put("subtotal", 500L)
                            .put("finalTotal", 500L)
                            .put("remainingBalance", 500L)
                            .put("status", "قطعی")
                    )
            )
            .put(
                "invoice_items",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 1_300L)
                            .put("invoiceId", 1_200L)
                            .put("productId", productId)
                            .put("productName", "کالای برگشت خرید بین دستگاهی")
                            .put("unit", "عدد")
                            .put("quantity", 2.0)
                            .put("unitPrice", 500L)
                            .put("discount", 0L)
                            .put("totalPrice", 1_000L)
                    )
                    .put(
                        JSONObject()
                            .put("id", 1_301L)
                            .put("invoiceId", 1_201L)
                            .put("productId", productId)
                            .put("productName", "کالای برگشت خرید بین دستگاهی")
                            .put("unit", "عدد")
                            .put("quantity", 1.0)
                            .put("unitPrice", 500L)
                            .put("sourceInvoiceItemId", 1_300L)
                            .put("discount", 0L)
                            .put("totalPrice", 500L)
                    )
            )

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))

        val restoredPurchase = db.invoiceDao()
            .getInvoiceByNumberDirect("CROSS-DEVICE-PURCHASE-SOURCE-01")!!
        val restoredReturn = db.invoiceDao()
            .getInvoiceByNumberDirect("CROSS-DEVICE-PURCHASE-RETURN-01")!!
        val restoredReturnItem = db.invoiceDao()
            .getItemsForInvoiceDirect(restoredReturn.id)
            .single()

        assertEquals(targetPurchaseId, restoredPurchase.id)
        assertEquals(localSupplierId, restoredPurchase.customerId)
        assertEquals(localSupplierId, restoredReturn.customerId)
        assertEquals(targetPurchaseId, restoredReturn.sourceInvoiceId)
        assertEquals(targetPurchaseItemId, restoredReturnItem.sourceInvoiceItemId)
        assertEquals(1, db.customerDao().getAllCustomersDirect().size)
        assertEquals(-8_000L, db.customerDao().getCustomerByIdDirect(localSupplierId)!!.currentBalance)
    }

    @Test
    fun test_cross_device_restore_rejects_ambiguous_source_invoice_item_mapping() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون ردیف‌های مشابه", purchasePrice = 40L, salePrice = 100L)
        )
        val targetSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CROSS-DEVICE-AMBIGUOUS-SOURCE-01",
                type = "فروش",
                dateShamsi = "1405/09/08",
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون ردیف‌های مشابه",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 40L
                ),
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون ردیف‌های مشابه",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 40L
                )
            )
        )
        val originalItems = db.invoiceDao().getItemsForInvoiceDirect(targetSaleId)
        assertEquals(2, originalItems.size)

        val ambiguousBackup = JSONObject()
            .put(
                "invoices",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 100L)
                            .put("invoiceNumber", "CROSS-DEVICE-AMBIGUOUS-SOURCE-01")
                            .put("type", "فروش")
                            .put("dateShamsi", "1405/09/08")
                            .put("subtotal", 200L)
                            .put("finalTotal", 200L)
                            .put("status", "قطعی")
                    )
                    .put(
                        JSONObject()
                            .put("id", 101L)
                            .put("invoiceNumber", "CROSS-DEVICE-AMBIGUOUS-RETURN-01")
                            .put("type", "برگشت_فروش")
                            .put("dateShamsi", "1405/09/09")
                            .put("subtotal", 25L)
                            .put("finalTotal", 25L)
                            .put("status", "قطعی")
                            .put("sourceInvoiceId", 100L)
                    )
            )
            .put(
                "invoice_items",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 110L)
                            .put("invoiceId", 100L)
                            .put("productId", productId)
                            .put("productName", "کالای آزمون ردیف‌های مشابه")
                            .put("unit", "عدد")
                            .put("quantity", 1.0)
                            .put("unitPrice", 100L)
                            .put("purchaseUnitCost", 40L)
                            .put("discount", 0L)
                            .put("totalPrice", 100L)
                    )
                    .put(
                        JSONObject()
                            .put("id", 111L)
                            .put("invoiceId", 101L)
                            .put("productId", productId)
                            .put("productName", "کالای آزمون ردیف‌های مشابه")
                            .put("unit", "عدد")
                            .put("quantity", 0.25)
                            .put("unitPrice", 100L)
                            .put("purchaseUnitCost", 40L)
                            .put("sourceInvoiceItemId", 110L)
                            .put("discount", 0L)
                            .put("totalPrice", 25L)
                    )
            )

        assertFalse(BackupHelper.restoreBackupFromJson(ambiguousBackup.toString(), repository))
        assertEquals(
            targetSaleId,
            db.invoiceDao().getInvoiceByNumberDirect("CROSS-DEVICE-AMBIGUOUS-SOURCE-01")!!.id
        )
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("CROSS-DEVICE-AMBIGUOUS-RETURN-01"))
        assertEquals(originalItems, db.invoiceDao().getItemsForInvoiceDirect(targetSaleId))
    }

    @Test
    fun test_backup_restore_preserves_historical_invoice_item_purchase_cost() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون بهای تاریخی", purchasePrice = 90L, salePrice = 100L)
        )
        val invoiceNumber = "BACKUP-HISTORICAL-COST-01"
        val originalSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                dateShamsi = "1405/09/08",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای تاریخی",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 90L
                )
            )
        )

        // Updating the product's current purchase price must not rewrite the cost
        // snapshot already stored on the historical invoice line.
        val currentProduct = db.productDao().getProductByIdDirect(productId)!!
        repository.saveProduct(currentProduct.copy(purchasePrice = 120L))
        val loadedInvoice = repository.getInvoiceWithItemsDirect(
            db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber)!!.id
        )!!
        repository.saveInvoiceWithItems(loadedInvoice.invoice, loadedInvoice.items, loadedInvoice.payments)
        assertEquals(
            90L,
            db.invoiceDao().getItemsForInvoiceDirect(loadedInvoice.invoice.id).single().purchaseUnitCost
        )
        val originalItem = db.invoiceDao().getItemsForInvoiceDirect(originalSaleId).single()
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "BACKUP-HISTORICAL-RETURN-01",
                type = "برگشت_فروش",
                dateShamsi = "1405/09/09",
                subtotal = 25L,
                finalTotal = 25L,
                status = "قطعی",
                sourceInvoiceId = originalSaleId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای تاریخی",
                    quantity = 0.25,
                    unitPrice = 100L,
                    totalPrice = 25L,
                    sourceInvoiceItemId = originalItem.id,
                    purchaseUnitCost = 120L
                )
            )
        )

        val backupJson = BackupHelper.createBackupJson(repository)
        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))
            val restoredInvoice = restoredDb.invoiceDao().getInvoiceByNumberDirect(invoiceNumber)!!
            val restoredItem = restoredDb.invoiceDao()
                .getItemsForInvoiceDirect(restoredInvoice.id)
                .single()
            assertEquals(90L, restoredItem.purchaseUnitCost)
            val restoredReturn = restoredDb.invoiceDao().getInvoiceByNumberDirect("BACKUP-HISTORICAL-RETURN-01")!!
            val restoredReturnItem = restoredDb.invoiceDao()
                .getItemsForInvoiceDirect(restoredReturn.id)
                .single()
            assertEquals(restoredInvoice.id, restoredReturn.sourceInvoiceId)
            assertEquals(restoredItem.id, restoredReturnItem.sourceInvoiceItemId)
            assertEquals(90L, restoredReturnItem.purchaseUnitCost)
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun test_invoice_rejects_invalid_quantities_without_changing_stock_or_saving_invoice(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون مقدار فاکتور", currentStock = 5.0)
        )
        val invalidQuantities = listOf(
            Double.NaN,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            0.0,
            -1.0
        )

        val initialMovementCount = db.stockDao().getAllMovementsDirect().size
        invalidQuantities.forEachIndexed { index, quantity ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.saveInvoiceWithItems(
                        Invoice(
                            invoiceNumber = "INVALID-QUANTITY-$index",
                            type = "فروش",
                            dateShamsi = "1405/09/05",
                            finalTotal = 100L,
                            status = "قطعی"
                        ),
                        listOf(
                            InvoiceItem(
                                productId = productId,
                                productName = "کالای آزمون مقدار فاکتور",
                                quantity = quantity,
                                unitPrice = 100L,
                                totalPrice = 100L
                            )
                        )
                    )
                }
            }
        }

        assertTrue(repository.allInvoices.first().isEmpty())
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(initialMovementCount, db.stockDao().getAllMovementsDirect().size)
    }

    @Test
    fun test_invoice_stock_overflow_is_rejected_atomically(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون سرریز موجودی", currentStock = Double.MAX_VALUE)
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "STOCK-OVERFLOW-01",
                        type = "خرید",
                        dateShamsi = "1405/09/05",
                        finalTotal = 0L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون سرریز موجودی",
                            quantity = Double.MAX_VALUE,
                            unitPrice = 0L,
                            totalPrice = 0L
                        )
                    )
                )
            }
        }

        assertTrue(repository.allInvoices.first().isEmpty())
        assertEquals(Double.MAX_VALUE, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0)
    }



    @Test
    fun test_editing_invoice_cannot_remove_cleared_cheque_payment_or_reverse_its_history(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک وصول‌شده", type = "بانک", currentBalance = 0L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری چک وصول‌شده", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای فاکتور چک وصول‌شده", currentStock = 10.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "EDIT-CLEARED-CHEQUE-GUARD-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری چک وصول‌شده",
                dateShamsi = "1405/09/05",
                subtotal = 200_000L,
                finalTotal = 200_000L,
                paidAmount = 100_000L,
                remainingBalance = 100_000L,
                paymentMethod = "چک",
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای فاکتور چک وصول‌شده",
                    quantity = 1.0,
                    unitPrice = 200_000L,
                    totalPrice = 200_000L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100_000L,
                    trackingNumber = "EDIT-CLEARED-CHEQUE-01",
                    bankAccountId = bankId
                )
            )
        )

        val originalCheque = db.chequeDao()
            .getChequesForInvoiceDirect("EDIT-CLEARED-CHEQUE-GUARD-01").single()
        repository.clearCheque(originalCheque.id, bankId, "1405/09/06")

        val loaded = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val originalPayment = loaded.payments.single()
        val originalTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect("EDIT-CLEARED-CHEQUE-GUARD-01")
        val originalBalance = db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        val originalStock = db.productDao().getProductByIdDirect(productId)!!.currentStock

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    loaded.invoice.copy(
                        finalTotal = 250_000L,
                        taxAmount = 50_000L,
                        paidAmount = 0L,
                        remainingBalance = 250_000L
                    ),
                    loaded.items,
                    emptyList()
                )
            }
        }

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    loaded.invoice,
                    loaded.items,
                    listOf(originalPayment.copy(notes = "تغییر غیرمجاز پرداخت چک وصول‌شده"))
                )
            }
        }

        assertEquals(
            ChequeStatus.CLEARED,
            db.chequeDao().getChequeByIdDirect(originalCheque.id)!!.status
        )
        assertEquals(100_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(originalBalance, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(originalStock, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(originalPayment.id, repository.getPaymentsForInvoiceDirect(invoiceId).single().id)
        assertEquals(
            originalTransactions.map { it.id },
            db.transactionDao().getTransactionsForInvoiceDirect("EDIT-CLEARED-CHEQUE-GUARD-01").map { it.id }
        )
        assertEquals(200_000L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.finalTotal)
    }



    @Test
    fun test_restore_rejects_invoice_payment_id_collision_with_different_payment_details(): Unit = runBlocking {
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PAYMENT-ID-COLLISION-RESTORE",
                type = "فروش",
                dateShamsi = "1405/09/05",
                finalTotal = 100_000L,
                paidAmount = 40_000L,
                remainingBalance = 60_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 40_000L))
        )
        val existingPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val conflictingBackup = JSONObject()
            .put(
                "invoices",
                JSONArray().put(
                    JSONObject()
                        .put("id", invoiceId)
                        .put("invoiceNumber", "PAYMENT-ID-COLLISION-RESTORE")
                        .put("type", "فروش")
                )
            )
            .put(
                "payments",
                JSONArray().put(
                    JSONObject()
                        .put("id", existingPayment.id)
                        .put("invoiceId", invoiceId)
                        .put("invoiceNumber", "PAYMENT-ID-COLLISION-RESTORE")
                        .put("method", PaymentMethod.CASH)
                        .put("amount", 99_000L)
                )
            )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        assertEquals(existingPayment.id, preserved.id)
        assertEquals(40_000L, preserved.amount)
        assertEquals(PaymentMethod.CASH, preserved.method)
    }

    @Test
    fun test_restore_rejects_transaction_id_collision_with_different_payment_link(): Unit = runBlocking {
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "TRANSACTION-LINK-COLLISION-RESTORE",
                type = "فروش",
                dateShamsi = "1405/09/05",
                finalTotal = 80_000L,
                paidAmount = 30_000L,
                remainingBalance = 50_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 30_000L))
        )
        val existingTransaction = db.transactionDao()
            .getTransactionsForInvoiceDirect("TRANSACTION-LINK-COLLISION-RESTORE").single()
        val conflictingBackup = JSONObject().put(
            "transactions",
            JSONArray().put(
                JSONObject()
                    .put("id", existingTransaction.id)
                    .put("type", existingTransaction.type)
                    .put("amount", existingTransaction.amount)
                    .put("referenceInvoiceNumber", existingTransaction.referenceInvoiceNumber)
                    .put("paymentMethod", existingTransaction.paymentMethod)
                    .put("trackingNumber", existingTransaction.trackingNumber)
                    .put("invoicePaymentId", existingTransaction.invoicePaymentId!! + 10_000L)
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = db.transactionDao()
            .getTransactionsForInvoiceDirect("TRANSACTION-LINK-COLLISION-RESTORE").single()
        assertEquals(existingTransaction.id, preserved.id)
        assertEquals(existingTransaction.invoicePaymentId, preserved.invoicePaymentId)
        assertEquals(invoiceId, repository.getPaymentsForInvoiceDirect(invoiceId).single().invoiceId)
    }



    @Test
    fun test_restore_rejects_transaction_id_collision_with_different_timestamp_or_date() = runBlocking {
        repository.recordTransaction(
            FinancialTransaction(
                type = "درآمد_متفرقه",
                amount = 12_500L,
                category = "درآمد آزمایشی",
                description = "تراکنش برای آزمون هویت پشتیبان",
                timestamp = 1_700_000_000_000L,
                dateShamsi = "1405/10/20"
            )
        )
        val existing = db.transactionDao().getAllTransactionsDirect().single()
        fun conflictingBackup(timestamp: Long, dateShamsi: String) = JSONObject().put(
            "transactions",
            JSONArray().put(
                JSONObject()
                    .put("id", existing.id)
                    .put("type", existing.type)
                    .put("amount", existing.amount)
                    .put("customerName", existing.customerName)
                    .put("bankAccountName", existing.bankAccountName)
                    .put("category", existing.category)
                    .put("paymentMethod", existing.paymentMethod)
                    .put("referenceInvoiceNumber", existing.referenceInvoiceNumber)
                    .put("trackingNumber", existing.trackingNumber)
                    .put("description", existing.description)
                    .put("timestamp", timestamp)
                    .put("dateShamsi", dateShamsi)
            )
        )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(existing.timestamp + 60_000L, existing.dateShamsi).toString(),
                repository
            )
        )
        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingBackup(existing.timestamp, "1405/10/21").toString(),
                repository
            )
        )
        val preserved = db.transactionDao().getAllTransactionsDirect().single()
        assertEquals(existing.id, preserved.id)
        assertEquals(existing.timestamp, preserved.timestamp)
        assertEquals(existing.dateShamsi, preserved.dateShamsi)
        assertEquals(existing.amount, preserved.amount)
    }

    @Test
    fun test_restore_skips_duplicate_invoice_payment_ledger_but_keeps_cheque_lifecycle_event() = runBlocking {
        val invoiceNumber = "CROSS-DEVICE-RESTORE-LEDGER-9701"
        val currentInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                dateShamsi = "1405/09/05",
                finalTotal = 100_000L,
                paidAmount = 25_000L,
                remainingBalance = 75_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 25_000L))
        )
        val originalTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect(invoiceNumber)
        assertEquals(1, originalTransactions.size)

        // Simulate a backup made on another device: same invoice number, different
        // invoice/payment/transaction IDs. The invoice is matched by number on restore.
        val crossDeviceBackup = JSONObject()
            .put(
                "invoices",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9701L)
                        .put("invoiceNumber", invoiceNumber)
                        .put("type", "فروش")
                        .put("dateShamsi", "1405/09/05")
                        .put("finalTotal", 100_000L)
                        .put("paidAmount", 25_000L)
                        .put("remainingBalance", 75_000L)
                        .put("status", "قطعی")
                )
            )
            .put(
                "payments",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9702L)
                        .put("invoiceId", 9701L)
                        .put("invoiceNumber", invoiceNumber)
                        .put("method", PaymentMethod.CASH)
                        .put("amount", 25_000L)
                )
            )
            .put(
                "transactions",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", 9703L)
                            .put("type", "دریافت_از_مشتری")
                            .put("amount", 25_000L)
                            .put("referenceInvoiceNumber", invoiceNumber)
                            .put("invoicePaymentId", 9702L)
                            .put("description", "تسویه تکراری فاکتور")
                    )
                    .put(
                        JSONObject()
                            .put("id", 9704L)
                            .put("type", "وصول_چک")
                            .put("amount", 25_000L)
                            .put("referenceInvoiceNumber", invoiceNumber)
                            .put("trackingNumber", "CHEQUE-LIFECYCLE-9704")
                            .put("description", "رویداد مستقل چرخه چک")
                    )
            )

        assertTrue(BackupHelper.restoreBackupFromJson(crossDeviceBackup.toString(), repository))

        val restoredInvoice = db.invoiceDao().getInvoiceByIdDirect(currentInvoiceId)!!
        assertEquals(invoiceNumber, restoredInvoice.invoiceNumber)
        assertEquals(1, repository.getPaymentsForInvoiceDirect(currentInvoiceId).size)
        val restoredTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect(invoiceNumber)
        assertEquals(2, restoredTransactions.size)
        assertEquals(1, restoredTransactions.count { it.invoicePaymentId != null })
        assertTrue(restoredTransactions.any { it.trackingNumber == "CHEQUE-LIFECYCLE-9704" })
    }

    @Test
    fun test_restore_keeps_new_invoice_transaction_when_payment_id_collides_with_local_payment() = runBlocking {
        val existingInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RESTORE-LOCAL-PAYMENT-ID-COLLISION",
                type = "فروش",
                dateShamsi = "1405/09/06",
                finalTotal = 20_000L,
                paidAmount = 5_000L,
                remainingBalance = 15_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 5_000L))
        )
        val localPaymentId = db.invoiceDao()
            .getPaymentsForInvoiceDirect(existingInvoiceId)
            .single()
            .id
        val newInvoiceNumber = "RESTORE-NEW-INVOICE-SAME-PAYMENT-ID"
        val backupFromOtherDevice = JSONObject()
            .put(
                "invoices",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9801L)
                        .put("invoiceNumber", newInvoiceNumber)
                        .put("type", "فروش")
                        .put("dateShamsi", "1405/09/06")
                        .put("finalTotal", 12_000L)
                        .put("paidAmount", 4_000L)
                        .put("remainingBalance", 8_000L)
                        .put("status", "قطعی")
                )
            )
            // Legacy backup intentionally has no payments array. Its source-device
            // payment ID happens to equal a different local invoice's payment ID.
            .put(
                "transactions",
                JSONArray().put(
                    JSONObject()
                        .put("id", 9802L)
                        .put("type", "دریافت_از_مشتری")
                        .put("amount", 4_000L)
                        .put("referenceInvoiceNumber", newInvoiceNumber)
                        .put("invoicePaymentId", localPaymentId)
                        .put("description", "تراکنش فاکتور جدید از دستگاه دیگر")
                )
            )

        assertFalse(BackupHelper.restoreBackupFromJson(backupFromOtherDevice.toString(), repository))

        // Numeric equality is not proof of identity. With no source payment row,
        // the transaction must not attach to an unrelated local payment.
        val restoredInvoice = db.invoiceDao().getInvoiceByNumberDirect(newInvoiceNumber)
        assertNull(restoredInvoice)
        assertTrue(db.transactionDao()
            .getTransactionsForInvoiceDirect(newInvoiceNumber).isEmpty())
        assertEquals(
            localPaymentId,
            db.invoiceDao().getPaymentsForInvoiceDirect(existingInvoiceId).single().id
        )
        assertEquals(
            5_000L,
            db.invoiceDao().getPaymentsForInvoiceDirect(existingInvoiceId).single().amount
        )
    }


    @Test
    fun clearing_legacy_cheque_with_dangling_invoice_id_does_not_touch_invoice_with_same_number() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون چک قدیمی", type = "بانک", currentBalance = 100_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری فاکتور هم‌شماره", type = "مشتری")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-DANGLING-CHEQUE-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری فاکتور هم‌شماره",
                dateShamsi = "1405/09/07",
                finalTotal = 250_000L,
                paidAmount = 0L,
                remainingBalance = 250_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val originalInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val originalCustomerBalance =
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance

        // Legacy data: the non-null invoice ID is dangling, while its old invoice number
        // now belongs to a different, valid invoice. It must not be rebound by number.
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "LEGACY-DANGLING-CHEQUE-01",
                amount = 75_000L,
                bankName = "بانک آزمایشی",
                dueDateShamsi = "1405/09/10",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری فاکتور هم‌شماره",
                invoiceNumber = originalInvoice.invoiceNumber,
                invoiceId = 999999L
            )
        )

        repository.clearCheque(chequeId, bankId, "1405/09/08")

        val clearedCheque = db.chequeDao().getChequeByIdDirect(chequeId)!!
        val invoiceAfter = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val customerAfter = db.customerDao().getCustomerByIdDirect(customerId)!!

        assertEquals(ChequeStatus.CLEARED, clearedCheque.status)
        assertEquals(175_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(originalInvoice.paidAmount, invoiceAfter.paidAmount)
        assertEquals(originalInvoice.remainingBalance, invoiceAfter.remainingBalance)
        assertEquals(originalInvoice.finalTotal, invoiceAfter.finalTotal)
        assertEquals(originalCustomerBalance, customerAfter.currentBalance)
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
    }

    @Test
    fun cancelling_or_editing_invoice_does_not_claim_legacy_cheque_with_dangling_invoice_id() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون چک مستقل", type = "بانک", currentBalance = 300_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری آزمون چک مستقل", type = "مشتری")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-CHEQUE-EDIT-CANCEL-01",
                type = "خرید",
                customerId = customerId,
                customerName = "مشتری آزمون چک مستقل",
                dateShamsi = "1405/09/08",
                finalTotal = 90_000L,
                paidAmount = 0L,
                remainingBalance = 90_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "LEGACY-CHEQUE-INDEPENDENT-01",
                amount = 40_000L,
                bankName = "بانک آزمایشی",
                dueDateShamsi = "1405/09/12",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری آزمون چک مستقل",
                invoiceNumber = "LEGACY-CHEQUE-EDIT-CANCEL-01",
                invoiceId = 999999L
            )
        )
        val invoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!

        // Editing must not delete or otherwise adopt a cheque whose non-null invoice ID
        // is dangling, even if its legacy invoice number matches this invoice.
        repository.saveInvoiceWithItems(invoice, emptyList(), emptyList())
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertEquals(300_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        // Cancellation must likewise leave that detached cheque untouched.
        val editedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        repository.cancelInvoice(editedInvoice)
        assertEquals("باطل شده", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertEquals(300_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }



    @Test
    fun test_net_profit_includes_other_income() {
        assertEquals(130L, calculateNetProfit(grossProfit = 100L, totalExpenses = 20L, otherIncome = 50L))
    }

    @Test
    fun test_finalized_sale_allows_negative_stock_and_records_exact_stock_movement(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون موجودی منفی", currentStock = 2.0)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری آزمون موجودی منفی", type = "مشتری")
        )
        val invoiceNumber = "NEGATIVE-STOCK-WARNING-01"

        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری آزمون موجودی منفی",
                dateShamsi = "1405/10/30",
                subtotal = 5_000L,
                finalTotal = 5_000L,
                paidAmount = 0L,
                remainingBalance = 5_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون موجودی منفی",
                    quantity = 5.0,
                    unitPrice = 1_000L,
                    totalPrice = 5_000L
                )
            ),
            emptyList()
        )

        assertTrue(invoiceId > 0L)
        assertEquals(-3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        val movement = db.stockDao().getAllMovementsDirect()
            .single { it.productId == productId && it.referenceInvoiceNumber == invoiceNumber }
        assertEquals("خروج_فروش", movement.type)
        assertEquals(-5.0, movement.quantity, 0.0001)
        assertEquals(2.0, movement.previousStock, 0.0001)
        assertEquals(-3.0, movement.newStock, 0.0001)
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
    }


    @Test
    fun test_stock_shortage_aggregates_duplicate_products_and_restores_existing_invoice_quantity() {
        val product = Product(id = 7L, name = "کالای تکراری", currentStock = 3.0)
        val first = InvoiceItem(productId = 7L, productName = product.name, quantity = 2.0)
        val second = InvoiceItem(productId = 7L, productName = product.name, quantity = 2.0)

        val shortage = calculateStockShortages(listOf(first, second), listOf(product))
        assertEquals(1, shortage.size)
        assertEquals(4.0, shortage.single().requestedQuantity, 0.0001)
        assertEquals(3.0, shortage.single().availableQuantity, 0.0001)

        val editingOldItem = InvoiceItem(productId = 7L, productName = product.name, quantity = 2.0)
        assertTrue(calculateStockShortages(listOf(first, second), listOf(product), listOf(editingOldItem)).isEmpty())
    }


    @Test
    fun test_supplier_refund_receipt_increases_selected_bank_balance_49(): Unit = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب برگشت خرید", type = "بانک", currentBalance = 100L)
        )

        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_تأمین_کننده",
                amount = 300L,
                bankAccountId = accountId,
                bankAccountName = "حساب برگشت خرید",
                paymentMethod = PaymentMethod.CHEQUE,
                description = "وصول چک بابت برگشت خرید"
            )
        )

        assertEquals(400L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        val ledger = repository.getTransactionsForAccountDirect(accountId)
        assertEquals(1, ledger.size)
        assertEquals("دریافت_از_تأمین_کننده", ledger.single().type)
        assertEquals(300L, ledger.single().amount)
    }

    @Test
    fun test_cleared_cheque_refund_and_void_reverse_bank_once_50(): Unit = runBlocking {
        val incomingAccountId = repository.saveAccount(
            BankAccount(title = "حساب استرداد چک دریافتی", type = "بانک", currentBalance = 100L)
        )
        val incomingChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "REFUND-RECEIVABLE-50",
                amount = 300L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )

        repository.clearCheque(incomingChequeId, incomingAccountId, "1405/10/20")
        assertEquals(400L, repository.getAccountByIdDirect(incomingAccountId)!!.currentBalance)

        repository.refundCheque(incomingChequeId, "استرداد آزمایشی چک دریافتی")
        assertEquals(100L, repository.getAccountByIdDirect(incomingAccountId)!!.currentBalance)
        val incomingHistory = repository.getTransactionsForAccountDirect(incomingAccountId)
        assertEquals(2, incomingHistory.size)
        assertEquals(1, incomingHistory.count { it.type == "دریافت_از_مشتری" })
        assertEquals(1, incomingHistory.count { it.type == "برگشت_وصول_چک" })

        // Repeating the same terminal transition must not apply the reversal twice.
        repository.refundCheque(incomingChequeId, "تکرار درخواست")
        assertEquals(100L, repository.getAccountByIdDirect(incomingAccountId)!!.currentBalance)
        assertEquals(2, repository.getTransactionsForAccountDirect(incomingAccountId).size)

        val outgoingAccountId = repository.saveAccount(
            BankAccount(title = "حساب ابطال چک پرداختی", type = "بانک", currentBalance = 1_000L)
        )
        val outgoingChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "VOID-PAYABLE-50",
                amount = 250L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.PAYABLE
            )
        )

        repository.clearCheque(outgoingChequeId, outgoingAccountId, "1405/10/20")
        assertEquals(750L, repository.getAccountByIdDirect(outgoingAccountId)!!.currentBalance)

        repository.voidCheque(outgoingChequeId, "ابطال آزمایشی چک پرداختی")
        assertEquals(1_000L, repository.getAccountByIdDirect(outgoingAccountId)!!.currentBalance)
        val outgoingHistory = repository.getTransactionsForAccountDirect(outgoingAccountId)
        assertEquals(2, outgoingHistory.size)
        assertEquals(1, outgoingHistory.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, outgoingHistory.count { it.type == "برگشت_پرداخت_چک" })

        repository.voidCheque(outgoingChequeId, "تکرار درخواست")
        assertEquals(1_000L, repository.getAccountByIdDirect(outgoingAccountId)!!.currentBalance)
        assertEquals(2, repository.getTransactionsForAccountDirect(outgoingAccountId).size)
    }


    @Test
    fun test_refunding_cleared_invoice_receivable_cheque_reverses_bank_and_reopens_customer_debt_51(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری استرداد چک فاکتور", type = "مشتری")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک دریافتی متصل", type = "بانک", currentBalance = 100L)
        )
        val productId = repository.saveProduct(
            Product(name = "کالای فاکتور چک", salePrice = 100L, currentStock = 2.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-REFUND-CLEARED-CHEQUE-51",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری استرداد چک فاکتور",
                dateShamsi = "1405/10/20",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 40L,
                remainingBalance = 60L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای فاکتور چک",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 40L,
                    trackingNumber = "SALE-RCV-REFUND-51",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب چک دریافتی متصل",
                    notes = "سررسید: 1405/10/25"
                )
            )
        )
        val originalItems = repository.getInvoiceWithItemsDirect(invoiceId)!!.items
        val cheque = db.chequeDao()
            .getChequesForInvoiceDirect("SALE-REFUND-CLEARED-CHEQUE-51").single()
        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        assertEquals(cheque.id, payment.chequeId)

        repository.clearCheque(cheque.id, bankId, "1405/10/26")
        assertEquals(140L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        val originalClearingTransaction = db.transactionDao()
            .getTransactionsForInvoiceDirect("SALE-REFUND-CLEARED-CHEQUE-51")
            .single { it.type == "دریافت_از_مشتری" && it.trackingNumber == cheque.chequeNumber }

        repository.refundCheque(cheque.id, "استرداد چک مشتری")
        assertEquals(100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.REFUNDED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)

        val updatedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(0L, updatedInvoice.paidAmount)
        assertEquals(100L, updatedInvoice.remainingBalance)
        assertEquals(100L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())

        // Even after the cheque payment row is removed by refund processing, the
        // linked cheque/audit history means the paid invoice must retain at least one item.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    updatedInvoice.copy(subtotal = 0L, finalTotal = 0L, notes = "تلاش حذف همه اقلام پس از استرداد"),
                    emptyList(),
                    emptyList()
                )
            }
        }
        assertEquals(1, repository.getInvoiceWithItemsDirect(invoiceId)!!.items.size)
        assertEquals(100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(100L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(ChequeStatus.REFUNDED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)

        val invoiceHistory = db.transactionDao()
            .getTransactionsForInvoiceDirect("SALE-REFUND-CLEARED-CHEQUE-51")
        assertEquals(1, invoiceHistory.count { it.type == "برگشت_وصول_چک" })
        assertEquals(1, invoiceHistory.count { it.type == "دریافت_از_مشتری" })
        val retainedClearingTransaction = invoiceHistory.single {
            it.type == "دریافت_از_مشتری" && it.trackingNumber == cheque.chequeNumber
        }
        assertEquals(originalClearingTransaction.id, retainedClearingTransaction.id)
        assertEquals(bankId, retainedClearingTransaction.bankAccountId)
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)

        // Repeating the refund is idempotent: no second bank reversal or ledger event.
        repository.refundCheque(cheque.id, "تکرار استرداد")
        assertEquals(100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)

        // Editing the invoice after refund must not reverse the already-reversed
        // cheque a second time or erase either the original settlement or reversal history.
        repository.saveInvoiceWithItems(
            updatedInvoice.copy(notes = "ویرایش پس از استرداد چک"),
            originalItems,
            emptyList()
        )
        assertEquals(100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(100L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(
            ChequeStatus.REFUNDED,
            db.chequeDao().getChequeByIdDirect(cheque.id)!!.status
        )
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
        val historyAfterEdit = db.transactionDao()
            .getTransactionsForInvoiceDirect("SALE-REFUND-CLEARED-CHEQUE-51")
        assertEquals(1, historyAfterEdit.count { it.type == "دریافت_از_مشتری" })
        assertEquals(1, historyAfterEdit.count { it.type == "برگشت_وصول_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)

        // Sales invoices are never cancelled; refund and return workflows preserve the source invoice.
        val invoiceAfterEdit = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.cancelInvoice(invoiceAfterEdit) }
        }
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
        assertEquals(100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(100L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(
            ChequeStatus.REFUNDED,
            db.chequeDao().getChequeByIdDirect(cheque.id)!!.status
        )
        val historyAfterCancel = db.transactionDao()
            .getTransactionsForInvoiceDirect("SALE-REFUND-CLEARED-CHEQUE-51")
        assertEquals(1, historyAfterCancel.count { it.type == "دریافت_از_مشتری" })
        assertEquals(1, historyAfterCancel.count { it.type == "برگشت_وصول_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)
    }


    @Test
    fun test_editing_and_cancelling_purchase_invoice_after_bounced_cleared_own_cheque_preserves_reversal_history_52(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون چرخه چک خرید", type = "بانک", currentBalance = 1_000_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چرخه چک خرید", type = "تأمین‌کننده")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PUR-BOUNCED-CHEQUE-EDIT-CANCEL-52",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده چرخه چک خرید",
                dateShamsi = "1405/10/22",
                finalTotal = 400_000L,
                paidAmount = 150_000L,
                remainingBalance = 250_000L,
                paymentMethod = "چک",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 150_000L,
                    trackingNumber = "OWN-BOUNCED-EDIT-CANCEL-52",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمون چرخه چک خرید"
                )
            )
        )
        val cheque = db.chequeDao()
            .getChequesForInvoiceDirect("PUR-BOUNCED-CHEQUE-EDIT-CANCEL-52").single()

        repository.clearCheque(cheque.id, bankId, "1405/10/23")
        assertEquals(850_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.bounceCheque(cheque.id, "برگشت چک پرداختی پس از وصول")
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-400_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())

        val historyAfterBounce = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-BOUNCED-CHEQUE-EDIT-CANCEL-52")
        assertEquals(2, historyAfterBounce.size)
        assertEquals(1, historyAfterBounce.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, historyAfterBounce.count { it.type == "برگشت_پرداخت_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)

        val bouncedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        repository.saveInvoiceWithItems(
            bouncedInvoice.copy(notes = "ویرایش پس از برگشت چک"),
            emptyList(),
            emptyList()
        )

        val editedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(0L, editedInvoice.paidAmount)
        assertEquals(400_000L, editedInvoice.remainingBalance)
        assertEquals(-400_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
        val historyAfterEdit = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-BOUNCED-CHEQUE-EDIT-CANCEL-52")
        assertEquals(1, historyAfterEdit.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, historyAfterEdit.count { it.type == "برگشت_پرداخت_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)

        repository.cancelInvoice(editedInvoice)
        assertEquals("باطل شده", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        val historyAfterCancel = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-BOUNCED-CHEQUE-EDIT-CANCEL-52")
        assertEquals(1, historyAfterCancel.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, historyAfterCancel.count { it.type == "برگشت_پرداخت_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)
    }


    @Test
    fun test_refunded_and_voided_cleared_payable_cheques_survive_purchase_invoice_edit_and_cancel_53(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون استرداد و ابطال خرید", type = "بانک", currentBalance = 2_000_000L)
        )

        val terminalCases = listOf(
            Triple(ChequeStatus.REFUNDED, "REFUNDED", "استرداد چک پرداختی"),
            Triple(ChequeStatus.VOIDED, "VOIDED", "ابطال چک پرداختی")
        )

        terminalCases.forEachIndexed { index, (terminalStatus, suffix, actionReason) ->
            val supplierId = repository.saveCustomer(
                Customer(name = "تأمین‌کننده $suffix", type = "تأمین‌کننده")
            )
            val invoiceNumber = "PUR-$suffix-CHEQUE-EDIT-CANCEL-53"
            val invoiceId = repository.saveInvoiceWithItems(
                Invoice(
                    invoiceNumber = invoiceNumber,
                    type = "خرید",
                    customerId = supplierId,
                    customerName = "تأمین‌کننده $suffix",
                    dateShamsi = "1405/10/24",
                    finalTotal = 400_000L,
                    paidAmount = 150_000L,
                    remainingBalance = 250_000L,
                    paymentMethod = "چک",
                    status = "قطعی"
                ),
                emptyList(),
                listOf(
                    InvoicePayment(
                        method = PaymentMethod.CHEQUE,
                        amount = 150_000L,
                        trackingNumber = "OWN-$suffix-53",
                        bankAccountId = bankId,
                        bankAccountTitle = "حساب آزمون استرداد و ابطال خرید"
                    )
                )
            )
            val cheque = db.chequeDao().getChequesForInvoiceDirect(invoiceNumber).single()

            repository.clearCheque(cheque.id, bankId, "1405/10/25")
            assertEquals(1_850_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

            when (terminalStatus) {
                ChequeStatus.REFUNDED -> repository.refundCheque(cheque.id, actionReason)
                ChequeStatus.VOIDED -> repository.voidCheque(cheque.id, actionReason)
                else -> error("وضعیت آزمون پشتیبانی نمی‌شود.")
            }

            val expectedBankBalance = 2_000_000L
            assertEquals(expectedBankBalance, repository.getAccountByIdDirect(bankId)!!.currentBalance)
            assertEquals(terminalStatus, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
            assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
            assertEquals(-400_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)

            val historyAfterTerminalAction = db.transactionDao().getTransactionsForInvoiceDirect(invoiceNumber)
            assertEquals(1, historyAfterTerminalAction.count { it.type == "پرداخت_به_تأمین_کننده" })
            assertEquals(1, historyAfterTerminalAction.count { it.type == "برگشت_پرداخت_چک" })

            val terminalInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
            repository.saveInvoiceWithItems(
                terminalInvoice.copy(notes = "ویرایش پس از $suffix چک"),
                emptyList(),
                emptyList()
            )

            val editedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
            assertEquals(0L, editedInvoice.paidAmount)
            assertEquals(400_000L, editedInvoice.remainingBalance)
            assertEquals(-400_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
            assertEquals(expectedBankBalance, repository.getAccountByIdDirect(bankId)!!.currentBalance)
            assertEquals(terminalStatus, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
            assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())

            val historyAfterEdit = db.transactionDao().getTransactionsForInvoiceDirect(invoiceNumber)
            assertEquals(1, historyAfterEdit.count { it.type == "پرداخت_به_تأمین_کننده" })
            assertEquals(1, historyAfterEdit.count { it.type == "برگشت_پرداخت_چک" })
            assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })

            repository.cancelInvoice(editedInvoice)
            assertEquals("باطل شده", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
            assertEquals(0L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
            assertEquals(expectedBankBalance, repository.getAccountByIdDirect(bankId)!!.currentBalance)
            assertEquals(terminalStatus, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)

            val historyAfterCancel = db.transactionDao().getTransactionsForInvoiceDirect(invoiceNumber)
            assertEquals(1, historyAfterCancel.count { it.type == "پرداخت_به_تأمین_کننده" })
            assertEquals(1, historyAfterCancel.count { it.type == "برگشت_پرداخت_چک" })
            assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })
        }
    }



    @Test
    fun test_editing_sales_return_replaces_pending_payable_cheque_without_double_counting_leaf_56() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک برگشت فروش", type = "بانک", currentBalance = 1_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری چک برگشت فروش", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای چک برگشت فروش", purchasePrice = 40L, salePrice = 100L, currentStock = 5.0)
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId,
                bankTitle = "بانک آزمون",
                seriesNumber = "SALES-RETURN-PAYABLE-BOOK-56",
                startNumber = 9301L,
                endNumber = 9310L,
                totalLeaves = 10
            )
        )
        val sourceSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-RETURN-CHEQUE-SOURCE-56",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری چک برگشت فروش",
                dateShamsi = "1405/10/27",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای چک برگشت فروش",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    purchaseUnitCost = 40L
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 200L, bankAccountId = bankId))
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-RETURN-CHEQUE-56",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری چک برگشت فروش",
                dateShamsi = "1405/10/27",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 100L,
                paymentMethod = PaymentMethod.CHEQUE,
                sourceInvoiceId = sourceSaleId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای چک برگشت فروش",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourceItem.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100L,
                    trackingNumber = "9301",
                    bankAccountId = bankId,
                    bankAccountTitle = "بانک آزمون",
                    notes = "سررسید: 1405/11/20 | دسته‌چک: $bookId"
                )
            )
        )

        val originalPayment = repository.getPaymentsForInvoiceDirect(returnId).single()
        val originalCheque = db.chequeDao().getChequeByIdDirect(originalPayment.chequeId!!)!!
        assertEquals(ChequeType.PAYABLE, originalCheque.type)
        assertEquals(ChequeStatus.PENDING, originalCheque.status)
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertEquals(1_200L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)

        val originalReturn = db.invoiceDao().getInvoiceByIdDirect(returnId)!!
        val editedPayment = originalPayment.copy(
            amount = 50L,
            trackingNumber = "9302",
            notes = "سررسید: 1405/11/21 | دسته‌چک: $bookId"
        )
        repository.saveInvoiceWithItems(
            originalReturn.copy(subtotal = 50L, finalTotal = 50L, paidAmount = 50L),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای چک برگشت فروش",
                    quantity = 0.5,
                    unitPrice = 100L,
                    totalPrice = 50L,
                    sourceInvoiceItemId = sourceItem.id
                )
            ),
            listOf(editedPayment)
        )

        val editedPayments = repository.getPaymentsForInvoiceDirect(returnId)
        val editedCheque = db.chequeDao().getChequesForInvoiceDirect("SALES-RETURN-CHEQUE-56").single()
        assertEquals(1, editedPayments.size)
        assertEquals(50L, editedPayments.single().amount)
        assertEquals(editedCheque.id, editedPayments.single().chequeId)
        assertTrue(editedCheque.id != originalCheque.id)
        assertNull(db.chequeDao().getChequeByIdDirect(originalCheque.id))
        assertEquals("9302", editedCheque.chequeNumber)
        assertEquals(50L, editedCheque.amount)
        assertEquals(ChequeType.PAYABLE, editedCheque.type)
        assertEquals(ChequeStatus.PENDING, editedCheque.status)
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertEquals(1_200L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(3.5, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
    }



    @Test
    fun test_editing_sales_return_preserves_unchanged_cleared_payable_cheque_57() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب چک وصول‌شده برگشت فروش", type = "بانک", currentBalance = 1_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری چک وصول‌شده برگشت فروش", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای چک وصول‌شده برگشت فروش", purchasePrice = 40L, salePrice = 100L, currentStock = 5.0)
        )
        val sourceSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-RETURN-CLEARED-SOURCE-57",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری چک وصول‌شده برگشت فروش",
                dateShamsi = "1405/10/27",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای چک وصول‌شده برگشت فروش",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    purchaseUnitCost = 40L
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 200L, bankAccountId = bankId))
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()
        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-RETURN-CLEARED-57",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری چک وصول‌شده برگشت فروش",
                dateShamsi = "1405/10/27",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 100L,
                paymentMethod = PaymentMethod.CHEQUE,
                sourceInvoiceId = sourceSaleId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای چک وصول‌شده برگشت فروش",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourceItem.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100L,
                    trackingNumber = "9401",
                    bankAccountId = bankId,
                    bankAccountTitle = "بانک آزمون",
                    notes = "سررسید: 1405/11/20"
                )
            )
        )

        val originalPayment = repository.getPaymentsForInvoiceDirect(returnId).single()
        val originalCheque = db.chequeDao().getChequeByIdDirect(originalPayment.chequeId!!)!!
        repository.clearCheque(originalCheque.id, bankId, "1405/11/20")
        val balanceAfterClearing = repository.getAccountByIdDirect(bankId)!!.currentBalance
        assertEquals(ChequeStatus.CLEARED, db.chequeDao().getChequeByIdDirect(originalCheque.id)!!.status)

        val originalReturn = repository.getInvoiceWithItemsDirect(returnId)!!
        repository.saveInvoiceWithItems(
            originalReturn.invoice.copy(notes = "ویرایش توضیحات بدون تغییر چک وصول‌شده"),
            originalReturn.items,
            originalReturn.payments
        )

        val editedReturn = repository.getInvoiceWithItemsDirect(returnId)!!
        val retainedPayment = editedReturn.payments.single()
        val retainedCheque = db.chequeDao().getChequeByIdDirect(originalCheque.id)!!
        assertEquals(originalPayment.id, retainedPayment.id)
        assertEquals(originalCheque.id, retainedPayment.chequeId)
        assertEquals(ChequeStatus.CLEARED, retainedCheque.status)
        assertEquals(100L, retainedCheque.amount)
        assertEquals(balanceAfterClearing, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
    }



    @Test
    fun test_paid_sales_invoice_cannot_be_converted_to_receipt_only_58() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری سند دریافت بدون قلم", type = "مشتری")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب سند دریافت بدون قلم", type = "بانک", currentBalance = 1_000L)
        )
        val productId = repository.saveProduct(
            Product(name = "کالای سند دریافت بدون قلم", purchasePrice = 40L, salePrice = 100L, currentStock = 5.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-RECEIPT-ONLY-58",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری سند دریافت بدون قلم",
                dateShamsi = "1405/10/27",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 80L,
                remainingBalance = 120L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای سند دریافت بدون قلم",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    purchaseUnitCost = 40L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 80L,
                    bankAccountId = bankId,
                    trackingNumber = "RECEIPT-58"
                )
            )
        )

        val originalInvoice = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val originalPayment = originalInvoice.payments.single()
        assertEquals(1_080L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(120L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    originalInvoice.invoice.copy(
                        subtotal = 0L,
                        discountAmount = 0L,
                        taxAmount = 0L,
                        finalTotal = 0L,
                        paidAmount = originalPayment.amount,
                        remainingBalance = 0L
                    ),
                    emptyList(),
                    originalInvoice.payments
                )
            }
        }

        val unchanged = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(1, unchanged.items.size)
        assertEquals(200L, unchanged.invoice.finalTotal)
        assertEquals(80L, unchanged.invoice.paidAmount)
        assertEquals(120L, unchanged.invoice.remainingBalance)
        assertEquals(originalPayment.id, unchanged.payments.single().id)
        assertEquals(1_080L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(120L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1, db.transactionDao().getTransactionsForInvoiceDirect("SALE-RECEIPT-ONLY-58").size)
    }


    @Test
    fun test_sales_return_is_editable_but_cannot_be_cancelled_55(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری ویرایش برگشت فروش", type = "مشتری")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب ویرایش برگشت فروش", type = "بانک", currentBalance = 1_000L)
        )
        val productId = repository.saveProduct(
            Product(name = "کالای ویرایش برگشت فروش", purchasePrice = 40L, salePrice = 100L, currentStock = 5.0)
        )
        val sourceSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-RETURN-EDIT-SOURCE-55",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری ویرایش برگشت فروش",
                dateShamsi = "1405/10/27",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای ویرایش برگشت فروش",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    purchaseUnitCost = 40L
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 200L, bankAccountId = bankId))
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-RETURN-EDIT-55",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری ویرایش برگشت فروش",
                dateShamsi = "1405/10/27",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 40L,
                sourceInvoiceId = sourceSaleId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای ویرایش برگشت فروش",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourceItem.id
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 40L, bankAccountId = bankId))
        )

        assertEquals(1_160L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-60L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        val originalReturn = db.invoiceDao().getInvoiceByIdDirect(returnId)!!
        repository.saveInvoiceWithItems(
            originalReturn.copy(
                subtotal = 50L,
                finalTotal = 50L,
                paidAmount = 20L,
                notes = "ویرایش کنترل‌شده برگشت فروش"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای ویرایش برگشت فروش",
                    quantity = 0.5,
                    unitPrice = 100L,
                    totalPrice = 50L,
                    sourceInvoiceItemId = sourceItem.id
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 20L, bankAccountId = bankId))
        )

        val editedReturn = repository.getInvoiceWithItemsDirect(returnId)!!
        assertEquals("قطعی", editedReturn.invoice.status)
        assertEquals(0.5, editedReturn.items.single().quantity, 0.001)
        assertEquals(50L, editedReturn.invoice.finalTotal)
        assertEquals(20L, editedReturn.payments.sumOf { it.amount })
        assertEquals(1_180L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(3.5, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-30L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.cancelInvoice(editedReturn.invoice) }
        }
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(returnId)!!.status)
        assertEquals(1_180L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(3.5, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-30L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        val sourceAfterEdit = repository.getInvoiceWithItemsDirect(sourceSaleId)!!
        assertEquals("قطعی", sourceAfterEdit.invoice.status)
        assertEquals(sourceItem.id, sourceAfterEdit.items.single().id)
        assertEquals(2.0, sourceAfterEdit.items.single().quantity, 0.001)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.cancelInvoice(sourceAfterEdit.invoice) }
        }
        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(sourceSaleId)!!.status)
    }



    @Test
    fun test_editing_purchase_invoice_reverses_and_reapplies_stock_supplier_balance_and_cash_once_60() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب ویرایش خرید اقلام", type = "بانک", currentBalance = 1_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده ویرایش اقلام خرید", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای خرید قابل ویرایش",
                purchasePrice = 100L,
                salePrice = 150L,
                currentStock = 2.0
            )
        )

        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-ITEM-EDIT-60",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده ویرایش اقلام خرید",
                dateShamsi = "1405/10/28",
                subtotal = 400L,
                finalTotal = 400L,
                paidAmount = 100L,
                remainingBalance = 300L,
                paymentMethod = PaymentMethod.CASH,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای خرید قابل ویرایش",
                    quantity = 4.0,
                    unitPrice = 100L,
                    totalPrice = 400L,
                    purchaseUnitCost = 100L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100L,
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب ویرایش خرید اقلام"
                )
            )
        )

        assertEquals(6.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-300L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(900L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, db.transactionDao()
            .getTransactionsForInvoiceDirect("PURCHASE-ITEM-EDIT-60")
            .count { it.type == "پرداخت_به_تأمین_کننده" })

        val original = repository.getInvoiceWithItemsDirect(invoiceId)!!
        repository.saveInvoiceWithItems(
            original.invoice.copy(
                subtotal = 300L,
                finalTotal = 300L,
                paidAmount = 80L,
                remainingBalance = 220L,
                notes = "ویرایش تعداد کالا و پرداخت نقدی"
            ),
            listOf(
                original.items.single().copy(
                    quantity = 3.0,
                    totalPrice = 300L
                )
            ),
            listOf(
                original.payments.single().copy(
                    amount = 80L
                )
            )
        )

        val edited = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val invoiceTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect("PURCHASE-ITEM-EDIT-60")
        assertEquals(300L, edited.invoice.finalTotal)
        assertEquals(80L, edited.invoice.paidAmount)
        assertEquals(220L, edited.invoice.remainingBalance)
        assertEquals(3.0, edited.items.single().quantity, 0.001)
        assertEquals(100L, edited.items.single().purchaseUnitCost)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-220L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(920L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, invoiceTransactions.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(80L, invoiceTransactions.single { it.type == "پرداخت_به_تأمین_کننده" }.amount)
    }


    @Test
    fun test_editing_purchase_return_reverses_and_reapplies_stock_supplier_balance_and_receipt_once_61() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب ویرایش برگشت خرید", type = "بانک", currentBalance = 1_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده ویرایش برگشت خرید", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای برگشت خرید قابل ویرایش",
                purchasePrice = 100L,
                salePrice = 150L,
                currentStock = 2.0
            )
        )

        val sourcePurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-SOURCE-FOR-RETURN-61",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده ویرایش برگشت خرید",
                dateShamsi = "1405/10/28",
                subtotal = 400L,
                finalTotal = 400L,
                paidAmount = 100L,
                remainingBalance = 300L,
                paymentMethod = PaymentMethod.CASH,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت خرید قابل ویرایش",
                    quantity = 4.0,
                    unitPrice = 100L,
                    totalPrice = 400L,
                    purchaseUnitCost = 100L
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 100L, bankAccountId = bankId))
        )

        val sourcePurchaseLine = repository.getInvoiceWithItemsDirect(sourcePurchaseId)!!.items.single()
        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-ITEM-EDIT-61",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده ویرایش برگشت خرید",
                dateShamsi = "1405/10/28",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 50L,
                remainingBalance = 150L,
                paymentMethod = PaymentMethod.CASH,
                status = "قطعی",
                sourceInvoiceId = sourcePurchaseId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourcePurchaseLine.productName,
                    quantity = 2.0,
                    unitPrice = sourcePurchaseLine.unitPrice,
                    totalPrice = 200L,
                    purchaseUnitCost = 100L,
                    sourceInvoiceItemId = sourcePurchaseLine.id
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 50L, bankAccountId = bankId))
        )

        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-150L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(950L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val originalReturn = repository.getInvoiceWithItemsDirect(returnId)!!
        repository.saveInvoiceWithItems(
            originalReturn.invoice.copy(
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 30L,
                remainingBalance = 70L,
                notes = "ویرایش مقدار برگشت و مبلغ دریافتی"
            ),
            listOf(
                originalReturn.items.single().copy(
                    quantity = 1.0,
                    totalPrice = 100L
                )
            ),
            listOf(originalReturn.payments.single().copy(amount = 30L))
        )

        val editedReturn = repository.getInvoiceWithItemsDirect(returnId)!!
        val returnTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect("PURCHASE-RETURN-ITEM-EDIT-61")
        assertEquals(100L, editedReturn.invoice.finalTotal)
        assertEquals(30L, editedReturn.invoice.paidAmount)
        assertEquals(70L, editedReturn.invoice.remainingBalance)
        assertEquals(1.0, editedReturn.items.single().quantity, 0.001)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-230L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(930L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, returnTransactions.count { it.type == "دریافت_از_تأمین_کننده" })
        assertEquals(30L, returnTransactions.single { it.type == "دریافت_از_تأمین_کننده" }.amount)
    }

    @Test
    fun test_editing_purchase_return_replaces_pending_and_preserves_unchanged_cleared_receivable_cheques_59() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون برگشت خرید", type = "بانک", currentBalance = 1_000L)
        )

        val pendingSupplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک در انتظار برگشت خرید", type = "تأمین‌کننده")
        )
        val clearedSupplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک وصول‌شده برگشت خرید", type = "تأمین‌کننده")
        )
        val purchaseFundingBankId = repository.saveAccount(
            BankAccount(title = "حساب تأمین فاکتورهای آزمون چک", type = "بانک", currentBalance = 1_000L)
        )
        val purchaseProductId = repository.saveProduct(
            Product(name = "کالای برگشت چک تأمین‌کننده", purchasePrice = 100L, currentStock = 0.0)
        )
        val pendingSourceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-SOURCE-PENDING-59",
                type = "خرید",
                customerId = pendingSupplierId,
                customerName = "تأمین‌کننده چک در انتظار برگشت خرید",
                dateShamsi = "1405/10/28",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 200L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = "کالای برگشت چک تأمین‌کننده",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 200L, bankAccountId = purchaseFundingBankId))
        )
        val pendingSourceLine = repository.getInvoiceWithItemsDirect(pendingSourceId)!!.items.single()
        val pendingReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-PENDING-CHEQUE-59",
                type = "برگشت_خرید",
                customerId = pendingSupplierId,
                customerName = "تأمین‌کننده چک در انتظار برگشت خرید",
                dateShamsi = "1405/10/28",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 30L,
                remainingBalance = 70L,
                paymentMethod = PaymentMethod.CHEQUE,
                status = "قطعی",
                sourceInvoiceId = pendingSourceId
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = pendingSourceLine.productName,
                    quantity = 1.0,
                    unitPrice = pendingSourceLine.unitPrice,
                    totalPrice = 100L,
                    sourceInvoiceItemId = pendingSourceLine.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 30L,
                    trackingNumber = "PR-OLD-59",
                    bankAccountId = bankId,
                    bankAccountTitle = "بانک آزمون",
                    notes = "سررسید: 1405/11/20"
                )
            )
        )
        val oldPendingPayment = repository.getPaymentsForInvoiceDirect(pendingReturnId).single()
        val oldPendingCheque = db.chequeDao().getChequeByIdDirect(oldPendingPayment.chequeId!!)!!
        assertEquals(ChequeType.RECEIVABLE, oldPendingCheque.type)
        assertEquals(ChequeStatus.PENDING, oldPendingCheque.status)
        assertEquals(70L, db.customerDao().getCustomerByIdDirect(pendingSupplierId)!!.currentBalance)
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val pendingInvoice = db.invoiceDao().getInvoiceByIdDirect(pendingReturnId)!!
        repository.saveInvoiceWithItems(
            pendingInvoice.copy(
                subtotal = 80L,
                finalTotal = 80L,
                paidAmount = 25L,
                remainingBalance = 55L,
                notes = "ویرایش برگشت خرید با جایگزینی چک"
            ),
            listOf(
                repository.getInvoiceWithItemsDirect(pendingReturnId)!!.items.single().copy(
                    quantity = 0.8,
                    totalPrice = 80L
                )
            ),
            listOf(
                oldPendingPayment.copy(
                    amount = 25L,
                    trackingNumber = "PR-NEW-59",
                    notes = "سررسید: 1405/11/21"
                )
            )
        )

        val editedPendingPayment = repository.getPaymentsForInvoiceDirect(pendingReturnId).single()
        val editedPendingCheque = db.chequeDao()
            .getChequesForInvoiceDirect("PURCHASE-RETURN-PENDING-CHEQUE-59").single()
        assertNull(db.chequeDao().getChequeByIdDirect(oldPendingCheque.id))
        assertEquals(editedPendingCheque.id, editedPendingPayment.chequeId)
        assertEquals("PR-NEW-59", editedPendingCheque.chequeNumber)
        assertEquals(25L, editedPendingCheque.amount)
        assertEquals(ChequeType.RECEIVABLE, editedPendingCheque.type)
        assertEquals(ChequeStatus.PENDING, editedPendingCheque.status)
        assertEquals(55L, db.customerDao().getCustomerByIdDirect(pendingSupplierId)!!.currentBalance)
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val clearedSourceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-SOURCE-CLEARED-59",
                type = "خرید",
                customerId = clearedSupplierId,
                customerName = "تأمین‌کننده چک وصول‌شده برگشت خرید",
                dateShamsi = "1405/10/28",
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 100L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = "کالای برگشت چک تأمین‌کننده",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            ),
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 100L, bankAccountId = purchaseFundingBankId))
        )
        val clearedSourceLine = repository.getInvoiceWithItemsDirect(clearedSourceId)!!.items.single()
        val clearedReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-CLEARED-CHEQUE-59",
                type = "برگشت_خرید",
                customerId = clearedSupplierId,
                customerName = "تأمین‌کننده چک وصول‌شده برگشت خرید",
                dateShamsi = "1405/10/28",
                subtotal = 50L,
                finalTotal = 50L,
                paidAmount = 20L,
                remainingBalance = 30L,
                paymentMethod = PaymentMethod.CHEQUE,
                status = "قطعی",
                sourceInvoiceId = clearedSourceId
            ),
            listOf(
                InvoiceItem(
                    productId = purchaseProductId,
                    productName = clearedSourceLine.productName,
                    quantity = 0.5,
                    unitPrice = clearedSourceLine.unitPrice,
                    totalPrice = 50L,
                    sourceInvoiceItemId = clearedSourceLine.id
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 20L,
                    trackingNumber = "PR-CLEARED-59",
                    bankAccountId = bankId,
                    bankAccountTitle = "بانک آزمون",
                    notes = "سررسید: 1405/11/22"
                )
            )
        )
        val clearedPayment = repository.getPaymentsForInvoiceDirect(clearedReturnId).single()
        val clearedChequeId = clearedPayment.chequeId!!
        repository.clearCheque(clearedChequeId, bankId, "1405/11/22")
        val bankBalanceAfterClearing = repository.getAccountByIdDirect(bankId)!!.currentBalance
        assertEquals(1_020L, bankBalanceAfterClearing)
        assertEquals(30L, db.customerDao().getCustomerByIdDirect(clearedSupplierId)!!.currentBalance)

        val clearedInvoice = db.invoiceDao().getInvoiceByIdDirect(clearedReturnId)!!
        repository.saveInvoiceWithItems(
            clearedInvoice.copy(notes = "ویرایش توضیحات بدون تغییر چک وصول‌شده"),
            repository.getInvoiceWithItemsDirect(clearedReturnId)!!.items,
            repository.getPaymentsForInvoiceDirect(clearedReturnId)
        )

        val retainedPayment = repository.getPaymentsForInvoiceDirect(clearedReturnId).single()
        val retainedCheque = db.chequeDao().getChequeByIdDirect(clearedChequeId)!!
        assertEquals(clearedPayment.id, retainedPayment.id)
        assertEquals(clearedChequeId, retainedPayment.chequeId)
        assertEquals(ChequeType.RECEIVABLE, retainedCheque.type)
        assertEquals(ChequeStatus.CLEARED, retainedCheque.status)
        assertEquals(20L, retainedCheque.amount)
        assertEquals(bankBalanceAfterClearing, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(30L, db.customerDao().getCustomerByIdDirect(clearedSupplierId)!!.currentBalance)
    }


    @Test
    fun test_editing_sales_mixed_payments_rebuild_ledger_once_62() = runBlocking {
        val cashAccountId = repository.saveAccount(
            BankAccount(title = "حساب نقدی چندپرداخت", type = "صندوق", currentBalance = 1_000L)
        )
        val transferAccountId = repository.saveAccount(
            BankAccount(title = "حساب حواله چندپرداخت", type = "بانک", currentBalance = 2_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری چندپرداخت ویرایشی")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون چندپرداخت",
                purchasePrice = 50L,
                salePrice = 100L,
                currentStock = 10.0
            )
        )

        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALES-MIXED-PAYMENTS-62",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری چندپرداخت ویرایشی",
                dateShamsi = "1405/10/28",
                subtotal = 300L,
                finalTotal = 300L,
                paidAmount = 150L,
                remainingBalance = 150L,
                paymentMethod = PaymentMethod.CASH,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون چندپرداخت",
                    quantity = 3.0,
                    unitPrice = 100L,
                    totalPrice = 300L,
                    purchaseUnitCost = 50L
                )
            ),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100L,
                    bankAccountId = cashAccountId,
                    bankAccountTitle = "حساب نقدی چندپرداخت"
                ),
                InvoicePayment(
                    method = PaymentMethod.TRANSFER,
                    amount = 50L,
                    bankAccountId = transferAccountId,
                    bankAccountTitle = "حساب حواله چندپرداخت",
                    trackingNumber = "MIXED-OLD-62"
                )
            )
        )

        assertEquals(1_100L, repository.getAccountByIdDirect(cashAccountId)!!.currentBalance)
        assertEquals(2_050L, repository.getAccountByIdDirect(transferAccountId)!!.currentBalance)
        assertEquals(150L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(
            2,
            db.transactionDao().getTransactionsForInvoiceDirect("SALES-MIXED-PAYMENTS-62").size
        )

        val original = repository.getInvoiceWithItemsDirect(invoiceId)!!
        repository.saveInvoiceWithItems(
            original.invoice.copy(
                subtotal = 250L,
                finalTotal = 250L,
                paidAmount = 120L,
                remainingBalance = 130L,
                notes = "ویرایش دو روش پرداخت"
            ),
            listOf(
                original.items.single().copy(
                    quantity = 2.5,
                    totalPrice = 250L
                )
            ),
            listOf(
                original.payments.single { it.method == PaymentMethod.CASH }.copy(amount = 70L),
                original.payments.single { it.method == PaymentMethod.TRANSFER }.copy(
                    amount = 50L,
                    trackingNumber = "MIXED-NEW-62"
                )
            )
        )

        val edited = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val editedPayments = edited.payments
        val invoiceTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect("SALES-MIXED-PAYMENTS-62")
        assertEquals(250L, edited.invoice.finalTotal)
        assertEquals(120L, edited.invoice.paidAmount)
        assertEquals(130L, edited.invoice.remainingBalance)
        assertEquals(2, editedPayments.size)
        assertEquals(2, invoiceTransactions.size)
        assertEquals(70L, invoiceTransactions.single {
            it.paymentMethod == PaymentMethod.CASH
        }.amount)
        assertEquals(50L, invoiceTransactions.single {
            it.paymentMethod == PaymentMethod.TRANSFER
        }.amount)
        editedPayments.forEach { payment ->
            val linkedTransaction = db.transactionDao()
                .getTransactionByInvoicePaymentIdDirect(payment.id)
            assertNotNull(linkedTransaction)
            assertEquals("SALES-MIXED-PAYMENTS-62", linkedTransaction!!.referenceInvoiceNumber)
            assertEquals(payment.amount, linkedTransaction.amount)
        }
        assertEquals(1_070L, repository.getAccountByIdDirect(cashAccountId)!!.currentBalance)
        assertEquals(2_050L, repository.getAccountByIdDirect(transferAccountId)!!.currentBalance)
        assertEquals(130L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(7.5, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
    }


    @Test
    fun test_delete_invoice_payment_rejects_ambiguous_legacy_ledger_rows_63() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون تراکنش قدیمی", type = "بانک", currentBalance = 1_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری آزمون تراکنش قدیمی")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-AMBIGUOUS-PAYMENT-63",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری آزمون تراکنش قدیمی",
                dateShamsi = "1405/10/28",
                subtotal = 200L,
                finalTotal = 200L,
                paidAmount = 0L,
                remainingBalance = 200L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )

        val paymentId = repository.addPaymentToInvoice(
            invoiceId = invoiceId,
            payment = InvoicePayment(
                method = PaymentMethod.CASH,
                amount = 50L,
                bankAccountId = bankId,
                bankAccountTitle = "حساب آزمون تراکنش قدیمی",
                trackingNumber = "LEGACY-AMBIG-63"
            )
        )
        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        assertEquals(paymentId, payment.id)
        assertEquals(1_050L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(150L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        val originalTransaction = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(paymentId)!!
        db.transactionDao().deleteTransaction(originalTransaction)
        db.transactionDao().insertTransaction(
            originalTransaction.copy(id = 0L, invoicePaymentId = null)
        )
        db.transactionDao().insertTransaction(
            originalTransaction.copy(id = 0L, invoicePaymentId = null)
        )

        assertEquals(
            2,
            db.transactionDao()
                .getTransactionsForInvoiceDirect("LEGACY-AMBIGUOUS-PAYMENT-63")
                .size
        )
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.deleteInvoicePayment(payment) }
        }

        val retainedPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val retainedInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val retainedTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect("LEGACY-AMBIGUOUS-PAYMENT-63")
        assertEquals(paymentId, retainedPayment.id)
        assertEquals(50L, retainedInvoice.paidAmount)
        assertEquals(150L, retainedInvoice.remainingBalance)
        assertEquals(2, retainedTransactions.size)
        assertTrue(retainedTransactions.all { it.invoicePaymentId == null })
        assertEquals(1_050L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(150L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
    }


    @Test
    fun test_corrupt_cheque_book_ledger_blocks_payment_deletion_and_invoice_edit_atomically() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون دفتر ناسازگار", type = "بانک", currentBalance = 900_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون دفتر ناسازگار", type = "تأمین‌کننده")
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId,
                bankTitle = "بانک آزمون",
                seriesNumber = "CORRUPT-LEDGER-ATOMIC-01",
                startNumber = 9601L,
                endNumber = 9610L,
                totalLeaves = 10
            )
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CORRUPT-LEDGER-INVOICE-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون دفتر ناسازگار",
                dateShamsi = "1405/10/20",
                finalTotal = 300_000L,
                paidAmount = 100_000L,
                remainingBalance = 200_000L,
                paymentMethod = "چک",
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100_000L,
                    trackingNumber = "9601",
                    notes = "سررسید: 1405/11/20 | دسته‌چک: $bookId",
                    bankAccountId = bankId
                )
            )
        )
        val originalInvoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val originalPayment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val originalCheque = db.chequeDao().getChequeByIdDirect(originalPayment.chequeId!!)!!
        val originalSupplierBalance = db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance
        val originalBankBalance = repository.getAccountByIdDirect(bankId)!!.currentBalance

        // Simulate persisted corruption: one issued leaf exists, but usedLeaves says zero.
        val validBook = repository.getChequeBookById(bookId)!!
        db.chequeBookDao().updateChequeBook(validBook.copy(usedLeaves = 0))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteInvoicePayment(originalPayment) }
        }
        assertEquals(originalPayment.id, repository.getPaymentsForInvoiceDirect(invoiceId).single().id)
        assertEquals(originalCheque.id, db.chequeDao().getChequeByIdDirect(originalCheque.id)!!.id)
        assertEquals(originalInvoice.paidAmount, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
        assertEquals(originalSupplierBalance, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(originalBankBalance, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(0, repository.getChequeBookById(bookId)!!.usedLeaves)

        // Repair the fixture, corrupt it again, and prove invoice edit also rolls back
        // every earlier reversal when the cheque-book ledger cannot be trusted.
        db.chequeBookDao().updateChequeBook(validBook)
        db.chequeBookDao().updateChequeBook(validBook.copy(usedLeaves = 0))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    originalInvoice.copy(finalTotal = 350_000L, remainingBalance = 250_000L),
                    emptyList(),
                    listOf(originalPayment)
                )
            }
        }
        assertEquals(originalInvoice.finalTotal, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.finalTotal)
        assertEquals(originalPayment.id, repository.getPaymentsForInvoiceDirect(invoiceId).single().id)
        assertEquals(originalCheque.id, db.chequeDao().getChequeByIdDirect(originalCheque.id)!!.id)
        assertEquals(originalSupplierBalance, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(originalBankBalance, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(0, repository.getChequeBookById(bookId)!!.usedLeaves)
    }


    @Test
    fun test_cheque_book_range_and_leaf_number_are_exact_for_circulation_64(): Unit = runBlocking {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveChequeBook(
                    ChequeBook(
                        bankTitle = "بانک آزمون",
                        seriesNumber = "INVALID-RANGE-64",
                        startNumber = 5001L,
                        endNumber = 5010L,
                        totalLeaves = 9
                    )
                )
            }
        }

        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankTitle = "بانک آزمون",
                seriesNumber = "VALID-RANGE-64",
                startNumber = 5001L,
                endNumber = 5003L,
                totalLeaves = 3
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    Cheque(
                        chequeNumber = "NOT-A-LEAF",
                        amount = 100_000L,
                        bankName = "بانک آزمون",
                        dueDateShamsi = "1405/10/20",
                        type = ChequeType.PAYABLE,
                        chequeBookId = bookId
                    )
                )
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    Cheque(
                        chequeNumber = "5001",
                        amount = 100_000L,
                        bankName = "بانک آزمون",
                        dueDateShamsi = "1405/10/20",
                        type = ChequeType.RECEIVABLE,
                        chequeBookId = bookId
                    )
                )
            }
        }

        assertEquals(0, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertTrue(db.chequeDao().getAllChequesDirect().none { it.chequeBookId == bookId })

        val validChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "۵۰۰۱",
                amount = 100_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.PAYABLE,
                chequeBookId = bookId
            )
        )
        assertEquals(1, repository.getChequeBookById(bookId)!!.usedLeaves)
        assertEquals("۵۰۰۱", db.chequeDao().getChequeByIdDirect(validChequeId)!!.chequeNumber)
    }


    @Test
    fun test_voiding_unused_cheque_book_leaf_is_nonfinancial_and_survives_backup_65(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب دسته‌چک برگ سفید", type = "بانک", currentBalance = 2_500_000L)
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId,
                bankTitle = "بانک آزمون",
                seriesNumber = "VOID-UNUSED-LEAF-65",
                startNumber = 6501L,
                endNumber = 6503L,
                totalLeaves = 3
            )
        )
        val transactionsBefore = db.transactionDao().getAllTransactionsDirect().size
        repository.voidChequeBookLeaf(bookId, 6502L, "برگ سفید مخدوش")

        val updatedBook = repository.getChequeBookById(bookId)!!
        assertEquals("6502", updatedBook.voidedLeafNumbers)
        assertEquals(1, updatedBook.usedLeaves)
        assertEquals(2, updatedBook.remainingLeaves)
        assertEquals(2_500_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(transactionsBefore, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(
            1,
            db.auditLogDao().getAllDirect().count { it.action == "ابطال برگ سفید دسته‌چک" && it.entityId == bookId }
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.voidChequeBookLeaf(bookId, 6502L, "ابطال تکراری") }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    Cheque(
                        chequeNumber = "۶۵۰۲",
                        amount = 100_000L,
                        bankName = "بانک آزمون",
                        dueDateShamsi = "1405/10/20",
                        type = ChequeType.PAYABLE,
                        chequeBookId = bookId
                    )
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteChequeBook(updatedBook) }
        }

        val backupJson = BackupHelper.createBackupJson(repository)
        val backupBook = JSONObject(backupJson)
            .getJSONArray("cheque_books")
            .let { array -> (0 until array.length()).map { array.getJSONObject(it) } }
            .single { it.getLong("id") == bookId }
        assertEquals("6502", backupBook.getString("voidedLeafNumbers"))

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))
            val restoredBook = restoredDb.chequeBookDao().getChequeBookByIdDirect(bookId)!!
            assertEquals("6502", restoredBook.voidedLeafNumbers)
            assertEquals(1, restoredBook.usedLeaves)
        } finally {
            restoredDb.close()
        }
    }


    @Test
    fun test_migration_14_15_marks_legacy_costing_rows_unknown_and_preserves_data() {
        val dbName = "migration_14_15_costing_known_state_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE `inventory_cost_balances` (
                                `productId` INTEGER NOT NULL,
                                `quantity` REAL NOT NULL,
                                `inventoryValue` INTEGER NOT NULL,
                                `averageUnitCost` INTEGER NOT NULL,
                                `lastKnownUnitCost` INTEGER NOT NULL,
                                `updatedAt` INTEGER NOT NULL,
                                PRIMARY KEY(`productId`)
                            )
                        """.trimIndent())
                        db.execSQL("""
                            CREATE TABLE `inventory_cost_movements` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `productId` INTEGER NOT NULL,
                                `sourceKey` TEXT NOT NULL,
                                `sourceType` TEXT NOT NULL,
                                `sourceId` INTEGER NOT NULL,
                                `sourceLineId` INTEGER NOT NULL,
                                `occurredAt` INTEGER NOT NULL,
                                `sequence` INTEGER NOT NULL,
                                `quantityDelta` REAL NOT NULL,
                                `unitCost` INTEGER NOT NULL,
                                `recognizedCost` INTEGER NOT NULL,
                                `costVariance` INTEGER NOT NULL,
                                `resultingQuantity` REAL NOT NULL,
                                `resultingInventoryValue` INTEGER NOT NULL,
                                `averageUnitCost` INTEGER NOT NULL,
                                `lastKnownUnitCost` INTEGER NOT NULL
                            )
                        """.trimIndent())
                        db.execSQL(
                            "INSERT INTO inventory_cost_balances " +
                                "(productId, quantity, inventoryValue, averageUnitCost, lastKnownUnitCost, updatedAt) " +
                                "VALUES (7, 3.5, 875, 250, 250, 123456)"
                        )
                        db.execSQL(
                            "INSERT INTO inventory_cost_movements " +
                                "(id, productId, sourceKey, sourceType, sourceId, sourceLineId, occurredAt, sequence, " +
                                "quantityDelta, unitCost, recognizedCost, costVariance, resultingQuantity, " +
                                "resultingInventoryValue, averageUnitCost, lastKnownUnitCost) " +
                                "VALUES (11, 7, 'legacy-sale-11', 'SALE', 21, 31, 123400, 2, -1.0, 250, 250, 0, 2.5, 625, 250, 250)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_14_15.migrate(sqliteDb)

            val expectedDefaults = mapOf(
                "hasKnownUnitCost" to "0",
                "unitCostKnown" to "0",
                "recognizedCostKnown" to "0",
                "costVarianceKnown" to "0"
            )
            val tableColumns = mapOf(
                "inventory_cost_balances" to setOf("hasKnownUnitCost"),
                "inventory_cost_movements" to setOf("unitCostKnown", "recognizedCostKnown", "costVarianceKnown")
            )
            tableColumns.forEach { (table, expectedColumns) ->
                val found = mutableMapOf<String, Pair<Int, String?>>()
                sqliteDb.query("PRAGMA table_info(`$table`)").use { cursor ->
                    val nameIndex = cursor.getColumnIndex("name")
                    val notNullIndex = cursor.getColumnIndex("notnull")
                    val defaultIndex = cursor.getColumnIndex("dflt_value")
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIndex)
                        if (name in expectedColumns) {
                            found[name] = cursor.getInt(notNullIndex) to cursor.getString(defaultIndex)
                        }
                    }
                }
                assertEquals(expectedColumns, found.keys)
                expectedColumns.forEach { column ->
                    assertEquals(1, found[column]!!.first)
                    assertEquals(expectedDefaults[column], found[column]!!.second)
                }
            }

            sqliteDb.query(
                "SELECT productId, quantity, inventoryValue, averageUnitCost, lastKnownUnitCost, updatedAt, hasKnownUnitCost " +
                    "FROM inventory_cost_balances WHERE productId = 7"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(7L, cursor.getLong(0))
                assertEquals(3.5, cursor.getDouble(1), 0.0001)
                assertEquals(875L, cursor.getLong(2))
                assertEquals(250L, cursor.getLong(3))
                assertEquals(250L, cursor.getLong(4))
                assertEquals(123456L, cursor.getLong(5))
                assertEquals(0, cursor.getInt(6))
            }

            sqliteDb.query(
                "SELECT id, productId, sourceKey, quantityDelta, recognizedCost, resultingQuantity, " +
                    "resultingInventoryValue, unitCostKnown, recognizedCostKnown, costVarianceKnown " +
                    "FROM inventory_cost_movements WHERE id = 11"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(11L, cursor.getLong(0))
                assertEquals(7L, cursor.getLong(1))
                assertEquals("legacy-sale-11", cursor.getString(2))
                assertEquals(-1.0, cursor.getDouble(3), 0.0001)
                assertEquals(250L, cursor.getLong(4))
                assertEquals(2.5, cursor.getDouble(5), 0.0001)
                assertEquals(625L, cursor.getLong(6))
                assertEquals(0, cursor.getInt(7))
                assertEquals(0, cursor.getInt(8))
                assertEquals(0, cursor.getInt(9))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }


    @Test
    fun test_migration_12_13_adds_default_voided_cheque_book_leaf_register() {
        val dbName = "migration_12_13_cheque_book_leaf_register_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(12) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE `cheque_books` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `bankAccountId` INTEGER,
                                `bankTitle` TEXT NOT NULL,
                                `seriesNumber` TEXT NOT NULL,
                                `startNumber` INTEGER NOT NULL,
                                `endNumber` INTEGER NOT NULL,
                                `totalLeaves` INTEGER NOT NULL,
                                `usedLeaves` INTEGER NOT NULL,
                                `issueDateShamsi` TEXT NOT NULL,
                                `notes` TEXT NOT NULL,
                                `isActive` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO `cheque_books` (id, bankTitle, seriesNumber, startNumber, endNumber, totalLeaves, usedLeaves, issueDateShamsi, notes, isActive) " +
                                "VALUES (1, 'بانک آزمون', 'MIGRATION-12-13', 1, 3, 3, 0, '', '', 1)"
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_12_13.migrate(sqliteDb)
            sqliteDb.query("PRAGMA table_info(`cheque_books`)").use { cursor ->
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("name")) == "voidedLeafNumbers") {
                        found = true
                        assertEquals(1, cursor.getInt(cursor.getColumnIndex("notnull")))
                        assertEquals("''", cursor.getString(cursor.getColumnIndex("dflt_value")))
                    }
                }
                assertTrue(found)
            }
            sqliteDb.query("SELECT voidedLeafNumbers FROM `cheque_books` WHERE id = 1").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("", cursor.getString(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }


    @Test
    fun test_customer_invoice_statement_keeps_cheque_settlement_and_reversal_history_67() {
        val events = listOf(
            FinancialTransaction(
                id = 12L,
                type = "برگشت_وصول_چک",
                amount = 100L,
                paymentMethod = PaymentMethod.CHEQUE,
                referenceInvoiceNumber = "SALE-CHEQUE-HISTORY-67",
                timestamp = 300L
            ),
            FinancialTransaction(
                id = 11L,
                type = "دریافت_از_مشتری",
                amount = 100L,
                paymentMethod = PaymentMethod.CHEQUE,
                referenceInvoiceNumber = "SALE-CHEQUE-HISTORY-67",
                timestamp = 200L
            ),
            FinancialTransaction(
                id = 13L,
                type = "دریافت_از_مشتری",
                amount = 50L,
                paymentMethod = PaymentMethod.CASH,
                referenceInvoiceNumber = "SALE-CHEQUE-HISTORY-67",
                timestamp = 250L
            ),
            FinancialTransaction(
                id = 14L,
                type = "هزینه",
                amount = 25L,
                paymentMethod = PaymentMethod.CHEQUE,
                referenceInvoiceNumber = "SALE-CHEQUE-HISTORY-67",
                timestamp = 275L
            )
        )

        val history = BusinessRepository.filterInvoiceChequeHistoryTransactions(events)

        assertEquals(listOf(11L, 12L), history.map { it.id })
        assertEquals(listOf("دریافت_از_مشتری", "برگشت_وصول_چک"), history.map { it.type })
        assertEquals(2, history.size)
    }


    @Test
    fun test_purchase_return_is_linked_prorated_and_cannot_exceed_original_quantity(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده مرجوعی", type = "تأمین‌کننده"))
        val bankId = repository.saveAccount(BankAccount(title = "صندوق برگشت خرید", type = "صندوق"))
        val productId = repository.saveProduct(Product(name = "کالای خریداری‌شده", purchasePrice = 1_000L, currentStock = 0.0))

        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-SOURCE-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده مرجوعی",
                dateShamsi = "1405/10/01",
                subtotal = 4_000L,
                finalTotal = 4_000L,
                remainingBalance = 4_000L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای خریداری‌شده",
                    quantity = 4.0,
                    unitPrice = 1_000L,
                    totalPrice = 4_000L
                )
            )
        )
        val sourceLine = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)

        val partialReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-PARTIAL-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده مرجوعی",
                dateShamsi = "1405/10/02",
                sourceInvoiceId = purchaseId,
                subtotal = 1_000L,
                finalTotal = 1_000L,
                paidAmount = 600L,
                remainingBalance = 400L,
                paymentMethod = PaymentMethod.CASH
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourceLine.productName,
                    unit = sourceLine.unit,
                    quantity = 1.0,
                    unitPrice = sourceLine.unitPrice,
                    totalPrice = 1_000L,
                    sourceInvoiceItemId = sourceLine.id
                )
            ),
            listOf(
                InvoicePayment(
                    invoiceNumber = "PURCHASE-RETURN-PARTIAL-01",
                    method = PaymentMethod.CASH,
                    amount = 600L,
                    bankAccountId = bankId,
                    bankAccountTitle = "صندوق برگشت خرید"
                )
            )
        )

        val savedReturn = repository.getInvoiceWithItemsDirect(partialReturnId)!!
        assertEquals(purchaseId, savedReturn.invoice.sourceInvoiceId)
        assertEquals(sourceLine.id, savedReturn.items.single().sourceInvoiceItemId)
        assertEquals(3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(600L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-3_600L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(
            1,
            db.transactionDao().getTransactionsForInvoiceDirect("PURCHASE-RETURN-PARTIAL-01")
                .count { it.type == "دریافت_از_تأمین_کننده" && it.amount == 600L }
        )

        val originalPurchase = repository.getInvoiceWithItemsDirect(purchaseId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(originalPurchase.invoice, originalPurchase.items, originalPurchase.payments)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.cancelInvoice(originalPurchase.invoice) }
        }

        val fullReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-FULL-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده مرجوعی",
                dateShamsi = "1405/10/03",
                sourceInvoiceId = purchaseId,
                subtotal = 3_000L,
                finalTotal = 3_000L,
                paidAmount = 3_000L,
                remainingBalance = 0L,
                paymentMethod = PaymentMethod.CHEQUE
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourceLine.productName,
                    unit = sourceLine.unit,
                    quantity = 3.0,
                    unitPrice = sourceLine.unitPrice,
                    totalPrice = 3_000L,
                    sourceInvoiceItemId = sourceLine.id
                )
            ),
            listOf(
                InvoicePayment(
                    invoiceNumber = "PURCHASE-RETURN-FULL-01",
                    method = PaymentMethod.CHEQUE,
                    amount = 3_000L,
                    bankAccountId = bankId,
                    bankAccountTitle = "بانک برگشت از خرید",
                    trackingNumber = "PR-CHK-01",
                    notes = "بانک: بانک برگشت از خرید | صادرکننده: تأمین‌کننده مرجوعی | سررسید: 1405/10/30"
                )
            )
        )
        val fullReturnCheque = db.chequeDao().getChequesForInvoiceDirect("PURCHASE-RETURN-FULL-01").single()
        assertEquals(ChequeType.RECEIVABLE, fullReturnCheque.type)
        assertEquals(ChequeStatus.PENDING, fullReturnCheque.status)
        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(600L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        repository.clearCheque(fullReturnCheque.id, bankId, "1405/10/04")
        assertEquals(3_600L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val invalidExcessReturn = Invoice(
            invoiceNumber = "PURCHASE-RETURN-EXCESS-01",
            type = "برگشت_خرید",
            customerId = supplierId,
            customerName = "تأمین‌کننده مرجوعی",
            dateShamsi = "1405/10/03",
            sourceInvoiceId = purchaseId,
            subtotal = 4_000L,
            finalTotal = 4_000L,
            remainingBalance = 4_000L
        )
        val excessItems = listOf(
            InvoiceItem(
                productId = productId,
                productName = sourceLine.productName,
                unit = sourceLine.unit,
                quantity = 4.0,
                unitPrice = sourceLine.unitPrice,
                totalPrice = 4_000L,
                sourceInvoiceItemId = sourceLine.id
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(invalidExcessReturn, excessItems) }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-RETURN-EXCESS-01"))
        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(ChequeStatus.CLEARED, db.chequeDao().getChequesForInvoiceDirect("PURCHASE-RETURN-FULL-01").single().status)
    }

    @Test
    fun test_purchase_return_rejects_wrong_supplier_and_unlinked_source_line(): Unit = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده اصلی", type = "تأمین‌کننده"))
        val otherSupplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده دیگر", type = "تأمین‌کننده"))
        val productId = repository.saveProduct(Product(name = "کالای کنترل ارتباط", purchasePrice = 500L, currentStock = 0.0))
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-SOURCE-02",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده اصلی",
                dateShamsi = "1405/10/01",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                remainingBalance = 1_000L
            ),
            listOf(InvoiceItem(productId = productId, productName = "کالای کنترل ارتباط", quantity = 2.0, unitPrice = 500L, totalPrice = 1_000L))
        )
        val sourceLine = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()

        val wrongSupplierReturn = Invoice(
            invoiceNumber = "PURCHASE-RETURN-WRONG-SUPPLIER",
            type = "برگشت_خرید",
            customerId = otherSupplierId,
            customerName = "تأمین‌کننده دیگر",
            dateShamsi = "1405/10/02",
            sourceInvoiceId = purchaseId,
            subtotal = 500L,
            finalTotal = 500L,
            remainingBalance = 500L
        )
        val linkedItem = InvoiceItem(
            productId = productId,
            productName = sourceLine.productName,
            quantity = 1.0,
            unitPrice = 500L,
            totalPrice = 500L,
            sourceInvoiceItemId = sourceLine.id
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(wrongSupplierReturn, listOf(linkedItem)) }
        }

        val unlinkedReturn = wrongSupplierReturn.copy(
            invoiceNumber = "PURCHASE-RETURN-UNLINKED",
            customerId = supplierId,
            customerName = "تأمین‌کننده اصلی"
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveInvoiceWithItems(unlinkedReturn, listOf(linkedItem.copy(sourceInvoiceItemId = null))) }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-RETURN-WRONG-SUPPLIER"))
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-RETURN-UNLINKED"))
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
    }



    @Test
    fun test_custom_persian_report_date_range_is_inclusive_and_rejects_invalid_or_reversed_dates() {
        val today = PersianDateHelper.getTodayPersianString()
        val timestamp = System.currentTimeMillis()
        assertTrue(com.example.ui.viewmodel.matchesCustomPersianDateRange(timestamp, today, today))
        assertTrue(com.example.ui.viewmodel.matchesCustomPersianDateRange(timestamp, "۱۴۰۰/۰۱/۰۱", today))
        assertFalse(com.example.ui.viewmodel.matchesCustomPersianDateRange(timestamp, today, "۱۴۰۰/۰۱/۰۱"))
        assertFalse(com.example.ui.viewmodel.matchesCustomPersianDateRange(timestamp, "۱۴۰۵/۱۰/۳۱", today))
        assertFalse(com.example.ui.viewmodel.matchesCustomPersianDateRange(timestamp, "", today))
    }


    @Test
    fun test_manual_customer_receipt_requires_valid_customer_and_updates_customer_and_bank_balances() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری دریافت مستقیم", type = "مشتری", currentBalance = 1_000L)
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "صندوق دریافت مستقیم", type = "صندوق", currentBalance = 100L)
        )

        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 300L,
                customerId = customerId,
                customerName = "مشتری دریافت مستقیم",
                bankAccountId = bankId,
                bankAccountName = "صندوق دریافت مستقیم",
                dateShamsi = "1405/09/05"
            )
        )

        assertEquals(700L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(400L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, db.transactionDao().getTransactionsForCustomer(customerId).first().size)

        val beforeRejectedReceipt = repository.getAccountByIdDirect(bankId)!!.currentBalance
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "دریافت_از_مشتری",
                        amount = 50L,
                        bankAccountId = bankId,
                        bankAccountName = "صندوق دریافت مستقیم"
                    )
                )
            }
        }
        assertEquals(beforeRejectedReceipt, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(1, db.transactionDao().getTransactionsForCustomer(customerId).first().size)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "دریافت_از_مشتری",
                        amount = 50L,
                        customerId = customerId,
                        customerName = "مشتری دریافت مستقیم"
                    )
                )
            }
        }
        assertEquals(700L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(400L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }


    @Test
    fun test_manual_supplier_payment_requires_supplier_and_reduces_supplier_debt_and_bank_balance_atomically() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده پرداخت مستقیم", type = "تأمین‌کننده", currentBalance = -1_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری نامعتبر برای پرداخت", type = "مشتری", currentBalance = 500L)
        )
        val invalidPartyId = repository.saveCustomer(
            Customer(name = "طرف حساب با نوع نامعتبر", type = "نامشخص", currentBalance = 250L)
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "صندوق پرداخت مستقیم", type = "صندوق", currentBalance = 800L)
        )

        repository.recordTransaction(
            FinancialTransaction(
                type = "پرداخت_به_تأمین_کننده",
                amount = 300L,
                customerId = supplierId,
                customerName = "تأمین‌کننده پرداخت مستقیم",
                bankAccountId = bankId,
                bankAccountName = "صندوق پرداخت مستقیم",
                dateShamsi = "1405/09/06"
            )
        )

        assertEquals(-700L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(500L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        val supplierStatementTransactions =
            db.transactionDao().getTransactionsForCustomer(supplierId).first()
        assertEquals(1, supplierStatementTransactions.size)
        assertEquals("پرداخت_به_تأمین_کننده", supplierStatementTransactions.single().type)
        assertEquals(300L, supplierStatementTransactions.single().amount)
        assertEquals(
            1,
            BusinessRepository.filterDirectCustomerTransactions(
                emptyList(),
                supplierStatementTransactions
            ).size
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = 100L,
                        customerId = customerId,
                        customerName = "مشتری نامعتبر برای پرداخت",
                        bankAccountId = bankId
                    )
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = 100L,
                        bankAccountId = bankId
                    )
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = 100L,
                        customerId = supplierId,
                        customerName = "تأمین‌کننده پرداخت مستقیم"
                    )
                )
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = 100L,
                        customerId = invalidPartyId,
                        bankAccountId = bankId
                    )
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "دریافت_از_مشتری",
                        amount = 100L,
                        customerId = invalidPartyId,
                        bankAccountId = bankId
                    )
                )
            }
        }

        assertEquals(-700L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(500L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(500L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(250L, db.customerDao().getCustomerByIdDirect(invalidPartyId)!!.currentBalance)
        assertEquals(
            1,
            db.transactionDao().getTransactionsForCustomer(supplierId).first().size
        )
        assertEquals(
            0,
            db.transactionDao().getTransactionsForCustomer(invalidPartyId).first().size
        )
    }

    @Test
    fun test_manual_receipt_and_supplier_payment_roll_back_all_effects_on_party_balance_overflow(): Unit = runBlocking {
        val receiptCustomerId = repository.saveCustomer(
            Customer(name = "مشتری با مانده حداقل", type = "مشتری", currentBalance = Long.MIN_VALUE)
        )
        val receiptAccountId = repository.saveAccount(
            BankAccount(title = "صندوق دریافت اتمیک", currentBalance = 100L)
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "دریافت_از_مشتری",
                        amount = 1L,
                        customerId = receiptCustomerId,
                        customerName = "مشتری با مانده حداقل",
                        bankAccountId = receiptAccountId,
                        bankAccountName = "صندوق دریافت اتمیک"
                    )
                )
            }
        }
        assertEquals(Long.MIN_VALUE, db.customerDao().getCustomerByIdDirect(receiptCustomerId)!!.currentBalance)
        assertEquals(100L, repository.getAccountByIdDirect(receiptAccountId)!!.currentBalance)
        assertTrue(db.transactionDao().getTransactionsForCustomer(receiptCustomerId).first().isEmpty())

        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده با مانده حداکثر", type = "تأمین‌کننده", currentBalance = Long.MAX_VALUE)
        )
        val paymentAccountId = repository.saveAccount(
            BankAccount(title = "صندوق پرداخت اتمیک", currentBalance = 200L)
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = 1L,
                        customerId = supplierId,
                        customerName = "تأمین‌کننده با مانده حداکثر",
                        bankAccountId = paymentAccountId,
                        bankAccountName = "صندوق پرداخت اتمیک"
                    )
                )
            }
        }
        assertEquals(Long.MAX_VALUE, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(200L, repository.getAccountByIdDirect(paymentAccountId)!!.currentBalance)
        assertTrue(db.transactionDao().getTransactionsForCustomer(supplierId).first().isEmpty())
    }

    @Test
    fun test_sales_return_preserves_unknown_historical_cost_instead_of_current_product_price(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری برگشت با بهای نامعلوم", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای دارای بهای تاریخی نامعلوم", purchasePrice = 999L, currentStock = 0.0)
        )
        // Simulate a legacy finalized sale whose line has no historical cost snapshot.
        val sourceSaleId = db.invoiceDao().insertInvoice(
            Invoice(
                invoiceNumber = "LEGACY-SALE-UNKNOWN-COST-RET-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری برگشت با بهای نامعلوم",
                dateShamsi = "1405/10/27",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            )
        )
        db.invoiceDao().insertInvoiceItems(
            listOf(
                InvoiceItem(
                    invoiceId = sourceSaleId,
                    productId = productId,
                    productName = "کالای دارای بهای تاریخی نامعلوم",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = null
                )
            )
        )
        val sourceItem = db.invoiceDao().getItemsForInvoiceDirect(sourceSaleId).single()

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-LEGACY-UNKNOWN-COST-01",
                type = "برگشت_فروش",
                customerId = customerId,
                customerName = "مشتری برگشت با بهای نامعلوم",
                dateShamsi = "1405/10/28",
                subtotal = 100L,
                finalTotal = 100L,
                sourceInvoiceId = sourceSaleId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای دارای بهای تاریخی نامعلوم",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourceItem.id
                )
            )
        )

        val savedReturn = repository.getInvoiceWithItemsDirect(returnId)!!
        assertNull("برگشت باید بهای تاریخی نامعلوم را از فاکتور اصلی حفظ کند", savedReturn.items.single().purchaseUnitCost)

        val profit = calculateGrossProfit(
            listOf(savedReturn.invoice),
            savedReturn.items
        )
        assertFalse(profit.isComplete)
        assertEquals(1, profit.unknownCostLineCount)
    }


    private suspend fun createInventoryCostBackupForTest(): String {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمایشی دفتر بهای پشتیبان", currentStock = 6.0)
        )
        val applied = MovingAverageCosting.replay(
            listOf(
                MovingAverageCosting.Event(
                    "backup-opening", 100L, 0L,
                    MovingAverageCosting.EventKind.OPENING, 4.0, 125L
                ),
                MovingAverageCosting.Event(
                    "backup-receipt", 200L, 0L,
                    MovingAverageCosting.EventKind.RECEIPT, 2.0, 175L
                )
            )
        )
        val movements = applied.mapIndexed { index, item ->
            InventoryCostMapper.toMovement(
                productId = productId,
                applied = item,
                sourceId = 700L + index,
                sourceLineId = 900L + index
            )
        }
        db.inventoryCostDao().insertMovements(movements)
        db.inventoryCostDao().upsertBalance(
            InventoryCostMapper.toBalance(productId, applied.last().state, updatedAt = 300L)
        )
        return BackupHelper.createBackupJson(repository)
    }

    @Test
    fun test_migration_18_19_adds_unknown_cost_snapshot_to_legacy_invoice_items() {
        val dbName = "migration_18_19_invoice_cost_snapshot_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE invoice_items (
                                id INTEGER PRIMARY KEY NOT NULL,
                                invoiceId INTEGER NOT NULL,
                                productId INTEGER NOT NULL,
                                productName TEXT NOT NULL,
                                unit TEXT NOT NULL,
                                quantity REAL NOT NULL,
                                unitPrice INTEGER NOT NULL,
                                discount INTEGER NOT NULL,
                                totalPrice INTEGER NOT NULL,
                                purchaseUnitCost INTEGER,
                                sourceInvoiceItemId INTEGER
                            )
                        """.trimIndent())
                        db.execSQL("""
                            INSERT INTO invoice_items (
                                id, invoiceId, productId, productName, unit, quantity,
                                unitPrice, discount, totalPrice, purchaseUnitCost, sourceInvoiceItemId
                            ) VALUES (1, 2, 3, 'کالای قدیمی', 'عدد', 2.0, 500, 0, 1000, 300, NULL)
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_18_19.migrate(sqliteDb)
            sqliteDb.query(
                "SELECT recognizedCost, recognizedCostKnown FROM invoice_items WHERE id = 1"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.isNull(0))
                assertEquals(0, cursor.getInt(1))
            }
            val columns = mutableMapOf<String, Pair<Int, String?>>()
            sqliteDb.query("PRAGMA table_info(invoice_items)").use { cursor ->
                val nameIndex = cursor.getColumnIndex("name")
                val notNullIndex = cursor.getColumnIndex("notnull")
                val defaultIndex = cursor.getColumnIndex("dflt_value")
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex)
                    if (name == "recognizedCost" || name == "recognizedCostKnown") {
                        columns[name] = cursor.getInt(notNullIndex) to cursor.getString(defaultIndex)
                    }
                }
            }
            assertEquals(2, columns.size)
            assertEquals(0, columns["recognizedCost"]!!.first)
            assertEquals(1, columns["recognizedCostKnown"]!!.first)
            assertEquals("0", columns["recognizedCostKnown"]!!.second)
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun test_invoice_item_recognized_cost_snapshot_survives_backup_restore() = runBlocking {
        val productId = repository.saveProduct(Product(name = "کالای آزمون بهای فروش", currentStock = 0.0))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-SNAPSHOT-BACKUP-1",
                type = "فروش",
                status = "پیش‌نویس",
                subtotal = 1500L,
                finalTotal = 1500L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای فروش",
                    quantity = 2.0,
                    unitPrice = 500L,
                    totalPrice = 1000L,
                    recognizedCost = 640L,
                    recognizedCostKnown = true
                ),
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای فروش",
                    quantity = 1.0,
                    unitPrice = 500L,
                    totalPrice = 500L,
                    recognizedCost = null,
                    recognizedCostKnown = false
                )
            )
        )
        val backupJson = BackupHelper.createBackupJson(repository)
        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, targetRepository))
            val restored = targetDb.invoiceDao().getItemsForInvoiceDirect(invoiceId)
            assertEquals(2, restored.size)
            assertEquals(640L, restored[0].recognizedCost)
            assertTrue(restored[0].recognizedCostKnown)
            assertNull(restored[1].recognizedCost)
            assertFalse(restored[1].recognizedCostKnown)
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_round_trip_restores_inventory_cost_ledger_and_is_idempotent() = runBlocking {
        val backupJson = createInventoryCostBackupForTest()
        val sourceMovements = db.inventoryCostDao().getAllMovements()
        val sourceBalances = db.inventoryCostDao().getAllBalances()

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, targetRepository))

            val restoredMovements = targetDb.inventoryCostDao().getAllMovements()
            val restoredBalances = targetDb.inventoryCostDao().getAllBalances()
            assertEquals(
                sourceMovements.map { it.copy(id = 0L) },
                restoredMovements.map { it.copy(id = 0L) }
            )
            assertEquals(sourceBalances, restoredBalances)

            // Restoring the same complete backup again must not duplicate ledger events.
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, targetRepository))
            assertEquals(
                sourceMovements.size,
                targetDb.inventoryCostDao().getAllMovements().size
            )
            assertEquals(sourceBalances, targetDb.inventoryCostDao().getAllBalances())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_corrupted_cost_balance_atomically() = runBlocking {
        val root = JSONObject(createInventoryCostBackupForTest())
        root.getJSONArray("inventory_cost_balances")
            .getJSONObject(0)
            .put("quantity", 999.0)

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertFalse(BackupHelper.restoreBackupFromJson(root.toString(), targetRepository))
            // The product is restored before the ledger is checked; the outer transaction
            // must roll it back when the ledger checkpoint fails replay validation.
            assertTrue(targetDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllMovements().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllBalances().isEmpty())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_cost_ledger_that_disagrees_with_physical_stock_atomically() = runBlocking {
        val root = JSONObject(createInventoryCostBackupForTest())
        root.getJSONArray("products")
            .getJSONObject(0)
            .put("currentStock", 5.0)

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertFalse(BackupHelper.restoreBackupFromJson(root.toString(), targetRepository))
            // A mismatch must abort the complete restore, including the product row.
            assertTrue(targetDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllMovements().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllBalances().isEmpty())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_mismatched_cost_balance_and_movement_products_atomically() = runBlocking {
        val root = JSONObject(createInventoryCostBackupForTest())
        val movements = root.getJSONArray("inventory_cost_movements")
        movements.getJSONObject(0).put(
            "productId",
            movements.getJSONObject(0).getLong("productId") + 10_000L
        )

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertFalse(BackupHelper.restoreBackupFromJson(root.toString(), targetRepository))
            assertTrue(targetDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllMovements().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllBalances().isEmpty())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_manual_cost_event_without_matching_stock_movement_atomically() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون اتصال گردش دستی", currentStock = 0.0)
        )
        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = 2.0,
            type = "ورود_دستی",
            reason = "ورود آزمایشی بدون فاکتور"
        )
        val root = JSONObject(BackupHelper.createBackupJson(repository))
        assertTrue(root.getJSONArray("stock_movements").length() > 0)
        assertTrue(root.getJSONArray("inventory_cost_movements").length() > 0)
        root.put("stock_movements", JSONArray())

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertFalse(BackupHelper.restoreBackupFromJson(root.toString(), targetRepository))
            assertTrue(targetDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(targetDb.stockDao().getAllMovementsDirect().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllMovements().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllBalances().isEmpty())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_manual_stock_movement_with_inconsistent_balance_atomically() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون مانده گردش دستی", currentStock = 0.0)
        )
        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = 2.0,
            type = "ورود_دستی",
            reason = "ورود آزمایشی"
        )
        val root = JSONObject(BackupHelper.createBackupJson(repository))
        val stockMovement = root.getJSONArray("stock_movements").getJSONObject(0)
        stockMovement.put("newStock", stockMovement.getDouble("newStock") + 1.0)

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertFalse(BackupHelper.restoreBackupFromJson(root.toString(), targetRepository))
            assertTrue(targetDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(targetDb.stockDao().getAllMovementsDirect().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllMovements().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllBalances().isEmpty())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_manual_stock_movement_with_wrong_operation_type_atomically() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون نوع گردش دستی", currentStock = 0.0)
        )
        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = 2.0,
            type = "ورود_دستی",
            reason = "ورود آزمایشی"
        )
        val root = JSONObject(BackupHelper.createBackupJson(repository))
        root.getJSONArray("stock_movements").getJSONObject(0).put("type", "ضایعات")

        val targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val targetRepository = BusinessRepository(targetDb)
            assertFalse(BackupHelper.restoreBackupFromJson(root.toString(), targetRepository))
            assertTrue(targetDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(targetDb.stockDao().getAllMovementsDirect().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllMovements().isEmpty())
            assertTrue(targetDb.inventoryCostDao().getAllBalances().isEmpty())
        } finally {
            targetDb.close()
        }
    }

    @Test
    fun test_legacy_v4_backup_without_costing_ledger_remains_restorable() = runBlocking {
        val legacyBackup = JSONObject()
            .put("version", 4)
            .put("schemaVersion", 4)
            .toString()

        assertTrue(BackupHelper.restoreBackupFromJson(legacyBackup, repository))
        assertTrue(db.inventoryCostDao().getAllMovements().isEmpty())
        assertTrue(db.inventoryCostDao().getAllBalances().isEmpty())
    }


    @Test
    fun test_exact_purchase_line_total_drives_fractional_sale_cost_snapshots() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون بهای کل اعشاری", currentStock = 0.0)
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-EXACT-PURCHASE-01",
                type = "خرید",
                subtotal = 100L,
                finalTotal = 100L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای کل اعشاری",
                    quantity = 0.3,
                    unitPrice = 334L,
                    totalPrice = 100L
                )
            )
        )
        val purchaseMovement = db.inventoryCostDao().getMovementsForProduct(productId)
            .single { it.sourceType == MovingAverageCosting.EventKind.RECEIPT.name }
        assertEquals(100L, purchaseMovement.totalCost)

        val firstSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-EXACT-SALE-01",
                type = "فروش",
                subtotal = 100L,
                finalTotal = 100L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای کل اعشاری",
                    quantity = 0.1,
                    unitPrice = 1_000L,
                    totalPrice = 100L
                )
            )
        )
        val secondSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-EXACT-SALE-02",
                type = "فروش",
                subtotal = 200L,
                finalTotal = 200L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای کل اعشاری",
                    quantity = 0.2,
                    unitPrice = 1_000L,
                    totalPrice = 200L
                )
            )
        )

        val firstCost = db.invoiceDao().getItemsForInvoiceDirect(firstSaleId).single()
        val secondCost = db.invoiceDao().getItemsForInvoiceDirect(secondSaleId).single()
        assertEquals(33L, firstCost.recognizedCost)
        assertTrue(firstCost.recognizedCostKnown)
        assertEquals(67L, secondCost.recognizedCost)
        assertTrue(secondCost.recognizedCostKnown)
        assertEquals(100L, firstCost.recognizedCost!! + secondCost.recognizedCost!!)
        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)
        assertEquals(0L, db.inventoryCostDao().getBalance(productId)!!.inventoryValue)
    }

    @Test
    fun test_editing_earlier_purchase_replays_later_sale_cost_snapshot() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون بازپخش بهای خرید", currentStock = 0.0)
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-REPLAY-PURCHASE-01",
                type = "خرید",
                subtotal = 200L,
                finalTotal = 200L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بازپخش بهای خرید",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-REPLAY-SALE-01",
                type = "فروش",
                subtotal = 200L,
                finalTotal = 200L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بازپخش بهای خرید",
                    quantity = 1.0,
                    unitPrice = 200L,
                    totalPrice = 200L
                )
            )
        )
        assertEquals(100L, db.invoiceDao().getItemsForInvoiceDirect(saleId).single().recognizedCost)

        val originalPurchase = db.invoiceDao().getInvoiceByIdDirect(purchaseId)!!
        val originalLine = db.invoiceDao().getItemsForInvoiceDirect(purchaseId).single()
        repository.saveInvoiceWithItems(
            originalPurchase.copy(subtotal = 300L, finalTotal = 300L),
            listOf(originalLine.copy(unitPrice = 150L, totalPrice = 300L))
        )

        val revisedSaleLine = db.invoiceDao().getItemsForInvoiceDirect(saleId).single()
        assertEquals(150L, revisedSaleLine.recognizedCost)
        assertTrue(revisedSaleLine.recognizedCostKnown)
        val balance = db.inventoryCostDao().getBalance(productId)!!
        assertEquals(1.0, balance.quantity, 0.000001)
        assertEquals(150L, balance.inventoryValue)
    }

    @Test
    fun test_partial_sales_returns_reverse_exact_original_recognized_cost() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون برگشت بهای دقیق", currentStock = 0.0)
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-RETURN-PURCHASE-01",
                type = "خرید",
                subtotal = 101L,
                finalTotal = 101L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت بهای دقیق",
                    quantity = 1.0,
                    unitPrice = 101L,
                    totalPrice = 101L
                )
            )
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-RETURN-SALE-01",
                type = "فروش",
                subtotal = 1_000L,
                finalTotal = 1_000L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت بهای دقیق",
                    quantity = 1.0,
                    unitPrice = 1_000L,
                    totalPrice = 1_000L
                )
            )
        )
        val sourceLine = db.invoiceDao().getItemsForInvoiceDirect(saleId).single()
        assertEquals(101L, sourceLine.recognizedCost)

        val firstReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-RETURN-01",
                type = "برگشت_فروش",
                subtotal = 300L,
                finalTotal = 300L,
                sourceInvoiceId = saleId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourceLine.productName,
                    quantity = 0.3,
                    unitPrice = 1_000L,
                    totalPrice = 300L,
                    sourceInvoiceItemId = sourceLine.id
                )
            )
        )
        val secondReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-RETURN-02",
                type = "برگشت_فروش",
                subtotal = 700L,
                finalTotal = 700L,
                sourceInvoiceId = saleId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourceLine.productName,
                    quantity = 0.7,
                    unitPrice = 1_000L,
                    totalPrice = 700L,
                    sourceInvoiceItemId = sourceLine.id
                )
            )
        )

        val firstReturnCost = db.invoiceDao().getItemsForInvoiceDirect(firstReturnId).single()
        val secondReturnCost = db.invoiceDao().getItemsForInvoiceDirect(secondReturnId).single()
        assertEquals(30L, firstReturnCost.recognizedCost)
        assertEquals(71L, secondReturnCost.recognizedCost)
        assertTrue(firstReturnCost.recognizedCostKnown)
        assertTrue(secondReturnCost.recognizedCostKnown)
        assertEquals(101L, firstReturnCost.recognizedCost!! + secondReturnCost.recognizedCost!!)
        assertEquals(1.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)
        assertEquals(101L, db.inventoryCostDao().getBalance(productId)!!.inventoryValue)
    }



    @Test
    fun test_editing_earlier_purchase_keeps_original_timestamp_and_later_sale_cost_order() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون حفظ ترتیب زمانی", currentStock = 0.0)
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-TIMESTAMP-PURCHASE",
                type = "خرید",
                timestamp = 1_000L,
                subtotal = 200L,
                finalTotal = 200L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون حفظ ترتیب زمانی",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-TIMESTAMP-SALE",
                type = "فروش",
                timestamp = 2_000L,
                subtotal = 200L,
                finalTotal = 200L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون حفظ ترتیب زمانی",
                    quantity = 1.0,
                    unitPrice = 200L,
                    totalPrice = 200L
                )
            )
        )
        assertEquals(100L, db.invoiceDao().getItemsForInvoiceDirect(saleId).single().recognizedCost)

        val originalPurchase = db.invoiceDao().getInvoiceByIdDirect(purchaseId)!!
        val originalLine = db.invoiceDao().getItemsForInvoiceDirect(purchaseId).single()
        repository.saveInvoiceWithItems(
            originalPurchase.copy(
                timestamp = 3_000L,
                subtotal = 300L,
                finalTotal = 300L
            ),
            listOf(originalLine.copy(unitPrice = 150L, totalPrice = 300L))
        )

        val savedPurchase = db.invoiceDao().getInvoiceByIdDirect(purchaseId)!!
        val revisedSaleLine = db.invoiceDao().getItemsForInvoiceDirect(saleId).single()
        assertEquals(1_000L, savedPurchase.timestamp)
        assertEquals(150L, revisedSaleLine.recognizedCost)
        assertTrue(revisedSaleLine.recognizedCostKnown)
        val balance = db.inventoryCostDao().getBalance(productId)!!
        assertEquals(1.0, balance.quantity, 0.000001)
        assertEquals(150L, balance.inventoryValue)
    }

    @Test
    fun test_manual_stock_adjustments_enter_cost_ledger_as_unknown_cost_events() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون اصلاح دستی موجودی", currentStock = 2.0)
        )
        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = 1.0,
            type = "ورود_دستی",
            reason = "ورود بدون سند خرید"
        )
        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = -1.0,
            type = "خروج_دستی",
            reason = "اصلاح مقدار موجودی"
        )

        val balance = db.inventoryCostDao().getBalance(productId)!!
        assertEquals(2.0, balance.quantity, 0.000001)
        assertEquals(2.0, balance.unknownQuantity, 0.000001)
        assertEquals(0.0, balance.knownQuantity, 0.000001)
        assertEquals(3, db.inventoryCostDao().getMovementsForProduct(productId).size)
    }



    @Test
    fun test_cost_ledger_keeps_legacy_opening_stock_unknown_even_with_unit_snapshot() = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون بهای افتتاحیه نامعلوم",
                purchasePrice = 999L,
                currentStock = 1.0
            )
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-UNKNOWN-OPENING-SALE",
                type = "فروش",
                subtotal = 1_500L,
                finalTotal = 1_500L
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای افتتاحیه نامعلوم",
                    quantity = 1.0,
                    unitPrice = 1_500L,
                    totalPrice = 1_500L,
                    purchaseUnitCost = 999L
                )
            )
        )

        val saleLine = db.invoiceDao().getItemsForInvoiceDirect(saleId).single()
        assertFalse(saleLine.recognizedCostKnown)
        assertEquals(999L, saleLine.purchaseUnitCost)
        assertEquals(0.0, db.inventoryCostDao().getBalance(productId)!!.quantity, 0.000001)
    }



    @Test
    fun test_purchase_discount_and_tax_recoverability_are_reflected_in_inventory_costs() = runBlocking {
        val nonRecoverableFirst = repository.saveProduct(
            Product(name = "کالای مالیات غیرقابل استرداد اول", currentStock = 0.0)
        )
        val nonRecoverableSecond = repository.saveProduct(
            Product(name = "کالای مالیات غیرقابل استرداد دوم", currentStock = 0.0)
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-TAX-NONRECOVERABLE-01",
                type = "خرید",
                subtotal = 400L,
                discountAmount = 40L,
                taxAmount = 36L,
                finalTotal = 396L,
                purchaseTaxRecoverable = false
            ),
            listOf(
                InvoiceItem(
                    productId = nonRecoverableFirst,
                    productName = "کالای مالیات غیرقابل استرداد اول",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                ),
                InvoiceItem(
                    productId = nonRecoverableSecond,
                    productName = "کالای مالیات غیرقابل استرداد دوم",
                    quantity = 1.0,
                    unitPrice = 300L,
                    totalPrice = 300L
                )
            )
        )
        assertEquals(99L, db.inventoryCostDao().getBalance(nonRecoverableFirst)!!.inventoryValue)
        assertEquals(297L, db.inventoryCostDao().getBalance(nonRecoverableSecond)!!.inventoryValue)

        val recoverableFirst = repository.saveProduct(
            Product(name = "کالای مالیات قابل استرداد اول", currentStock = 0.0)
        )
        val recoverableSecond = repository.saveProduct(
            Product(name = "کالای مالیات قابل استرداد دوم", currentStock = 0.0)
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-TAX-RECOVERABLE-01",
                type = "خرید",
                subtotal = 400L,
                discountAmount = 40L,
                taxAmount = 36L,
                finalTotal = 396L,
                purchaseTaxRecoverable = true
            ),
            listOf(
                InvoiceItem(
                    productId = recoverableFirst,
                    productName = "کالای مالیات قابل استرداد اول",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                ),
                InvoiceItem(
                    productId = recoverableSecond,
                    productName = "کالای مالیات قابل استرداد دوم",
                    quantity = 1.0,
                    unitPrice = 300L,
                    totalPrice = 300L
                )
            )
        )
        assertEquals(90L, db.inventoryCostDao().getBalance(recoverableFirst)!!.inventoryValue)
        assertEquals(270L, db.inventoryCostDao().getBalance(recoverableSecond)!!.inventoryValue)
    }




    @Test
    fun test_inventory_cost_rebuild_refuses_orphan_balance_without_event_history() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای دارای مانده دفتر یتیم", currentStock = 0.0)
        )
        val orphanBalance = InventoryCostBalance(
            productId = productId,
            quantity = 0.0,
            inventoryValue = 0L,
            averageUnitCost = 0L,
            lastKnownUnitCost = 0L,
            hasKnownUnitCost = false,
            updatedAt = 123L,
            knownQuantity = 0.0,
            unknownQuantity = 0.0,
            shortageQuantity = 0.0,
            knownInventoryValue = 0L,
            shortageProvisionalValue = 0L
        )
        db.inventoryCostDao().upsertBalance(orphanBalance)

        var rejected = false
        try {
            repository.saveInvoiceWithItems(
                Invoice(
                    invoiceNumber = "ORPHAN-COST-GUARD-01",
                    type = "خرید",
                    dateShamsi = "1405/10/18",
                    subtotal = 100L,
                    finalTotal = 100L,
                    remainingBalance = 100L,
                    status = "قطعی"
                ),
                listOf(
                    InvoiceItem(
                        productId = productId,
                        productName = "کالای دارای مانده دفتر یتیم",
                        quantity = 1.0,
                        unitPrice = 100L,
                        totalPrice = 100L
                    )
                )
            )
        } catch (expected: IllegalArgumentException) {
            rejected = expected.message?.contains("بدون هیچ رویداد") == true
        }

        assertTrue("ثبت قطعی باید هنگام وجود مانده بدون گردش متوقف شود.", rejected)
        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("ORPHAN-COST-GUARD-01"))
        assertEquals(orphanBalance, db.inventoryCostDao().getBalance(productId))
        assertTrue(db.inventoryCostDao().getMovementsForProduct(productId).isEmpty())
    }


    @Test
    fun test_editing_one_invoice_tax_does_not_change_another_invoice_tax() = runBlocking {
        val firstId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "TAX-EDIT-INDEPENDENT-01",
                type = "فروش",
                subtotal = 1_000L,
                taxAmount = 100L,
                taxPercent = 10.0,
                finalTotal = 1_100L,
                status = "پیش‌نویس"
            ),
            emptyList()
        )
        val secondId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "TAX-EDIT-INDEPENDENT-02",
                type = "فروش",
                subtotal = 2_000L,
                taxAmount = 300L,
                taxPercent = 15.0,
                finalTotal = 2_300L,
                status = "پیش‌نویس"
            ),
            emptyList()
        )

        val first = repository.getInvoiceWithItemsDirect(firstId)!!.invoice
        repository.saveInvoiceWithItems(
            first.copy(
                taxAmount = 250L,
                taxPercent = 25.0,
                finalTotal = 1_250L
            ),
            emptyList()
        )

        val editedFirst = repository.getInvoiceWithItemsDirect(firstId)!!.invoice
        val untouchedSecond = repository.getInvoiceWithItemsDirect(secondId)!!.invoice
        assertEquals(25.0, editedFirst.taxPercent, 0.000001)
        assertEquals(250L, editedFirst.taxAmount)
        assertEquals(1_250L, editedFirst.finalTotal)
        assertEquals(15.0, untouchedSecond.taxPercent, 0.000001)
        assertEquals(300L, untouchedSecond.taxAmount)
        assertEquals(2_300L, untouchedSecond.finalTotal)
    }



    @Test
    fun test_restore_ignores_stale_cheque_book_voided_leaf_state_without_overwriting_current_book() = runBlocking {
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankTitle = "بانک آزمایشی",
                seriesNumber = "RESTORE-VOID-STATE-01",
                startNumber = 1001L,
                endNumber = 1010L,
                totalLeaves = 10
            )
        )
        // A newer local operation voids an unused leaf after the backup was taken.
        repository.voidChequeBookLeaf(bookId, 1010L, "آزمون حفظ وضعیت جدید")
        val current = repository.getChequeBookById(bookId)!!
        assertEquals(1, current.usedLeaves)
        assertEquals("1010", current.voidedLeafNumbers)

        // The backup contains the same book identity but its older mutable state.
        val olderBackup = JSONObject().put(
            "cheque_books",
            JSONArray().put(
                JSONObject()
                    .put("id", bookId)
                    .put("bankTitle", "بانک آزمایشی")
                    .put("seriesNumber", "RESTORE-VOID-STATE-01")
                    .put("startNumber", 1001L)
                    .put("endNumber", 1010L)
                    .put("totalLeaves", 10)
                    .put("usedLeaves", 0)
                    .put("issueDateShamsi", "")
                    .put("notes", "")
                    .put("isActive", true)
                    .put("voidedLeafNumbers", "")
            )
        )

        assertTrue(BackupHelper.restoreBackupFromJson(olderBackup.toString(), repository))
        val preserved = repository.getChequeBookById(bookId)!!
        assertEquals(1, preserved.usedLeaves)
        assertEquals("1010", preserved.voidedLeafNumbers)
    }



    @Test
    fun test_restore_rejects_bank_account_id_collision_with_different_bank_or_account_type() = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(
                title = "حساب اصلی",
                type = "بانک",
                accountNumber = "123456789",
                cardNumber = "6037990000000000",
                bankName = "ملت",
                currentBalance = 250_000L
            )
        )
        val original = repository.getAccountByIdDirect(accountId)!!

        fun conflictingAccount(type: String, bankName: String) = JSONObject().put(
            "accounts",
            JSONArray().put(
                JSONObject()
                    .put("id", accountId)
                    .put("title", original.title)
                    .put("type", type)
                    .put("accountNumber", original.accountNumber)
                    .put("cardNumber", original.cardNumber)
                    .put("bankName", bankName)
                    .put("currentBalance", 0L)
                    .put("isActive", true)
            )
        )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingAccount("صندوق", "ملت").toString(),
                repository
            )
        )
        assertFalse(
            BackupHelper.restoreBackupFromJson(
                conflictingAccount("بانک", "صادرات").toString(),
                repository
            )
        )

        val preserved = repository.getAccountByIdDirect(accountId)!!
        assertEquals("بانک", preserved.type)
        assertEquals("ملت", preserved.bankName)
        assertEquals("123456789", preserved.accountNumber)
        assertEquals("6037990000000000", preserved.cardNumber)
        assertEquals(250_000L, preserved.currentBalance)
    }


    @Test
    fun test_restore_rejects_customer_id_collision_with_different_party_type() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(
                name = "طرف حساب اصلی",
                phone = "09120000011",
                code = "PARTY-RESTORE-01",
                type = "مشتری",
                currentBalance = 640_000L
            )
        )
        val original = db.customerDao().getCustomerByIdDirect(customerId)!!
        val conflictingBackup = JSONObject().put(
            "customers",
            JSONArray().put(
                JSONObject()
                    .put("id", customerId)
                    .put("name", original.name)
                    .put("phone", original.phone)
                    .put("code", original.code)
                    .put("type", "تأمین‌کننده")
                    .put("currentBalance", 0L)
            )
        )

        assertFalse(BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository))
        val preserved = db.customerDao().getCustomerByIdDirect(customerId)!!
        assertEquals("مشتری", preserved.type)
        assertEquals(original.name, preserved.name)
        assertEquals(original.phone, preserved.phone)
        assertEquals(original.code, preserved.code)
        assertEquals(640_000L, preserved.currentBalance)
    }



    @Test
    fun test_restore_maps_cross_device_bank_account_ids_across_financial_references() = runBlocking {
        val localSourceId = repository.saveAccount(
            BankAccount(title = "حساب جاری اصلی", type = "بانک", accountNumber = "ACC-CROSS-01",
                cardNumber = "CARD-CROSS-01", bankName = "ملت", currentBalance = 410_000L)
        )
        val localDestinationId = repository.saveAccount(
            BankAccount(title = "حساب مقصد", type = "بانک", accountNumber = "ACC-CROSS-02",
                cardNumber = "CARD-CROSS-02", bankName = "صادرات", currentBalance = 275_000L)
        )
        val sourceAccountId = 991_101L
        val sourceDestinationId = 991_102L
        val sourceInvoiceId = 991_103L
        val backup = JSONObject()
            .put("accounts", JSONArray()
                .put(JSONObject().put("id", sourceAccountId).put("title", "حساب جاری اصلی")
                    .put("type", "بانک").put("accountNumber", "ACC-CROSS-01")
                    .put("cardNumber", "CARD-CROSS-01").put("bankName", "ملت").put("currentBalance", 0L))
                .put(JSONObject().put("id", sourceDestinationId).put("title", "حساب مقصد")
                    .put("type", "بانک").put("accountNumber", "ACC-CROSS-02")
                    .put("cardNumber", "CARD-CROSS-02").put("bankName", "صادرات").put("currentBalance", 0L)))
            .put("invoices", JSONArray().put(JSONObject()
                .put("id", sourceInvoiceId).put("invoiceNumber", "BANK-ACCOUNT-MAP-01")
                .put("type", "فروش").put("finalTotal", 100L).put("paidAmount", 100L)
                .put("remainingBalance", 0L).put("bankAccountId", sourceAccountId).put("status", "قطعی")))
            .put("payments", JSONArray().put(JSONObject()
                .put("id", 991_104L).put("invoiceId", sourceInvoiceId)
                .put("invoiceNumber", "BANK-ACCOUNT-MAP-01").put("method", "حواله_بانکی")
                .put("amount", 100L).put("bankAccountId", sourceAccountId).put("bankAccountTitle", "حساب جاری اصلی")))
            .put("transactions", JSONArray().put(JSONObject()
                .put("id", 991_105L).put("type", "انتقال_حساب").put("amount", 50L)
                .put("bankAccountId", sourceAccountId).put("toBankAccountId", sourceDestinationId)
                .put("bankAccountName", "حساب جاری اصلی").put("dateShamsi", "1405/10/30")))
            .put("cheques", JSONArray().put(JSONObject()
                .put("id", 991_106L).put("chequeNumber", "BANK-MAP-CHEQUE-01").put("amount", 75L)
                .put("bankName", "ملت").put("dueDateShamsi", "1405/11/01")
                .put("type", "پرداختی").put("depositedBankAccountId", sourceAccountId)))
            .put("cheque_books", JSONArray().put(JSONObject()
                .put("id", 991_107L).put("bankAccountId", sourceAccountId)
                .put("bankTitle", "ملت").put("seriesNumber", "BANK-MAP-SERIES-01")
                .put("startNumber", 1001L).put("endNumber", 1050L).put("totalLeaves", 50)
                .put("usedLeaves", 0).put("isActive", true)))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(410_000L, db.accountAndSettingsDao().getAccountByIdDirect(localSourceId)!!.currentBalance)
        assertEquals(275_000L, db.accountAndSettingsDao().getAccountByIdDirect(localDestinationId)!!.currentBalance)
        val restoredInvoice = db.invoiceDao().getInvoiceByNumberDirect("BANK-ACCOUNT-MAP-01")!!
        assertEquals(localSourceId, restoredInvoice.bankAccountId)
        assertEquals(localSourceId, db.invoiceDao().getPaymentsForInvoiceDirect(restoredInvoice.id).single().bankAccountId)
        // Financial transaction IDs are generated locally during restore; locate by business identity.
        val restoredTransfer = db.transactionDao().getAllTransactionsDirect()
            .single { it.type == "انتقال_حساب" && it.amount == 50L && it.dateShamsi == "1405/10/30" }
        assertNotEquals(991_105L, restoredTransfer.id)
        assertEquals(localSourceId, restoredTransfer.bankAccountId)
        assertEquals(localDestinationId, restoredTransfer.toBankAccountId)
        assertEquals(localSourceId, db.chequeDao().getAllChequesDirect().single().depositedBankAccountId)
        assertEquals(localSourceId, db.chequeBookDao().getAllChequeBooksDirect().single().bankAccountId)
        assertEquals(2, db.accountAndSettingsDao().getAllAccountsDirect().size)
    }

    @Test
    fun test_restore_maps_cross_device_cheque_and_book_ids_and_preserves_local_cheque_status() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری پرونده چک بین دستگاهی", type = "مشتری")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب دسته‌چک بین دستگاهی", type = "بانک",
                accountNumber = "CHEQUE-CROSS-ACCOUNT-01", bankName = "ملت", currentBalance = 650_000L)
        )
        val bookId = repository.saveChequeBook(
            ChequeBook(
                bankAccountId = bankId, bankTitle = "بانک ملت",
                seriesNumber = "CHEQUE-CROSS-BOOK-01", startNumber = 8101L,
                endNumber = 8110L, totalLeaves = 10
            )
        )

        val bookAfterCreation = db.chequeBookDao().getChequeBookByIdDirect(bookId)!!
        assertEquals("Persisted cheque-book start immediately after save", 8101L, bookAfterCreation.startNumber)
        assertEquals("Persisted cheque-book end immediately after save", 8110L, bookAfterCreation.endNumber)
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "8101", amount = 125_000L,
                bankName = "ملت", dueDateShamsi = "1405/11/10",
                type = ChequeType.PAYABLE, customerId = customerId,
                customerName = "مشتری پرونده چک بین دستگاهی",
                depositedBankAccountId = bankId,
                chequeBookId = bookId, status = ChequeStatus.PENDING,
                invoiceNumber = "CHEQUE-CROSS-INVOICE-01"
            )
        )
        val bookAfterChequeIssue = db.chequeBookDao().getChequeBookByIdDirect(bookId)!!
        assertEquals("Cheque issuance must not change cheque-book start", 8101L, bookAfterChequeIssue.startNumber)
        assertEquals("Cheque issuance must not change cheque-book end", 8110L, bookAfterChequeIssue.endNumber)
        assertEquals("One issued leaf must increment only usedLeaves", 1, bookAfterChequeIssue.usedLeaves)

        repository.clearCheque(chequeId, bankId, "1405/11/10")
        val receivedChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "8102", amount = 125_000L,
                bankName = "ملت", dueDateShamsi = "1405/11/10",
                type = ChequeType.RECEIVABLE, customerId = customerId,
                customerName = "مشتری پرونده چک بین دستگاهی",
                status = ChequeStatus.TRANSFERRED
            )
        )
        repository.insertChequeTransfersDirect(
            listOf(
                ChequeTransferRecord(
                    id = 8_805L, chequeId = receivedChequeId,
                    destinationType = ChequeTransferDestination.MANUAL,
                    recipientName = "گیرنده آزمون", amount = 125_000L,
                    transferredDateShamsi = "1405/11/01",
                    status = ChequeTransferStatus.ACTIVE
                )
            )
        )
        val bookAfterClear = db.chequeBookDao().getChequeBookByIdDirect(bookId)!!
        assertEquals("Cheque clearing must not change cheque-book start", 8101L, bookAfterClear.startNumber)
        assertEquals("Cheque clearing must not change cheque-book end", 8110L, bookAfterClear.endNumber)
        assertEquals("Clearing an issued cheque must preserve usedLeaves", 1, bookAfterClear.usedLeaves)
        val sourceBookId = 992_101L
        val sourceChequeId = 992_102L
        val sourceInvoiceId = 992_103L
        val sourceReceivedChequeId = 992_108L
        val backup = JSONObject()
            .put("accounts", JSONArray().put(
                JSONObject().put("id", 992_100L).put("title", "حساب دسته‌چک بین دستگاهی")
                    .put("type", "بانک").put("accountNumber", "CHEQUE-CROSS-ACCOUNT-01")
                    .put("bankName", "ملت").put("currentBalance", 0L)
            ))
            .put("transactions", JSONArray())
            .put("cheque_books", JSONArray().put(
                JSONObject().put("id", sourceBookId).put("bankAccountId", 992_100L)
                    .put("bankTitle", "بانک ملت").put("seriesNumber", "CHEQUE-CROSS-BOOK-01")
                    .put("startNumber", 8101L).put("endNumber", 8110L).put("totalLeaves", 10)
                    .put("usedLeaves", 0).put("isActive", true)
            ))
            .put("invoices", JSONArray().put(
                JSONObject().put("id", sourceInvoiceId).put("invoiceNumber", "CHEQUE-CROSS-INVOICE-01")
                    .put("type", "خرید").put("finalTotal", 125_000L).put("paidAmount", 125_000L)
                    .put("remainingBalance", 0L).put("status", "قطعی")
            ))
            .put("cheques", JSONArray().put(
                JSONObject().put("id", sourceChequeId).put("chequeNumber", "8101")
                    .put("amount", 125_000L).put("bankName", "ملت").put("dueDateShamsi", "1405/11/10")
                    .put("type", ChequeType.PAYABLE).put("customerId", customerId)
                    .put("customerName", "مشتری پرونده چک بین دستگاهی")
                    .put("depositedBankAccountId", 992_100L)
                    .put("chequeBookId", sourceBookId).put("status", ChequeStatus.PENDING)
                    .put("invoiceNumber", "CHEQUE-CROSS-INVOICE-01").put("invoiceId", sourceInvoiceId)
            ).put(
                JSONObject().put("id", sourceReceivedChequeId).put("chequeNumber", "8102")
                    .put("amount", 125_000L).put("bankName", "ملت").put("dueDateShamsi", "1405/11/10")
                    .put("type", ChequeType.RECEIVABLE).put("customerId", customerId)
                    .put("customerName", "مشتری پرونده چک بین دستگاهی")
                    .put("status", ChequeStatus.TRANSFERRED)
            ))
            .put("payments", JSONArray().put(
                JSONObject().put("id", 992_104L).put("invoiceId", sourceInvoiceId)
                    .put("invoiceNumber", "CHEQUE-CROSS-INVOICE-01").put("method", PaymentMethod.CHEQUE)
                    .put("amount", 125_000L).put("chequeId", sourceChequeId)
                    .put("trackingNumber", "8101")
            ))
            .put("cheque_transfers", JSONArray().put(
                JSONObject().put("id", 992_105L).put("chequeId", sourceReceivedChequeId)
                    .put("destinationType", "واگذاری_مستقل").put("recipientName", "گیرنده آزمون")
                    .put("amount", 125_000L).put("transferredDateShamsi", "1405/11/01")
                    .put("status", "فعال")
            ))
            .put("version", 6).put("schemaVersion", 6)
            .put("returned_cheque_cases", JSONArray().put(
                JSONObject().put("id", 992_106L).put("originalChequeId", sourceReceivedChequeId)
                    .put("customerId", customerId)
                    .put("originalChequeNumberSnapshot", "8101")
                    .put("drawerNameSnapshot", "مشتری پرونده چک بین دستگاهی")
                    .put("faceAmount", 125_000L).put("currency", "IRR")
                    .put("openedAt", 1_000L).put("openedDateShamsi", "1405/11/01")
                    .put("state", ReturnedChequeCaseState.OPEN_UNRESOLVED)
                    .put("updatedAt", 1_000L)
            ))
            .put("returned_cheque_case_events", JSONArray().put(
                JSONObject().put("id", 992_107L).put("caseId", 992_106L)
                    .put("eventType", ReturnedChequeCaseEventType.CUSTOMER_RECEIPT)
                    .put("amount", 5_000L).put("effectiveAt", 1_010L)
                    .put("effectiveDateShamsi", "1405/11/02").put("createdAt", 1_011L)
                    .put("idempotencyKey", "cross-device-returned-cheque-remap")
                    .put("originalChequeId", sourceReceivedChequeId)
                    .put("sourceTransferRecordId", 992_105L)
                    .put("actor", "integration-test").put("source", "backup-remap")
            ))

        @Suppress("UNCHECKED_CAST")
        val backupBookSnapshot = repository.getAllDataForBackup()["cheque_books"] as List<ChequeBook>
        val snapshotBook = backupBookSnapshot.single()
        assertEquals("Backup snapshot start must match persisted cheque book", 8101L, snapshotBook.startNumber)
        assertEquals("Backup snapshot end must match persisted cheque book", 8110L, snapshotBook.endNumber)

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val preservedCheque = db.chequeDao().getChequeByIdDirect(chequeId)!!
        assertEquals(ChequeStatus.CLEARED, preservedCheque.status)
        assertEquals(bookId, preservedCheque.chequeBookId)
        assertEquals(2, db.chequeDao().getAllChequesDirect().size)
        assertEquals(1, db.chequeBookDao().getAllChequeBooksDirect().size)
        val restoredInvoice = db.invoiceDao().getInvoiceByNumberDirect("CHEQUE-CROSS-INVOICE-01")!!
        val restoredPayment = db.invoiceDao().getPaymentsForInvoiceDirect(restoredInvoice.id).single()
        assertEquals(chequeId, restoredPayment.chequeId)
        val restoredLedger = db.chequeTransferDao().getAllTransfersDirect().single()
        assertEquals(receivedChequeId, restoredLedger.chequeId)
        assertEquals("گیرنده آزمون", restoredLedger.recipientName)
        assertEquals(8_805L, restoredLedger.id)
        assertEquals(1, db.chequeTransferDao().getAllTransfersDirect().size)
        @Suppress("UNCHECKED_CAST")
        val restoredCases = repository.getAllDataForBackup()["returned_cheque_cases"] as List<ReturnedChequeCase>
        @Suppress("UNCHECKED_CAST")
        val restoredEvents = repository.getAllDataForBackup()["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>
        assertEquals(1, restoredCases.size)
        assertEquals(receivedChequeId, restoredCases.single().originalChequeId)
        assertEquals(customerId, restoredCases.single().customerId)
        assertEquals(1, restoredEvents.size)
        assertEquals(receivedChequeId, restoredEvents.single().originalChequeId)
        assertEquals(restoredCases.single().id, restoredEvents.single().caseId)
        assertEquals(8_805L, restoredEvents.single().sourceTransferRecordId)
        assertNotEquals(992_105L, restoredEvents.single().sourceTransferRecordId)
    }

    @Test
    fun test_restore_maps_cross_device_customer_ids_across_invoices_transactions_and_cheques() = runBlocking {
        val localCustomerId = repository.saveCustomer(
            Customer(name = "مشتری نگاشت بین دستگاهی", phone = "09123334455",
                code = "CUSTOMER-CROSS-DEVICE-01", type = "مشتری", currentBalance = 725_000L)
        )
        val sourceCustomerId = 990_001L
        val backup = JSONObject()
            .put("customers", JSONArray().put(JSONObject()
                .put("id", sourceCustomerId).put("name", "مشتری نگاشت بین دستگاهی")
                .put("phone", "09123334455").put("code", "CUSTOMER-CROSS-DEVICE-01")
                .put("type", "مشتری").put("currentBalance", 0L)))
            .put("invoices", JSONArray().put(JSONObject()
                .put("id", 990_002L).put("invoiceNumber", "CUSTOMER-MAP-RESTORE-01")
                .put("type", "فروش").put("customerId", sourceCustomerId)
                .put("customerName", "مشتری نگاشت بین دستگاهی").put("finalTotal", 1_000L)
                .put("paidAmount", 0L).put("remainingBalance", 1_000L).put("status", "قطعی")))
            .put("transactions", JSONArray().put(JSONObject()
                .put("id", 990_003L).put("type", "دریافت_از_مشتری").put("amount", 1_000L)
                .put("customerId", sourceCustomerId).put("customerName", "مشتری نگاشت بین دستگاهی")
                .put("dateShamsi", "1405/10/30")))
            .put("cheques", JSONArray().put(JSONObject()
                .put("id", 990_004L).put("chequeNumber", "CUSTOMER-MAP-CHEQUE-01")
                .put("amount", 1_000L).put("bankName", "ملت").put("dueDateShamsi", "1405/11/01")
                .put("type", "دریافتی").put("customerId", sourceCustomerId)
                .put("customerName", "مشتری نگاشت بین دستگاهی")))
            .put("audit_logs", JSONArray().put(JSONObject()
                .put("id", 990_005L).put("action", "ویرایش")
                .put("entityType", "طرف حساب").put("entityId", sourceCustomerId)
                .put("description", "ثبت سابقه طرف حساب").put("dateShamsi", "1405/10/30")))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(725_000L, db.customerDao().getCustomerByIdDirect(localCustomerId)!!.currentBalance)
        assertEquals(localCustomerId,
            db.invoiceDao().getInvoiceByNumberDirect("CUSTOMER-MAP-RESTORE-01")!!.customerId)
        assertEquals(localCustomerId, db.transactionDao().getAllTransactionsDirect().single().customerId)
        assertEquals(localCustomerId, db.chequeDao().getAllChequesDirect().single().customerId)
        assertEquals(localCustomerId, db.auditLogDao().getAllDirect().single { it.description == "ثبت سابقه طرف حساب" }.entityId)
        assertEquals(1, db.customerDao().getAllCustomersDirect().size)
    }


    @Test
    fun test_restore_maps_customer_after_local_name_phone_and_code_edits_using_created_at() = runBlocking {
        val createdAt = 1_735_689_600_789L
        val localCustomerId = repository.saveCustomer(
            Customer(name = "نام اولیه", phone = "09120000001", code = "CUS-OLD-01",
                type = "مشتری", currentBalance = 825_000L, createdAt = createdAt)
        )
        repository.saveCustomer(
            Customer(id = localCustomerId, name = "نام ویرایش‌شده", phone = "09129999999",
                code = "CUS-NEW-01", type = "مشتری", currentBalance = 825_000L, createdAt = createdAt)
        )
        val sourceCustomerId = 991_101L
        val backup = JSONObject()
            .put("customers", JSONArray().put(JSONObject()
                .put("id", sourceCustomerId).put("name", "نام اولیه")
                .put("phone", "09120000001").put("code", "CUS-OLD-01")
                .put("type", "مشتری").put("createdAt", createdAt).put("currentBalance", 0L)))
            .put("invoices", JSONArray().put(JSONObject()
                .put("id", 991_102L).put("invoiceNumber", "CUSTOMER-EDITED-RESTORE-01")
                .put("type", "فروش").put("customerId", sourceCustomerId)
                .put("customerName", "نام اولیه").put("finalTotal", 1_000L)
                .put("paidAmount", 0L).put("remainingBalance", 1_000L).put("status", "قطعی")))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val restored = db.customerDao().getCustomerByIdDirect(localCustomerId)!!
        assertEquals(1, db.customerDao().getAllCustomersDirect().size)
        assertEquals("نام ویرایش‌شده", restored.name)
        assertEquals("09129999999", restored.phone)
        assertEquals("CUS-NEW-01", restored.code)
        assertEquals(825_000L, restored.currentBalance)
        assertEquals(localCustomerId,
            db.invoiceDao().getInvoiceByNumberDirect("CUSTOMER-EDITED-RESTORE-01")!!.customerId)
    }

    @Test
    fun test_restore_refuses_ambiguous_customer_created_at_without_creating_orphan_invoice() = runBlocking {
        val createdAt = 1_735_689_601_123L
        repository.saveCustomer(Customer(name = "طرف حساب اول", code = "CUS-AMB-01",
            type = "مشتری", createdAt = createdAt))
        repository.saveCustomer(Customer(name = "طرف حساب دوم", code = "CUS-AMB-02",
            type = "مشتری", createdAt = createdAt))
        val backup = JSONObject()
            .put("customers", JSONArray().put(JSONObject()
                .put("id", 991_201L).put("name", "طرف حساب قدیمی")
                .put("type", "مشتری").put("createdAt", createdAt)))
            .put("invoices", JSONArray().put(JSONObject()
                .put("id", 991_202L).put("invoiceNumber", "CUSTOMER-AMBIGUOUS-RESTORE-01")
                .put("type", "فروش").put("customerId", 991_201L)
                .put("customerName", "طرف حساب قدیمی").put("finalTotal", 500L)
                .put("paidAmount", 0L).put("remainingBalance", 500L).put("status", "قطعی")))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(2, db.customerDao().getAllCustomersDirect().size)
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("CUSTOMER-AMBIGUOUS-RESTORE-01"))
    }

    @Test
    fun test_restore_rejects_audit_log_id_collision_after_customer_reference_remap(): Unit = runBlocking {
        val mappedCustomerId = repository.saveCustomer(
            Customer(name = "مشتری مقصد ممیزی", phone = "09120000011", code = "CUS-AUDIT-MAP-1")
        )
        val otherCustomerId = repository.saveCustomer(
            Customer(name = "طرف حساب دیگر", phone = "09120000012", code = "CUS-AUDIT-MAP-2")
        )
        val sharedAuditId = 990_006L
        db.auditLogDao().insert(
            AuditLog(
                id = sharedAuditId,
                action = "ویرایش",
                entityType = "طرف حساب",
                entityId = otherCustomerId,
                description = "ثبت سابقه مشترک",
                timestamp = 1_800_000_000_000L,
                dateShamsi = "1405/10/30"
            )
        )

        val backup = JSONObject()
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 990_007L)
                    .put("code", "CUS-AUDIT-MAP-1")
                    .put("name", "مشتری مقصد ممیزی")
                    .put("phone", "09120000011")
                    .put("type", "مشتری")
            ))
            .put("audit_logs", JSONArray().put(
                JSONObject()
                    .put("id", sharedAuditId)
                    .put("action", "ویرایش")
                    .put("entityType", "طرف حساب")
                    .put("entityId", 990_007L)
                    .put("description", "ثبت سابقه مشترک")
                    .put("timestamp", 1_800_000_000_000L)
                    .put("dateShamsi", "1405/10/30")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val preserved = db.auditLogDao().getAllDirect().single { it.id == sharedAuditId }
        assertEquals(otherCustomerId, preserved.entityId)
        assertEquals(2, db.customerDao().getAllCustomersDirect().size)
        assertNotNull(db.customerDao().getCustomerByIdDirect(mappedCustomerId))
    }



    @Test
    fun test_repeated_cheque_clear_and_bounce_are_financially_idempotent(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون تکرار وضعیت چک", type = "بانک", currentBalance = 1_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون تکرار چک", type = "تأمین‌کننده")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CHEQUE-IDEMPOTENCY-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون تکرار چک",
                dateShamsi = "1405/10/30",
                finalTotal = 200L,
                paidAmount = 100L,
                remainingBalance = 100L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100L,
                    trackingNumber = "CHEQUE-IDEMPOTENCY-01",
                    bankAccountId = bankId,
                    bankAccountTitle = "حساب آزمون تکرار وضعیت چک"
                )
            )
        )
        val cheque = db.chequeDao()
            .getChequesForInvoiceDirect("CHEQUE-IDEMPOTENCY-01").single()

        repository.clearCheque(cheque.id, bankId, "1405/10/30")
        assertEquals(900L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        repository.clearCheque(cheque.id, bankId, "1405/10/30")
        assertEquals(900L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.bounceCheque(cheque.id, "آزمون برگشت پس از وصول")
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        repository.bounceCheque(cheque.id, "تکرار درخواست برگشت")
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val invoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(0L, invoice.paidAmount)
        assertEquals(200L, invoice.remainingBalance)
        assertEquals(-200L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())

        val history = db.transactionDao()
            .getTransactionsForInvoiceDirect("CHEQUE-IDEMPOTENCY-01")
        assertEquals(1, history.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, history.count { it.type == "برگشت_پرداخت_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)
    }



    // Mirrors the payable-cheque case: a bounced customer cheque reverses the receipt once,
    // restores the customer's debt, and keeps both bank-ledger events as history.
    @Test
    fun test_repeated_receivable_cheque_clear_and_bounce_do_not_duplicate_bank_effects(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون چک دریافتی تکراری", type = "بانک", currentBalance = 1_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری آزمون چک دریافتی تکراری", type = "مشتری")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RECEIVED-CHEQUE-IDEMPOTENCY-02",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری آزمون چک دریافتی تکراری",
                dateShamsi = "1405/10/30",
                finalTotal = 200L,
                paidAmount = 100L,
                remainingBalance = 100L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 100L,
                    trackingNumber = "RECEIVED-CHEQUE-IDEMPOTENCY-02",
                    bankAccountTitle = "بانک صادرکننده"
                )
            )
        )
        val cheque = db.chequeDao()
            .getChequesForInvoiceDirect("RECEIVED-CHEQUE-IDEMPOTENCY-02").single()

        repository.clearCheque(cheque.id, bankId, "1405/10/30")
        repository.clearCheque(cheque.id, bankId, "1405/10/30")
        assertEquals(1_100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.bounceCheque(cheque.id, "آزمون برگشت چک دریافتی")
        repository.bounceCheque(cheque.id, "تکرار درخواست برگشت")
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val invoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals(0L, invoice.paidAmount)
        assertEquals(200L, invoice.remainingBalance)
        assertEquals(200L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())

        val history = db.transactionDao()
            .getTransactionsForInvoiceDirect("RECEIVED-CHEQUE-IDEMPOTENCY-02")
        assertEquals(1, history.count { it.type == "دریافت_از_مشتری" })
        assertEquals(1, history.count { it.type == "برگشت_وصول_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).size)
    }



    @Test
    fun test_legacy_single_cheque_payment_does_not_change_bank_balance_on_save_or_edit(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون چک قدیمی", type = "بانک", currentBalance = 500L)
        )
        val invoice = Invoice(
            invoiceNumber = "LEGACY-CHEQUE-NO-BANK-EFFECT",
            type = "خرید",
            dateShamsi = "1405/10/30",
            finalTotal = 100L,
            paidAmount = 100L,
            remainingBalance = 0L,
            paymentMethod = PaymentMethod.CHEQUE,
            bankAccountId = bankId,
            status = "قطعی"
        )
        val invoiceId = repository.saveInvoiceWithItems(invoice, emptyList(), emptyList())
        assertEquals(500L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val saved = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        repository.saveInvoiceWithItems(saved.copy(notes = "ویرایش کنترل‌شده"), emptyList(), emptyList())
        assertEquals(500L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val history = db.transactionDao()
            .getTransactionsForInvoiceDirect("LEGACY-CHEQUE-NO-BANK-EFFECT")
        assertEquals(1, history.size)
        assertEquals(PaymentMethod.CHEQUE, history.single().paymentMethod)
        assertNull(history.single().bankAccountId)
        assertTrue(repository.getTransactionsForAccountDirect(bankId).isEmpty())
    }

    @Test
    fun test_legacy_single_cash_payment_still_changes_bank_balance_on_save_and_edit(): Unit = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون پرداخت نقدی قدیمی", type = "بانک", currentBalance = 500L)
        )
        val invoice = Invoice(
            invoiceNumber = "LEGACY-CASH-BANK-EFFECT",
            type = "خرید",
            dateShamsi = "1405/10/30",
            finalTotal = 100L,
            paidAmount = 100L,
            remainingBalance = 0L,
            paymentMethod = PaymentMethod.CASH,
            bankAccountId = bankId,
            status = "قطعی"
        )
        val invoiceId = repository.saveInvoiceWithItems(invoice, emptyList(), emptyList())
        assertEquals(400L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val saved = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        repository.saveInvoiceWithItems(saved.copy(notes = "ویرایش کنترل‌شده"), emptyList(), emptyList())
        assertEquals(400L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }


    @Test
    fun test_transferring_invoice_linked_receivable_cheque_requires_exact_source_payment() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری بدون پرداخت مبدأ", type = "مشتری")
        )
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-MISSING-SOURCE-PAYMENT-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری بدون پرداخت مبدأ",
                dateShamsi = "1405/09/05",
                finalTotal = 100_000L,
                paidAmount = 0L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val chequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "RCV-MISSING-SOURCE-01",
                amount = 100_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری بدون پرداخت مبدأ",
                invoiceNumber = "SALE-MISSING-SOURCE-PAYMENT-01",
                invoiceId = sourceInvoiceId
            )
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.transferReceivableCheque(
                    chequeId = chequeId,
                    recipientName = "گیرنده آزمون",
                    transferDateShamsi = "1405/09/06",
                    notes = "نباید بدون پرداخت مبدأ ثبت شود"
                )
            }
        }
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertTrue(db.chequeTransferDao().getTransfersForChequeDirect(chequeId).isEmpty())
    }




    @Test
    fun test_add_purchase_payment_with_unlinked_source_cheque_rolls_back_everything() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون برگشت اتمیک", type = "تأمین‌کننده")
        )
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-MISSING-PAYMENT-ADD-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری مبدأ آزمون",
                dateShamsi = "1405/09/05",
                finalTotal = 100_000L,
                paidAmount = 0L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val purchaseInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-ROLLBACK-MISSING-SOURCE-01",
                type = "خرید",
                customerId = customerId,
                customerName = "تأمین‌کننده آزمون برگشت اتمیک",
                dateShamsi = "1405/09/06",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 0L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val chequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "RCV-MISSING-PAYMENT-ADD-01",
                amount = 50_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری مبدأ آزمون",
                invoiceNumber = "SALE-MISSING-PAYMENT-ADD-01",
                invoiceId = sourceInvoiceId
            )
        )

        val customerBalanceBeforePaymentAttempt =
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    invoiceId = purchaseInvoiceId,
                    payment = InvoicePayment(
                        method = PaymentMethod.RECEIVED_CHEQUE,
                        amount = 50_000L,
                        chequeId = chequeId,
                        trackingNumber = "RCV-MISSING-PAYMENT-ADD-01"
                    ),
                    paymentDateShamsi = "1405/09/06"
                )
            }
        }

        assertTrue(repository.getPaymentsForInvoiceDirect(purchaseInvoiceId).isEmpty())
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.status
        )
        assertTrue(db.chequeTransferDao().getTransfersForChequeDirect(chequeId).isEmpty())
        assertTrue(
            db.transactionDao()
                .getTransactionsForInvoiceDirect("PURCHASE-ROLLBACK-MISSING-SOURCE-01")
                .isEmpty()
        )
        assertEquals(
            0L,
            db.invoiceDao().getInvoiceByIdDirect(purchaseInvoiceId)!!.paidAmount
        )
        assertEquals(
            customerBalanceBeforePaymentAttempt,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
    }



    @Test
    fun test_manual_and_expense_transfers_require_source_payment_and_rollback_atomically() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری مبدأ بدون پرداخت", type = "مشتری")
        )
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-MISSING-PAYMENT-OTHER-DEST-01",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری مبدأ بدون پرداخت",
                dateShamsi = "1405/09/05",
                finalTotal = 100_000L,
                paidAmount = 0L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val expenseChequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "RCV-MISSING-PAYMENT-EXP-01",
                amount = 40_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری مبدأ بدون پرداخت",
                invoiceNumber = "SALE-MISSING-PAYMENT-OTHER-DEST-01",
                invoiceId = sourceInvoiceId
            )
        )
        val manualChequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "RCV-MISSING-PAYMENT-MAN-01",
                amount = 40_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/21",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری مبدأ بدون پرداخت",
                invoiceNumber = "SALE-MISSING-PAYMENT-OTHER-DEST-01",
                invoiceId = sourceInvoiceId
            )
        )
        val auditCountBefore = db.auditLogDao().getAllDirect().size

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.spendReceivableChequeForExpense(
                    chequeId = expenseChequeId,
                    expenseCategory = "هزینه آزمون",
                    transferDateShamsi = "1405/09/06",
                    recipientName = "گیرنده هزینه"
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.transferReceivableCheque(
                    chequeId = manualChequeId,
                    recipientName = "گیرنده مستقل",
                    transferDateShamsi = "1405/09/06"
                )
            }
        }

        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(expenseChequeId)!!.status
        )
        assertEquals(
            ChequeStatus.PENDING,
            db.chequeDao().getChequeByIdDirect(manualChequeId)!!.status
        )
        assertTrue(db.chequeTransferDao().getTransfersForChequeDirect(expenseChequeId).isEmpty())
        assertTrue(db.chequeTransferDao().getTransfersForChequeDirect(manualChequeId).isEmpty())
        assertTrue(db.transactionDao().getAllTransactionsDirect().isEmpty())
        assertEquals(auditCountBefore, db.auditLogDao().getAllDirect().size)
    }





    @Test
    fun test_restore_maps_new_invoice_payment_to_generated_local_id_and_transaction() = runBlocking {
        val invoiceNumber = "RESTORE-NEW-INVOICE-PAYMENT-LOCAL-ID"
        val sourceInvoiceId = 988_001L
        val sourcePaymentId = 988_002L
        val sourceTransactionId = 988_003L
        val backup = JSONObject()
            .put("invoices", JSONArray().put(
                JSONObject()
                    .put("id", sourceInvoiceId)
                    .put("invoiceNumber", invoiceNumber)
                    .put("type", "فروش")
                    .put("dateShamsi", "1405/09/09")
                    .put("finalTotal", 40_000L)
                    .put("paidAmount", 15_000L)
                    .put("remainingBalance", 25_000L)
                    .put("status", "قطعی")
            ))
            .put("payments", JSONArray().put(
                JSONObject()
                    .put("id", sourcePaymentId)
                    .put("invoiceId", sourceInvoiceId)
                    .put("invoiceNumber", invoiceNumber)
                    .put("method", PaymentMethod.CASH)
                    .put("amount", 15_000L)
            ))
            .put("transactions", JSONArray().put(
                JSONObject()
                    .put("id", sourceTransactionId)
                    .put("type", "دریافت_از_مشتری")
                    .put("amount", 15_000L)
                    .put("referenceInvoiceNumber", invoiceNumber)
                    .put("invoicePaymentId", sourcePaymentId)
            ))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val restoredInvoice = db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber)!!
        val restoredPayment = repository.getPaymentsForInvoiceDirect(restoredInvoice.id).single()
        val restoredTransaction = db.transactionDao()
            .getTransactionsForInvoiceDirect(invoiceNumber).single()
        assertNotEquals(sourcePaymentId, restoredPayment.id)
        assertEquals(restoredPayment.id, restoredTransaction.invoicePaymentId)
        assertEquals(15_000L, restoredPayment.amount)
    }

    @Test
    fun test_restore_rejects_ambiguous_cross_device_payment_identity_and_rolls_back() = runBlocking {
        val invoiceNumber = "RESTORE-AMBIGUOUS-PAYMENT-IDENTITY"
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                dateShamsi = "1405/09/08",
                finalTotal = 50_000L,
                paidAmount = 20_000L,
                remainingBalance = 30_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(method = PaymentMethod.CASH, amount = 10_000L),
                InvoicePayment(method = PaymentMethod.CASH, amount = 10_000L)
            )
        )
        val localPaymentsBefore = repository.getPaymentsForInvoiceDirect(invoiceId)
        val localTransactionsBefore = db.transactionDao()
            .getTransactionsForInvoiceDirect(invoiceNumber)
        assertEquals(2, localPaymentsBefore.size)
        val incomingInvoiceId = 987_001L
        val incomingPaymentId = 987_002L
        val incomingTransactionId = 987_003L
        val backup = JSONObject()
            .put("invoices", JSONArray().put(
                JSONObject()
                    .put("id", incomingInvoiceId)
                    .put("invoiceNumber", invoiceNumber)
                    .put("type", "فروش")
                    .put("dateShamsi", "1405/09/08")
                    .put("finalTotal", 50_000L)
                    .put("paidAmount", 20_000L)
                    .put("remainingBalance", 30_000L)
                    .put("status", "قطعی")
            ))
            .put("payments", JSONArray().put(
                JSONObject()
                    .put("id", incomingPaymentId)
                    .put("invoiceId", incomingInvoiceId)
                    .put("invoiceNumber", invoiceNumber)
                    .put("method", PaymentMethod.CASH)
                    .put("amount", 10_000L)
            ))
            .put("transactions", JSONArray().put(
                JSONObject()
                    .put("id", incomingTransactionId)
                    .put("type", "دریافت_از_مشتری")
                    .put("amount", 10_000L)
                    .put("referenceInvoiceNumber", invoiceNumber)
                    .put("invoicePaymentId", incomingPaymentId)
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(localPaymentsBefore, repository.getPaymentsForInvoiceDirect(invoiceId))
        assertEquals(localTransactionsBefore, db.transactionDao()
            .getTransactionsForInvoiceDirect(invoiceNumber))
    }

    @Test
    fun test_restore_rejects_cheque_transfer_links_to_payments_skipped_for_existing_invoices() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "طرف حساب بازیابی گردش چک", type = "هر دو")
        )
        val sourceInvoiceNumber = "RESTORE-TRANSFER-SOURCE-EXISTS-01"
        val destinationInvoiceNumber = "RESTORE-TRANSFER-DEST-EXISTS-01"
        val sourceInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = sourceInvoiceNumber,
                type = "فروش",
                customerId = customerId,
                customerName = "طرف حساب بازیابی گردش چک",
                dateShamsi = "1405/09/05",
                finalTotal = 100_000L,
                paidAmount = 0L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val destinationInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = destinationInvoiceNumber,
                type = "خرید",
                customerId = customerId,
                customerName = "طرف حساب بازیابی گردش چک",
                dateShamsi = "1405/09/06",
                finalTotal = 100_000L,
                paidAmount = 0L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList(),
            emptyList()
        )
        val incomingSourceInvoiceId = 981_001L
        val incomingDestinationInvoiceId = 981_002L
        val incomingChequeId = 981_003L
        val incomingSourcePaymentId = 981_004L
        val incomingDestinationPaymentId = 981_005L
        val incomingTransactionId = 981_006L
        val incomingTransferId = 981_007L

        val backup = JSONObject()
            .put("invoices", JSONArray()
                .put(JSONObject()
                    .put("id", incomingSourceInvoiceId)
                    .put("invoiceNumber", sourceInvoiceNumber)
                    .put("type", "فروش")
                    .put("finalTotal", 100_000L)
                    .put("paidAmount", 0L)
                    .put("remainingBalance", 100_000L)
                    .put("status", "قطعی"))
                .put(JSONObject()
                    .put("id", incomingDestinationInvoiceId)
                    .put("invoiceNumber", destinationInvoiceNumber)
                    .put("type", "خرید")
                    .put("finalTotal", 100_000L)
                    .put("paidAmount", 0L)
                    .put("remainingBalance", 100_000L)
                    .put("status", "قطعی")))
            .put("cheques", JSONArray().put(
                JSONObject()
                    .put("id", incomingChequeId)
                    .put("chequeNumber", "RESTORE-TRANSFER-CHEQUE-01")
                    .put("amount", 50_000L)
                    .put("bankName", "بانک آزمون")
                    .put("dueDateShamsi", "1405/10/20")
                    .put("type", ChequeType.RECEIVABLE)
                    .put("status", ChequeStatus.TRANSFERRED)
                    .put("invoiceNumber", sourceInvoiceNumber)
                    .put("invoiceId", incomingSourceInvoiceId)
            ))
            .put("payments", JSONArray()
                .put(JSONObject()
                    .put("id", incomingSourcePaymentId)
                    .put("invoiceId", incomingSourceInvoiceId)
                    .put("invoiceNumber", sourceInvoiceNumber)
                    .put("method", PaymentMethod.CHEQUE)
                    .put("amount", 50_000L)
                    .put("chequeId", incomingChequeId)
                    .put("trackingNumber", "RESTORE-TRANSFER-CHEQUE-01"))
                .put(JSONObject()
                    .put("id", incomingDestinationPaymentId)
                    .put("invoiceId", incomingDestinationInvoiceId)
                    .put("invoiceNumber", destinationInvoiceNumber)
                    .put("method", PaymentMethod.RECEIVED_CHEQUE)
                    .put("amount", 50_000L)
                    .put("chequeId", incomingChequeId)
                    .put("trackingNumber", "RESTORE-TRANSFER-CHEQUE-01")))
            .put("transactions", JSONArray().put(
                JSONObject()
                    .put("id", incomingTransactionId)
                    .put("type", "پرداخت_به_تأمین_کننده")
                    .put("amount", 50_000L)
                    .put("paymentMethod", PaymentMethod.RECEIVED_CHEQUE)
                    .put("referenceInvoiceNumber", destinationInvoiceNumber)
                    .put("trackingNumber", "RESTORE-TRANSFER-CHEQUE-01")
                    .put("invoicePaymentId", incomingDestinationPaymentId)
            ))
            .put("cheque_transfers", JSONArray().put(
                JSONObject()
                    .put("id", incomingTransferId)
                    .put("chequeId", incomingChequeId)
                    .put("sourceInvoiceId", incomingSourceInvoiceId)
                    .put("sourceInvoicePaymentId", incomingSourcePaymentId)
                    .put("destinationType", ChequeTransferDestination.PURCHASE_INVOICE)
                    .put("destinationInvoiceId", incomingDestinationInvoiceId)
                    .put("destinationInvoicePaymentId", incomingDestinationPaymentId)
                    .put("destinationFinancialTransactionId", incomingTransactionId)
                    .put("recipientName", "تأمین‌کننده بازیابی")
                    .put("amount", 50_000L)
                    .put("transferredDateShamsi", "1405/09/06")
                    .put("status", ChequeTransferStatus.ACTIVE)
            ))

        assertTrue(repository.getPaymentsForInvoiceDirect(sourceInvoiceId).isEmpty())
        assertTrue(repository.getPaymentsForInvoiceDirect(destinationInvoiceId).isEmpty())
        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))

        assertTrue(repository.getPaymentsForInvoiceDirect(sourceInvoiceId).isEmpty())
        assertTrue(repository.getPaymentsForInvoiceDirect(destinationInvoiceId).isEmpty())
        assertTrue(db.chequeDao().getAllChequesDirect().isEmpty())
        assertTrue(db.chequeTransferDao().getAllTransfersDirect().isEmpty())
        assertTrue(db.transactionDao().getAllTransactionsDirect().isEmpty())
    }

    @Test
    fun test_restore_maps_cheque_transfer_transaction_to_generated_local_id() = runBlocking {
        val sourceChequeId = 970_001L
        val sourceTransactionId = 970_002L
        val sourceTransferId = 970_003L
        val backup = JSONObject()
            .put("cheques", JSONArray().put(
                JSONObject()
                    .put("id", sourceChequeId)
                    .put("chequeNumber", "RESTORE-TX-MAP-CHEQUE")
                    .put("amount", 25_000L)
                    .put("bankName", "بانک آزمون")
                    .put("dueDateShamsi", "1405/10/20")
                    .put("type", ChequeType.RECEIVABLE)
                    .put("status", ChequeStatus.TRANSFERRED)
            ))
            .put("transactions", JSONArray().put(
                JSONObject()
                    .put("id", sourceTransactionId)
                    .put("type", "هزینه")
                    .put("amount", 25_000L)
                    .put("category", "هزینه چک")
                    .put("paymentMethod", PaymentMethod.RECEIVED_CHEQUE)
                    .put("trackingNumber", "RESTORE-TX-MAP-CHEQUE")
                    .put("description", "هزینه مرتبط با چک")
                    .put("timestamp", 1_700_000_000_000L)
                    .put("dateShamsi", "1405/09/10")
            ))
            .put("cheque_transfers", JSONArray().put(
                JSONObject()
                    .put("id", sourceTransferId)
                    .put("chequeId", sourceChequeId)
                    .put("destinationType", ChequeTransferDestination.EXPENSE)
                    .put("destinationFinancialTransactionId", sourceTransactionId)
                    .put("recipientName", "گیرنده آزمون")
                    .put("amount", 25_000L)
                    .put("transferredDateShamsi", "1405/09/10")
                    .put("status", ChequeTransferStatus.ACTIVE)
            ))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val restoredTransaction = db.transactionDao().getAllTransactionsDirect().single()
        val restoredTransfer = db.chequeTransferDao().getAllTransfersDirect().single()
        assertNotEquals(sourceTransactionId, restoredTransaction.id)
        assertEquals(restoredTransaction.id, restoredTransfer.destinationFinancialTransactionId)
    }

    @Test
    fun test_restore_rejects_ambiguous_transaction_identity_for_cheque_transfer_and_rolls_back() = runBlocking {
        val timestamp = 1_700_000_000_000L
        val description = "تراکنش هزینه چک مبهم"
        val tracking = "AMBIGUOUS-RESTORE-TX"
        val localTransaction = FinancialTransaction(
            type = "هزینه",
            amount = 31_000L,
            category = "هزینه چک",
            paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
            trackingNumber = tracking,
            description = description,
            timestamp = timestamp,
            dateShamsi = "1405/09/11"
        )
        db.transactionDao().insertTransaction(localTransaction)
        db.transactionDao().insertTransaction(localTransaction)
        val transactionsBefore = db.transactionDao().getAllTransactionsDirect()
        val chequesBefore = db.chequeDao().getAllChequesDirect().size
        val sourceChequeId = 980_001L
        val sourceTransactionId = 980_002L
        val backup = JSONObject()
            .put("cheques", JSONArray().put(
                JSONObject()
                    .put("id", sourceChequeId)
                    .put("chequeNumber", "AMBIGUOUS-RESTORE-CHEQUE")
                    .put("amount", 31_000L)
                    .put("bankName", "بانک آزمون")
                    .put("dueDateShamsi", "1405/10/21")
                    .put("type", ChequeType.RECEIVABLE)
                    .put("status", ChequeStatus.TRANSFERRED)
            ))
            .put("transactions", JSONArray().put(
                JSONObject()
                    .put("id", sourceTransactionId)
                    .put("type", "هزینه")
                    .put("amount", 31_000L)
                    .put("customerName", "")
                    .put("bankAccountName", "")
                    .put("category", "هزینه چک")
                    .put("paymentMethod", PaymentMethod.RECEIVED_CHEQUE)
                    .put("referenceInvoiceNumber", "")
                    .put("trackingNumber", tracking)
                    .put("description", description)
                    .put("timestamp", timestamp)
                    .put("dateShamsi", "1405/09/11")
            ))
            .put("cheque_transfers", JSONArray().put(
                JSONObject()
                    .put("id", 980_003L)
                    .put("chequeId", sourceChequeId)
                    .put("destinationType", ChequeTransferDestination.EXPENSE)
                    .put("destinationFinancialTransactionId", sourceTransactionId)
                    .put("recipientName", "گیرنده آزمون")
                    .put("amount", 31_000L)
                    .put("transferredDateShamsi", "1405/09/11")
                    .put("status", ChequeTransferStatus.ACTIVE)
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(transactionsBefore, db.transactionDao().getAllTransactionsDirect())
        assertEquals(chequesBefore, db.chequeDao().getAllChequesDirect().size)
        assertTrue(db.chequeTransferDao().getAllTransfersDirect().isEmpty())
    }


    @Test
    fun test_restore_deduplicates_identical_active_cheque_transfer_across_devices() = runBlocking {
        val localChequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "XDEV03-DUPLICATE-CHEQUE",
                amount = 72_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/22",
                type = ChequeType.RECEIVABLE,
                status = ChequeStatus.TRANSFERRED
            )
        )
        val localTransfer = ChequeTransferRecord(
            chequeId = localChequeId,
            destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده یکسان",
            amount = 72_000L,
            transferredDateShamsi = "1405/09/12",
            status = ChequeTransferStatus.ACTIVE
        )
        repository.insertChequeTransfersDirect(listOf(localTransfer))
        val savedTransfer = db.chequeTransferDao().getAllTransfersDirect().single()
        val backup = JSONObject()
            .put("cheques", JSONArray().put(
                JSONObject()
                    .put("id", 990_301L)
                    .put("chequeNumber", "XDEV03-DUPLICATE-CHEQUE")
                    .put("amount", 72_000L)
                    .put("bankName", "بانک آزمون")
                    .put("dueDateShamsi", "1405/10/22")
                    .put("type", ChequeType.RECEIVABLE)
                    .put("status", ChequeStatus.TRANSFERRED)
            ))
            .put("cheque_transfers", JSONArray().put(
                JSONObject()
                    .put("id", 990_302L)
                    .put("chequeId", 990_301L)
                    .put("destinationType", ChequeTransferDestination.MANUAL)
                    .put("recipientName", "گیرنده یکسان")
                    .put("amount", 72_000L)
                    .put("transferredDateShamsi", "1405/09/12")
                    .put("status", ChequeTransferStatus.ACTIVE)
            ))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        val transfersAfter = db.chequeTransferDao().getAllTransfersDirect()
        assertEquals(1, transfersAfter.size)
        assertEquals(savedTransfer.id, transfersAfter.single().id)
        assertEquals(localChequeId, transfersAfter.single().chequeId)
    }

    @Test
    fun test_restore_rejects_unmapped_transfer_invoice_id_collision_and_rolls_back() = runBlocking {
        val localInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LOCAL-TRANSFER-INVOICE-IDENTITY-01",
                type = "خرید",
                customerName = "فاکتور محلی نامرتبط",
                dateShamsi = "1405/09/13",
                finalTotal = 83_000L
            ),
            emptyList()
        )
        val localChequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "LOCAL-TRANSFER-CHEQUE-IDENTITY-01",
                amount = 83_000L,
                bankName = "بانک آزمون",
                drawerName = "دارنده چک",
                dueDateShamsi = "1405/10/23",
                type = ChequeType.RECEIVABLE,
                status = ChequeStatus.TRANSFERRED
            )
        )
        val invoicesBefore = db.invoiceDao().getAllInvoicesDirect()
        val chequesBefore = db.chequeDao().getAllChequesDirect()
        val transfersBefore = db.chequeTransferDao().getAllTransfersDirect()

        // Deliberately omit the invoices array: this source-device invoice ID
        // collides numerically with an unrelated invoice already on this device.
        val backup = JSONObject()
            .put("version", 6)
            .put("schemaVersion", 6)
            .put("transactions", JSONArray())
            .put("returned_cheque_cases", JSONArray())
            .put("returned_cheque_case_events", JSONArray())
            .put("cheque_transfers", JSONArray().put(
                JSONObject()
                    .put("id", 990_403L)
                    .put("chequeId", localChequeId)
                    .put("sourceInvoiceId", localInvoiceId)
                    .put("destinationType", ChequeTransferDestination.MANUAL)
                    .put("recipientName", "گیرنده فایل پشتیبان")
                    .put("amount", 83_000L)
                    .put("transferredDateShamsi", "1405/09/13")
                    .put("status", ChequeTransferStatus.ACTIVE)
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(invoicesBefore, db.invoiceDao().getAllInvoicesDirect())
        assertEquals(chequesBefore, db.chequeDao().getAllChequesDirect())
        assertEquals(transfersBefore, db.chequeTransferDao().getAllTransfersDirect())
    }

    @Test
    fun test_restore_rejects_sales_and_purchase_returns_with_unmapped_source_invoice_id_collisions() = runBlocking {
        // These destination invoices deliberately use IDs that a partial source backup
        // claims as source IDs. Their type/status are otherwise valid, so only an actual
        // source-in-backup mapping can distinguish identity from a numeric collision.
        db.invoiceDao().insertInvoices(
            listOf(
                Invoice(
                    id = 5_001L,
                    invoiceNumber = "LOCAL-SALE-SOURCE-ID-COLLISION-01",
                    type = "فروش",
                    status = "قطعی"
                ),
                Invoice(
                    id = 5_002L,
                    invoiceNumber = "LOCAL-PURCHASE-SOURCE-ID-COLLISION-01",
                    type = "خرید",
                    status = "قطعی"
                )
            )
        )
        val invoicesBefore = db.invoiceDao().getAllInvoicesDirect()
        val customersBefore = db.customerDao().getAllCustomersDirect()

        val cases = listOf(
            Triple("برگشت_فروش", 5_001L, "UNMAPPED-SALES-RETURN-01"),
            Triple("برگشت_خرید", 5_002L, "UNMAPPED-PURCHASE-RETURN-01")
        )
        cases.forEachIndexed { index, (returnType, sourceInvoiceId, returnNumber) ->
            val backup = JSONObject()
                .put("version", 6)
                .put("schemaVersion", 6)
                .put("customers", JSONArray().put(
                    JSONObject()
                        .put("id", 9_904_100L + index)
                        .put("name", "طرف حساب آزمایشی بازیابی")
                        .put("type", "مشتری")
                        .put("currentBalance", 0L)
                ))
                .put("invoices", JSONArray().put(
                    JSONObject()
                        .put("id", 9_904_200L + index)
                        .put("invoiceNumber", returnNumber)
                        .put("type", returnType)
                        .put("status", "قطعی")
                        .put("sourceInvoiceId", sourceInvoiceId)
                ))
                .put("transactions", JSONArray())
                .put("returned_cheque_cases", JSONArray())
                .put("returned_cheque_case_events", JSONArray())

            // The invoice array contains only the return, not its source. A raw numeric
            // collision with a local invoice must never be treated as a valid relationship.
            assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
            assertEquals(invoicesBefore, db.invoiceDao().getAllInvoicesDirect())
            assertEquals(customersBefore, db.customerDao().getAllCustomersDirect())
            assertNull(db.invoiceDao().getInvoiceByNumberDirect(returnNumber))
        }
    }

    @Test
    fun test_restore_rejects_conflicting_active_cheque_transfer_for_same_cheque_and_rolls_back() = runBlocking {
        val localChequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "XDEV03-CONFLICT-CHEQUE",
                amount = 83_000L,
                bankName = "بانک آزمون",
                dueDateShamsi = "1405/10/23",
                type = ChequeType.RECEIVABLE,
                status = ChequeStatus.TRANSFERRED
            )
        )
        repository.insertChequeTransfersDirect(listOf(
            ChequeTransferRecord(
                chequeId = localChequeId,
                destinationType = ChequeTransferDestination.MANUAL,
                recipientName = "گیرنده اول",
                amount = 83_000L,
                transferredDateShamsi = "1405/09/13",
                status = ChequeTransferStatus.ACTIVE
            )
        ))
        val transfersBefore = db.chequeTransferDao().getAllTransfersDirect()
        val chequesBefore = db.chequeDao().getAllChequesDirect()
        val backup = JSONObject()
            .put("cheques", JSONArray().put(
                JSONObject()
                    .put("id", 990_401L)
                    .put("chequeNumber", "XDEV03-CONFLICT-CHEQUE")
                    .put("amount", 83_000L)
                    .put("bankName", "بانک آزمون")
                    .put("dueDateShamsi", "1405/10/23")
                    .put("type", ChequeType.RECEIVABLE)
                    .put("status", ChequeStatus.TRANSFERRED)
            ))
            .put("cheque_transfers", JSONArray().put(
                JSONObject()
                    .put("id", 990_402L)
                    .put("chequeId", 990_401L)
                    .put("destinationType", ChequeTransferDestination.MANUAL)
                    .put("recipientName", "گیرنده متفاوت")
                    .put("amount", 83_000L)
                    .put("transferredDateShamsi", "1405/09/13")
                    .put("status", ChequeTransferStatus.ACTIVE)
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(transfersBefore, db.chequeTransferDao().getAllTransfersDirect())
        assertEquals(chequesBefore, db.chequeDao().getAllChequesDirect())
    }



    @Test
    fun test_account_transfer_rolls_back_source_debit_when_destination_balance_overflows(): Unit = runBlocking {
        val sourceId = repository.saveAccount(
            BankAccount(title = "حساب مبدأ سرریز", type = "بانک", currentBalance = 500L)
        )
        val destinationId = repository.saveAccount(
            BankAccount(title = "حساب مقصد سرریز", type = "بانک", currentBalance = Long.MAX_VALUE)
        )
        val transactionsBefore = db.transactionDao().getAllTransactionsDirect()

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.transferBetweenAccounts(sourceId, destinationId, 1L, "آزمون بازگشت اتمیک سرریز")
            }
        }

        assertEquals(500L, repository.getAccountByIdDirect(sourceId)!!.currentBalance)
        assertEquals(Long.MAX_VALUE, repository.getAccountByIdDirect(destinationId)!!.currentBalance)
        assertEquals(transactionsBefore, db.transactionDao().getAllTransactionsDirect())
    }


    @Test
    fun test_restore_rejects_note_id_collision_with_different_creation_timestamp_and_rolls_back() = runBlocking {
        val noteId = repository.saveNote(
            Note(
                title = "یادداشت محلی",
                content = "متن اصلی",
                dateShamsi = "1405/10/20",
                timestamp = 1_735_689_600_111L
            )
        )
        val notesBefore = db.noteDao().getAllNotesDirect()
        val auditBefore = db.auditLogDao().getAllDirect()
        val backup = JSONObject().put("notes", JSONArray().put(
            JSONObject()
                .put("id", noteId)
                .put("title", "یادداشت دستگاه دیگر")
                .put("content", "محتوای متفاوت")
                .put("dateShamsi", "1405/10/21")
                .put("timestamp", 1_735_689_600_222L)
        ))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(notesBefore, db.noteDao().getAllNotesDirect())
        assertEquals(auditBefore, db.auditLogDao().getAllDirect())
        assertEquals("یادداشت محلی", db.noteDao().getNoteByIdDirect(noteId)!!.title)
    }


    @Test
    fun test_transfer_restore_plan_rejects_invalid_transfer_fields_and_accepts_supported_destinations() {
        val base = ChequeTransferRecord(
            id = 1001L, chequeId = 2001L,
            destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده", amount = 75_000L,
            transferredDateShamsi = "1405/10/20"
        )
        validateChequeTransferRestoreRecord(base)
        validateChequeTransferRestoreRecord(base.copy(
            destinationType = ChequeTransferDestination.EXPENSE,
            destinationFinancialTransactionId = 3001L
        ))
        validateChequeTransferRestoreRecord(base.copy(
            destinationType = ChequeTransferDestination.PURCHASE_INVOICE,
            destinationInvoiceId = 4001L,
            destinationInvoicePaymentId = 5001L,
            destinationFinancialTransactionId = 6001L
        ))
        validateChequeTransferRestoreRecord(base.copy(
            status = ChequeTransferStatus.RETURNED_TO_BUSINESS,
            returnedDateShamsi = "1405/10/21"
        ))

        val invalidRows = listOf(
            base.copy(chequeId = 0L),
            base.copy(amount = 0L),
            base.copy(recipientName = "  "),
            base.copy(destinationType = "مقصد_ناشناخته"),
            base.copy(status = "وضعیت_ناشناخته"),
            base.copy(transferredDateShamsi = "1405/12/30"),
            base.copy(returnedDateShamsi = "1405/12/30"),
            base.copy(sourceInvoicePaymentId = 7001L),
            base.copy(destinationInvoicePaymentId = 8001L),
            base.copy(destinationType = ChequeTransferDestination.EXPENSE),
            base.copy(destinationFinancialTransactionId = 9001L),
            base.copy(destinationType = ChequeTransferDestination.PURCHASE_INVOICE)
        )
        invalidRows.forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                planChequeTransferRestore(listOf(invalid), emptyList())
            }
        }
    }

    @Test
    fun test_transfer_restore_plan_maps_cross_device_active_duplicate_to_local_id() {
        val local = ChequeTransferRecord(
            id = 410L, chequeId = 51L, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده", amount = 90_000L, transferredDateShamsi = "1405/09/20"
        )
        val source = local.copy(id = 920L, createdAt = local.createdAt + 99L)
        val plan = planChequeTransferRestore(listOf(source), listOf(local))
        assertTrue(plan.recordsToInsert.isEmpty())
        assertEquals(410L, plan.sourceToLocalId[920L])
    }

    @Test
    fun test_transfer_restore_plan_maps_duplicate_incoming_active_rows_to_one_insert() {
        val first = ChequeTransferRecord(
            id = 501L, chequeId = 61L, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده مشترک", amount = 120_000L, transferredDateShamsi = "1405/09/21"
        )
        val replay = first.copy(id = 502L, createdAt = first.createdAt + 5L)
        val plan = planChequeTransferRestore(listOf(first, replay), emptyList())
        assertEquals(listOf(first), plan.recordsToInsert)
        assertEquals(501L, plan.sourceToLocalId[501L])
        assertEquals(501L, plan.sourceToLocalId[502L])
    }

    @Test
    fun test_transfer_restore_plan_preserves_distinct_historical_rows() {
        val historicalOne = ChequeTransferRecord(
            id = 601L, chequeId = 71L, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده", amount = 30_000L, transferredDateShamsi = "1405/08/01",
            status = ChequeTransferStatus.RETURNED_TO_BUSINESS
        )
        val historicalTwo = historicalOne.copy(id = 602L)
        val plan = planChequeTransferRestore(listOf(historicalOne, historicalTwo), emptyList())
        assertEquals(listOf(historicalOne, historicalTwo), plan.recordsToInsert)
        assertEquals(601L, plan.sourceToLocalId[601L])
        assertEquals(602L, plan.sourceToLocalId[602L])
    }

    @Test
    fun test_transfer_restore_plan_rejects_ambiguous_existing_active_rows() {
        val first = ChequeTransferRecord(
            id = 701L, chequeId = 81L, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده", amount = 45_000L, transferredDateShamsi = "1405/09/22"
        )
        val second = first.copy(id = 702L)
        val source = first.copy(id = 901L)
        assertThrows(IllegalArgumentException::class.java) {
            planChequeTransferRestore(listOf(source), listOf(first, second))
        }
    }

    @Test
    fun test_transfer_restore_plan_rejects_duplicate_source_ids_and_conflicting_id_collision() {
        val first = ChequeTransferRecord(
            id = 801L, chequeId = 91L, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "گیرنده اول", amount = 55_000L, transferredDateShamsi = "1405/09/23"
        )
        val duplicateId = first.copy(recipientName = "گیرنده دوم")
        assertThrows(IllegalArgumentException::class.java) {
            planChequeTransferRestore(listOf(first, duplicateId), emptyList())
        }
        assertThrows(IllegalArgumentException::class.java) {
            planChequeTransferRestore(listOf(first.copy(recipientName = "تعارض")), listOf(first))
        }
    }

    @Test
    fun test_returned_cheque_case_restore_maps_cross_device_case_and_requires_exact_snapshot() {
        val local = ReturnedChequeCase(
            id = 41L, originalChequeId = 51L, customerId = 61L,
            originalChequeNumberSnapshot = "CHK-51", drawerNameSnapshot = "مشتری",
            faceAmount = 900_000L, currency = "IRR", openedAt = 100L,
            openedDateShamsi = "1405/10/01"
        )
        val source = local.copy(id = 91L, state = ReturnedChequeCaseState.PARTIALLY_SETTLED, updatedAt = 500L)
        val plan = planReturnedChequeRestore(listOf(source), listOf(local), emptyList(), emptyList(), emptyMap())
        assertEquals(41L, plan.caseSourceToLocalId[91L])
        assertTrue(plan.casesToInsert.isEmpty())

        assertThrows(IllegalArgumentException::class.java) {
            planReturnedChequeRestore(
                listOf(source.copy(faceAmount = 901_000L)), listOf(local),
                emptyList(), emptyList(), emptyMap()
            )
        }
    }

    @Test
    fun test_returned_cheque_case_readback_preserves_newer_existing_state_and_verifies_new_rows() {
        val existing = ReturnedChequeCase(
            id = 41L, originalChequeId = 51L, customerId = 61L,
            originalChequeNumberSnapshot = "CHK-51", drawerNameSnapshot = "مشتری",
            faceAmount = 900_000L, currency = "IRR", openedAt = 100L,
            openedDateShamsi = "1405/10/01",
            state = ReturnedChequeCaseState.PARTIALLY_SETTLED,
            updatedAt = 700L
        )
        val olderSource = existing.copy(
            id = 91L, state = ReturnedChequeCaseState.OPEN_UNRESOLVED, updatedAt = 300L
        )

        assertTrue(matchesReturnedChequeCaseRestoreReadback(olderSource, existing, existing))
        assertFalse(matchesReturnedChequeCaseRestoreReadback(
            olderSource, existing.copy(state = ReturnedChequeCaseState.CLOSED), existing
        ))

        val inserted = olderSource.copy(id = 0L)
        assertTrue(matchesReturnedChequeCaseRestoreReadback(olderSource, inserted.copy(id = 101L), null))
        assertFalse(matchesReturnedChequeCaseRestoreReadback(
            olderSource, inserted.copy(id = 101L, updatedAt = 301L), null
        ))
    }

    @Test
    fun test_returned_cheque_event_restore_maps_transfer_and_existing_idempotent_event() {
        val localCase = ReturnedChequeCase(
            id = 10L, originalChequeId = 20L, customerId = 30L,
            originalChequeNumberSnapshot = "CHK-20", drawerNameSnapshot = "مشتری",
            faceAmount = 1_000L, currency = "IRR", openedAt = 100L,
            openedDateShamsi = "1405/10/01"
        )
        val sourceCase = localCase.copy(id = 110L)
        val transfer = ChequeTransferRecord(
            id = 700L, chequeId = 20L, destinationType = ChequeTransferDestination.MANUAL,
            recipientName = "طرف حساب آزمایشی", amount = 1_000L,
            transferredDateShamsi = "1405/10/02"
        )
        val localEvent = ReturnedChequeCaseEvent(
            id = 800L, caseId = 10L,
            eventType = ReturnedChequeCaseEventType.RETURNED_BY_ENDORSER_TO_BUSINESS,
            effectiveAt = 120L, effectiveDateShamsi = "1405/10/02",
            createdAt = 121L, idempotencyKey = "return-event-1",
            originalChequeId = 20L, sourceTransferRecordId = 700L
        )
        val sourceTransfer = transfer.copy(id = 77L, createdAt = transfer.createdAt + 99L)
        val transferPlan = planChequeTransferRestore(listOf(sourceTransfer), listOf(transfer))
        assertTrue(transferPlan.recordsToInsert.isEmpty())
        assertEquals(700L, transferPlan.sourceToLocalId[77L])

        val sourceEvent = localEvent.copy(id = 900L, caseId = 110L, sourceTransferRecordId = 77L)
        val casePlan = planReturnedChequeRestore(
            listOf(sourceCase), listOf(localCase), listOf(sourceEvent), listOf(localEvent),
            transferPlan.sourceToLocalId
        )
        val (toInsert, eventMap) = planReturnedChequeEventRestore(
            listOf(sourceEvent), listOf(localEvent), casePlan.caseSourceToLocalId,
            transferPlan.sourceToLocalId
        )
        assertTrue(toInsert.isEmpty())
        assertEquals(800L, eventMap[900L])
    }

    @Test
    fun test_returned_cheque_event_restore_rejects_same_idempotency_key_with_different_payload() {
        val localCase = ReturnedChequeCase(
            id = 10L, originalChequeId = 20L, customerId = 30L,
            originalChequeNumberSnapshot = "CHK-20", drawerNameSnapshot = "مشتری",
            faceAmount = 1_000L, currency = "IRR", openedAt = 100L,
            openedDateShamsi = "1405/10/01"
        )
        val localEvent = ReturnedChequeCaseEvent(
            id = 800L, caseId = 10L,
            eventType = ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
            amount = 100L, effectiveAt = 120L, effectiveDateShamsi = "1405/10/02",
            createdAt = 121L, idempotencyKey = "same-key"
        )
        val conflict = localEvent.copy(id = 900L, amount = 200L)
        assertThrows(IllegalArgumentException::class.java) {
            planReturnedChequeEventRestore(listOf(conflict), listOf(localEvent), mapOf(110L to 10L), emptyMap())
        }
    }

    @Test
    fun test_returned_cheque_event_restore_orders_reversal_dependencies_and_rejects_missing_transfer_map() {
        val base = ReturnedChequeCaseEvent(
            id = 100L, caseId = 10L,
            eventType = ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
            amount = 100L, effectiveAt = 120L, effectiveDateShamsi = "1405/10/02",
            createdAt = 121L, idempotencyKey = "base-event"
        )
        val reversal = base.copy(
            id = 101L, eventType = ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_BANK_RETURNED,
            amount = null, effectiveAt = 130L, createdAt = 131L,
            idempotencyKey = "reverse-event", reversesEventId = 100L
        )
        val (items, mapped) = planReturnedChequeEventRestore(
            listOf(reversal, base), emptyList(), mapOf(10L to 20L), emptyMap()
        )
        assertEquals(listOf(100L, 101L), items.map { it.sourceId })
        assertEquals(100L, items[1].reversesSourceEventId)
        assertTrue(mapped.isEmpty())

        val transferLinked = base.copy(id = 102L, idempotencyKey = "transfer-linked", sourceTransferRecordId = 55L)
        assertThrows(IllegalArgumentException::class.java) {
            planReturnedChequeEventRestore(listOf(transferLinked), emptyList(), mapOf(10L to 20L), emptyMap())
        }
    }


    @Test
    fun test_returned_cheque_event_restore_order_waits_for_predecessor_even_when_timestamp_is_earlier() {
        val predecessor = ReturnedChequeCaseEvent(
            id = 501L, caseId = 40L,
            eventType = ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
            amount = 250L, effectiveAt = 300L, effectiveDateShamsi = "1405/10/03",
            createdAt = 301L, idempotencyKey = "ordered-predecessor"
        )
        val reversal = predecessor.copy(
            id = 502L,
            eventType = ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_BANK_RETURNED,
            amount = null, effectiveAt = 100L, createdAt = 101L,
            idempotencyKey = "ordered-reversal", reversesEventId = predecessor.id
        )
        val independent = predecessor.copy(
            id = 503L, effectiveAt = 200L, createdAt = 201L,
            idempotencyKey = "ordered-independent"
        )

        val ordered = orderReturnedChequeEventsForRestore(
            listOf(reversal, independent, predecessor)
        )
        assertEquals(listOf(503L, 501L, 502L), ordered.map { it.id })
        assertEquals(501L, ordered.last().reversesEventId)
    }

    @Test
    fun test_returned_cheque_event_restore_order_rejects_cycles_and_missing_predecessors() {
        val first = ReturnedChequeCaseEvent(
            id = 601L, caseId = 40L, eventType = ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
            effectiveAt = 100L, effectiveDateShamsi = "1405/10/01",
            createdAt = 100L, idempotencyKey = "cycle-first", reversesEventId = 602L
        )
        val second = first.copy(id = 602L, idempotencyKey = "cycle-second", reversesEventId = 601L)
        assertThrows(IllegalArgumentException::class.java) {
            orderReturnedChequeEventsForRestore(listOf(first, second))
        }
        assertThrows(IllegalArgumentException::class.java) {
            orderReturnedChequeEventsForRestore(listOf(first.copy(reversesEventId = 999L)))
        }
    }




    @Test
    fun test_returned_cheque_event_planners_reject_cross_case_reversal() {
        val predecessor = ReturnedChequeCaseEvent(
            id = 710L, caseId = 40L,
            eventType = ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
            amount = 100L, effectiveAt = 100L, effectiveDateShamsi = "1405/10/01",
            createdAt = 100L, idempotencyKey = "cross-case-predecessor"
        )
        val reversal = predecessor.copy(
            id = 711L, caseId = 41L,
            eventType = ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_BANK_RETURNED,
            idempotencyKey = "cross-case-reversal", reversesEventId = predecessor.id
        )
        assertThrows(IllegalArgumentException::class.java) {
            planReturnedChequeEventRestore(
                listOf(predecessor, reversal), emptyList(),
                mapOf(40L to 400L, 41L to 410L), emptyMap()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            orderReturnedChequeEventsForRestore(listOf(predecessor, reversal))
        }
    }

    @Test
    fun test_returned_cheque_event_restore_rejects_unmapped_transfer_reference() {
        val transferLinked = ReturnedChequeCaseEvent(
            id = 720L, caseId = 42L,
            eventType = ReturnedChequeCaseEventType.SUPPLIER_SETTLEMENT,
            amount = 100L, effectiveAt = 100L, effectiveDateShamsi = "1405/10/01",
            createdAt = 100L, idempotencyKey = "dangling-transfer-reference",
            sourceTransferRecordId = 9999L
        )
        assertThrows(IllegalArgumentException::class.java) {
            planReturnedChequeEventRestore(
                listOf(transferLinked), emptyList(), mapOf(42L to 420L), emptyMap()
            )
        }
    }

    @Test
    fun test_v6_restore_inserts_reversal_chain_remaps_linked_transaction_and_replays_idempotently(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون بازیابی رویداد"))
        val chequeId = repository.saveCheque(
            Cheque(chequeNumber = "V6-RESTORE-CHAIN-01", amount = 1_000L,
                bankName = "بانک آزمون", drawerName = "مشتری آزمون", dueDateShamsi = "1405/10/20")
        )
        fun caseRow(sourceId: Long) = JSONObject()
            .put("id", sourceId).put("originalChequeId", chequeId).put("customerId", customerId)
            .put("originalChequeNumberSnapshot", "V6-RESTORE-CHAIN-01")
            .put("drawerNameSnapshot", "مشتری آزمون").put("faceAmount", 1_000L)
            .put("currency", "IRR").put("openedAt", 100L).put("openedDateShamsi", "1405/10/01")
            .put("state", ReturnedChequeCaseState.OPEN_UNRESOLVED).put("updatedAt", 100L)
        fun receiptEvent(sourceId: Long, sourceCaseId: Long) = JSONObject()
            .put("id", sourceId).put("caseId", sourceCaseId)
            .put("eventType", ReturnedChequeCaseEventType.CUSTOMER_RECEIPT).put("amount", 100L)
            .put("effectiveAt", 200L).put("effectiveDateShamsi", "1405/10/02")
            .put("createdAt", 201L).put("idempotencyKey", "v6-restore-chain-receipt")
            .put("actor", "test").put("source", "integration")
        fun reversalEvent(sourceId: Long, sourceCaseId: Long, predecessorId: Long) = JSONObject()
            .put("id", sourceId).put("caseId", sourceCaseId)
            .put("eventType", ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_BANK_RETURNED)
            .put("effectiveAt", 150L).put("effectiveDateShamsi", "1405/10/03")
            .put("createdAt", 202L).put("idempotencyKey", "v6-restore-chain-reversal")
            .put("reversesEventId", predecessorId).put("actor", "test").put("source", "integration")
        fun linkedTransaction(sourceId: Long, sourceEventId: Long) = JSONObject()
            .put("id", sourceId).put("type", "دریافت_از_مشتری").put("amount", 100L)
            .put("customerId", customerId).put("customerName", "مشتری آزمون بازیابی رویداد")
            .put("paymentMethod", "نقدی").put("description", "تراکنش متصل به رویداد")
            .put("timestamp", 201L).put("dateShamsi", "1405/10/02")
            .put("returnedChequeCaseEventId", sourceEventId)
        fun backup(caseId: Long, receiptId: Long, reversalId: Long, txId: Long): String =
            JSONObject().put("version", 6).put("schemaVersion", 6)
                .put("returned_cheque_cases", JSONArray().put(caseRow(caseId)))
                .put("returned_cheque_case_events",
                    JSONArray().put(reversalEvent(reversalId, caseId, receiptId))
                        .put(receiptEvent(receiptId, caseId)))
                .put("transactions", JSONArray().put(linkedTransaction(txId, receiptId))).toString()

        assertTrue(BackupHelper.restoreBackupFromJson(backup(5001L, 6001L, 6002L, 7001L), repository))
        @Suppress("UNCHECKED_CAST")
        val firstSnapshot = repository.getAllDataForBackup()
        val casesAfterFirst = firstSnapshot["returned_cheque_cases"] as List<ReturnedChequeCase>
        val eventsAfterFirst = firstSnapshot["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>
        val transactionsAfterFirst = firstSnapshot["transactions"] as List<FinancialTransaction>
        assertEquals(1, casesAfterFirst.size)
        assertEquals(2, eventsAfterFirst.size)
        assertEquals(1, transactionsAfterFirst.size)
        val receipt = eventsAfterFirst.single { it.idempotencyKey == "v6-restore-chain-receipt" }
        val reversal = eventsAfterFirst.single { it.idempotencyKey == "v6-restore-chain-reversal" }
        assertEquals(receipt.id, reversal.reversesEventId)
        val linked = transactionsAfterFirst.single()
        assertEquals(receipt.id, linked.returnedChequeCaseEventId)
        assertNotEquals(7001L, linked.id)

        assertTrue(BackupHelper.restoreBackupFromJson(backup(5101L, 6101L, 6102L, 7101L), repository))
        @Suppress("UNCHECKED_CAST")
        val replaySnapshot = repository.getAllDataForBackup()
        assertEquals(1, (replaySnapshot["returned_cheque_cases"] as List<ReturnedChequeCase>).size)
        assertEquals(2, (replaySnapshot["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>).size)
        assertEquals(1, (replaySnapshot["transactions"] as List<FinancialTransaction>).size)
    }

    @Test
    fun test_v6_restore_rolls_back_case_and_events_when_linked_transaction_id_conflicts(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون بازگشت تراکنش"))
        val chequeId = repository.saveCheque(
            Cheque(chequeNumber = "V6-RESTORE-ROLLBACK-01", amount = 2_000L,
                bankName = "بانک آزمون", drawerName = "مشتری آزمون", dueDateShamsi = "1405/10/20")
        )
        repository.insertTransactionsDirect(
            listOf(FinancialTransaction(
                id = 8801L, type = "دریافت_از_مشتری", amount = 200L,
                customerId = customerId, customerName = "مشتری آزمون بازگشت تراکنش",
                paymentMethod = "نقدی", description = "تراکنش متصل به رویداد",
                timestamp = 311L, dateShamsi = "1405/10/05"
            ))
        )
        val caseRow = JSONObject()
            .put("id", 5801L).put("originalChequeId", chequeId).put("customerId", customerId)
            .put("originalChequeNumberSnapshot", "V6-RESTORE-ROLLBACK-01")
            .put("drawerNameSnapshot", "مشتری آزمون").put("faceAmount", 2_000L)
            .put("currency", "IRR").put("openedAt", 300L).put("openedDateShamsi", "1405/10/04")
            .put("state", ReturnedChequeCaseState.OPEN_UNRESOLVED).put("updatedAt", 300L)
        val eventRow = JSONObject()
            .put("id", 6801L).put("caseId", 5801L)
            .put("eventType", ReturnedChequeCaseEventType.CUSTOMER_RECEIPT).put("amount", 200L)
            .put("effectiveAt", 310L).put("effectiveDateShamsi", "1405/10/05")
            .put("createdAt", 311L).put("idempotencyKey", "v6-restore-rollback-event")
        val transactionRow = JSONObject()
            .put("id", 8801L).put("type", "دریافت_از_مشتری").put("amount", 200L)
            .put("customerId", customerId).put("customerName", "مشتری آزمون بازگشت تراکنش")
            .put("paymentMethod", "نقدی").put("description", "تراکنش متصل به رویداد")
            .put("timestamp", 311L).put("dateShamsi", "1405/10/05")
            .put("returnedChequeCaseEventId", 6801L)
        val backup = JSONObject().put("version", 6).put("schemaVersion", 6)
            .put("returned_cheque_cases", JSONArray().put(caseRow))
            .put("returned_cheque_case_events", JSONArray().put(eventRow))
            .put("transactions", JSONArray().put(transactionRow))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        @Suppress("UNCHECKED_CAST")
        val afterFailure = repository.getAllDataForBackup()
        assertTrue((afterFailure["returned_cheque_cases"] as List<ReturnedChequeCase>).isEmpty())
        assertTrue((afterFailure["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>).isEmpty())
        val preserved = (afterFailure["transactions"] as List<FinancialTransaction>).single { it.id == 8801L }
        assertEquals("دریافت_از_مشتری", preserved.type)
        assertNull(preserved.returnedChequeCaseEventId)
    }


    @Test
    fun test_v6_restore_rolls_back_dangling_replacement_cheque_reference() : Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون چک جایگزین ناموجود"))
        val originalChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "V6-DANGLING-REPLACEMENT-01",
                amount = 4_000L,
                bankName = "بانک آزمون",
                drawerName = "مشتری آزمون",
                dueDateShamsi = "1405/11/20"
            )
        )
        val caseRow = JSONObject()
            .put("id", 5901L).put("originalChequeId", originalChequeId).put("customerId", customerId)
            .put("originalChequeNumberSnapshot", "V6-DANGLING-REPLACEMENT-01")
            .put("drawerNameSnapshot", "مشتری آزمون").put("faceAmount", 4_000L)
            .put("currency", "IRR").put("openedAt", 400L).put("openedDateShamsi", "1405/11/04")
            .put("state", ReturnedChequeCaseState.OPEN_UNRESOLVED).put("updatedAt", 400L)
        val eventRow = JSONObject()
            .put("id", 6901L).put("caseId", 5901L)
            .put("eventType", ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_RECEIVED)
            .put("effectiveAt", 410L).put("effectiveDateShamsi", "1405/11/05")
            .put("createdAt", 411L).put("idempotencyKey", "v6-dangling-replacement-cheque")
            .put("originalChequeId", originalChequeId).put("replacementChequeId", 999_999L)
            .put("actor", "test").put("source", "integration")
        val backup = JSONObject().put("version", 6).put("schemaVersion", 6)
            .put("returned_cheque_cases", JSONArray().put(caseRow))
            .put("returned_cheque_case_events", JSONArray().put(eventRow))

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        @Suppress("UNCHECKED_CAST")
        val afterFailure = repository.getAllDataForBackup()
        assertTrue((afterFailure["returned_cheque_cases"] as List<ReturnedChequeCase>).isEmpty())
        assertTrue((afterFailure["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>).isEmpty())
        assertEquals(
            "V6-DANGLING-REPLACEMENT-01",
            (afterFailure["cheques"] as List<Cheque>).single { it.id == originalChequeId }.chequeNumber
        )
    }

    @Test
    fun test_v6_restore_remaps_replacement_cheque_id_across_devices(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون نگاشت چک جایگزین"))
        val originalChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "V6-REMAP-ORIGINAL-01",
                amount = 4_000L,
                bankName = "بانک آزمون",
                drawerName = "مشتری آزمون",
                dueDateShamsi = "1405/11/20",
                customerId = customerId,
                customerName = "مشتری آزمون نگاشت چک جایگزین"
            )
        )
        val replacementChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "V6-REMAP-REPLACEMENT-01",
                amount = 4_000L,
                bankName = "بانک آزمون",
                drawerName = "مشتری آزمون",
                dueDateShamsi = "1405/12/20",
                customerId = customerId,
                customerName = "مشتری آزمون نگاشت چک جایگزین"
            )
        )
        val sourceOriginalChequeId = 990_101L
        val sourceReplacementChequeId = 990_102L
        val sourceCaseId = 990_103L
        val sourceEventId = 990_104L

        fun sourceCheque(id: Long, number: String, dueDate: String) = JSONObject()
            .put("id", id)
            .put("chequeNumber", number)
            .put("amount", 4_000L)
            .put("bankName", "بانک آزمون")
            .put("drawerName", "مشتری آزمون")
            .put("dueDateShamsi", dueDate)
            .put("type", ChequeType.RECEIVABLE)
            .put("customerId", customerId)
            .put("customerName", "مشتری آزمون نگاشت چک جایگزین")

        val caseRow = JSONObject()
            .put("id", sourceCaseId)
            .put("originalChequeId", sourceOriginalChequeId)
            .put("customerId", customerId)
            .put("originalChequeNumberSnapshot", "V6-REMAP-ORIGINAL-01")
            .put("drawerNameSnapshot", "مشتری آزمون")
            .put("faceAmount", 4_000L)
            .put("currency", "IRR")
            .put("openedAt", 500L)
            .put("openedDateShamsi", "1405/11/04")
            .put("state", ReturnedChequeCaseState.OPEN_UNRESOLVED)
            .put("updatedAt", 500L)
        val eventRow = JSONObject()
            .put("id", sourceEventId)
            .put("caseId", sourceCaseId)
            .put("eventType", ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_RECEIVED)
            .put("effectiveAt", 510L)
            .put("effectiveDateShamsi", "1405/11/05")
            .put("createdAt", 511L)
            .put("idempotencyKey", "v6-replacement-cheque-cross-device")
            .put("originalChequeId", sourceOriginalChequeId)
            .put("replacementChequeId", sourceReplacementChequeId)
            .put("actor", "integration-test")
            .put("source", "cross-device-remap")
        val backup = JSONObject()
            .put("version", 6)
            .put("schemaVersion", 6)
            .put("transactions", JSONArray())
            .put("cheques", JSONArray()
                .put(sourceCheque(sourceOriginalChequeId, "V6-REMAP-ORIGINAL-01", "1405/11/20"))
                .put(sourceCheque(sourceReplacementChequeId, "V6-REMAP-REPLACEMENT-01", "1405/12/20")))
            .put("returned_cheque_cases", JSONArray().put(caseRow))
            .put("returned_cheque_case_events", JSONArray().put(eventRow))

        assertTrue(BackupHelper.restoreBackupFromJson(backup.toString(), repository))

        @Suppress("UNCHECKED_CAST")
        val restoredCases = repository.getAllDataForBackup()["returned_cheque_cases"] as List<ReturnedChequeCase>
        @Suppress("UNCHECKED_CAST")
        val restoredEvents = repository.getAllDataForBackup()["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>
        assertEquals(1, restoredCases.size)
        assertEquals(originalChequeId, restoredCases.single().originalChequeId)
        assertEquals(1, restoredEvents.size)
        assertEquals(originalChequeId, restoredEvents.single().originalChequeId)
        assertEquals(replacementChequeId, restoredEvents.single().replacementChequeId)
        assertEquals(2, db.chequeDao().getAllChequesDirect().size)
    }

    @Test
    fun test_v6_backup_writer_round_trips_returned_cheque_case_event_and_linked_transaction(): Unit = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون خروجی پشتیبان v6"))
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "V6-BACKUP-ROUNDTRIP-01",
                amount = 3_500L,
                bankName = "بانک آزمون",
                drawerName = "مشتری آزمون",
                dueDateShamsi = "1405/11/20"
            )
        )
        val caseId = repository.insertReturnedChequeCasesDirect(
            listOf(
                ReturnedChequeCase(
                    originalChequeId = chequeId,
                    customerId = customerId,
                    originalChequeNumberSnapshot = "V6-BACKUP-ROUNDTRIP-01",
                    drawerNameSnapshot = "مشتری آزمون",
                    faceAmount = 3_500L,
                    currency = "IRR",
                    openedAt = 700L,
                    openedDateShamsi = "1405/11/01"
                )
            )
        ).single()
        val eventId = repository.appendReturnedChequeCaseEventDirect(
            ReturnedChequeCaseEvent(
                caseId = caseId,
                eventType = ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
                amount = 500L,
                effectiveAt = 710L,
                effectiveDateShamsi = "1405/11/02",
                createdAt = 711L,
                idempotencyKey = "v6-backup-roundtrip-receipt",
                originalChequeId = chequeId,
                actor = "integration-test",
                source = "backup-roundtrip"
            )
        )
        repository.insertTransactionsDirect(
            listOf(
                FinancialTransaction(
                    type = "دریافت_از_مشتری",
                    amount = 500L,
                    customerId = customerId,
                    customerName = "مشتری آزمون خروجی پشتیبان v6",
                    paymentMethod = "نقدی",
                    description = "تراکنش متصل به رویداد",
                    timestamp = 711L,
                    dateShamsi = "1405/11/02",
                    returnedChequeCaseEventId = eventId
                )
            )
        )

        val exported = JSONObject(BackupHelper.createBackupJson(repository))
        assertEquals(6, exported.getInt("version"))
        assertEquals(6, exported.getInt("schemaVersion"))
        assertEquals(1, exported.getJSONArray("returned_cheque_cases").length())
        assertEquals(1, exported.getJSONArray("returned_cheque_case_events").length())
        assertEquals(
            eventId,
            exported.getJSONArray("transactions").getJSONObject(0).getLong("returnedChequeCaseEventId")
        )

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(exported.toString(), restoredRepository))

            @Suppress("UNCHECKED_CAST")
            val restored = restoredRepository.getAllDataForBackup()
            val restoredCases = restored["returned_cheque_cases"] as List<ReturnedChequeCase>
            val restoredEvents = restored["returned_cheque_case_events"] as List<ReturnedChequeCaseEvent>
            val restoredTransactions = restored["transactions"] as List<FinancialTransaction>
            assertEquals(1, restoredCases.size)
            assertEquals(1, restoredEvents.size)
            assertEquals(1, restoredTransactions.size)
            val restoredCase = restoredCases.single()
            val restoredEvent = restoredEvents.single()
            val restoredTransaction = restoredTransactions.single()
            assertEquals("V6-BACKUP-ROUNDTRIP-01", restoredEvent.originalChequeId?.let { id ->
                (restored["cheques"] as List<Cheque>).single { it.id == id }.chequeNumber
            })
            assertEquals(restoredCase.id, restoredEvent.caseId)
            assertEquals(restoredEvent.id, restoredTransaction.returnedChequeCaseEventId)
            assertEquals(500L, restoredTransaction.amount)
        } finally {
            restoredDb.close()
        }
    }


}
