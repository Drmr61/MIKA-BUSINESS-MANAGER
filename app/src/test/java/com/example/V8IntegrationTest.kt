package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
import com.example.util.BackupHelper
import com.example.util.CurrencyFormatter
import com.example.util.InvoicePresentation
import com.example.util.PersianDateHelper
import com.example.util.SecurityHelper
import com.example.ui.screens.calculateInvoiceLineTotal
import com.example.ui.viewmodel.calculateDashboardFinancialMetrics
import com.example.ui.viewmodel.calculateProductValueTotals
import com.example.ui.viewmodel.calculateSafeProductValue
import com.example.ui.viewmodel.calculateSafeLongDifference
import com.example.ui.viewmodel.calculateSafeLongSum
import com.example.ui.viewmodel.calculateGrossProfit
import com.example.ui.viewmodel.calculateNetProfit
import com.example.ui.viewmodel.calculateStockShortages
import com.example.ui.viewmodel.DateFilter
import com.example.ui.viewmodel.PersianDateRange
import com.example.ui.viewmodel.calculateInvoiceGrossProfit
import com.example.ui.viewmodel.calculateInventoryValuation
import com.example.ui.viewmodel.calculateProductShortfallValuation
import com.example.ui.viewmodel.calculatePartyBalanceTotals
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
    fun test_restore_rejects_customer_type_conflict_for_existing_id(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(
                name = "طرف حساب آزمون نوع",
                phone = "09120000000",
                code = "PARTY-TYPE-01",
                type = "مشتری"
            )
        )
        val backupRoot = JSONObject(BackupHelper.createBackupJson(repository))
        val customerArray = backupRoot.getJSONArray("customers")
        val backupCustomer = (0 until customerArray.length())
            .map { customerArray.getJSONObject(it) }
            .single { it.getLong("id") == customerId }
        backupCustomer.put("type", "تأمین‌کننده")

        assertFalse(BackupHelper.restoreBackupFromJson(backupRoot.toString(), repository))
        assertEquals("مشتری", db.customerDao().getCustomerByIdDirect(customerId)!!.type)
    }

    @Test
    fun test_restore_rejects_cheque_drawer_conflict_for_existing_id(): Unit = runBlocking {
        val chequeId = db.chequeDao().insertCheque(
            Cheque(
                chequeNumber = "1234567890",
                amount = 500_000L,
                bankName = "بانک آزمون",
                branchName = "شعبه مرکزی",
                drawerName = "صادرکننده اصلی",
                dueDateShamsi = "1405/10/15",
                type = ChequeType.RECEIVABLE,
                customerName = "مشتری آزمون"
            )
        )
        val backupRoot = JSONObject(BackupHelper.createBackupJson(repository))
        val chequeArray = backupRoot.getJSONArray("cheques")
        val backupCheque = (0 until chequeArray.length())
            .map { chequeArray.getJSONObject(it) }
            .single { it.getLong("id") == chequeId }
        backupCheque.put("drawerName", "صادرکننده متفاوت")

        assertFalse(BackupHelper.restoreBackupFromJson(backupRoot.toString(), repository))
        assertEquals(
            "صادرکننده اصلی",
            db.chequeDao().getChequeByIdDirect(chequeId)!!.drawerName
        )
    }

    @Test
    fun test_bulk_product_insert_cannot_replace_existing_product_id(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای اصلی برای آزمون درج گروهی", code = "ORIGINAL-PRD")
        )
        val original = db.productDao().getProductByIdDirect(productId)!!

        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            runBlocking {
                db.productDao().insertProducts(
                    listOf(original.copy(name = "کالای جایگزین", code = "REPLACEMENT-PRD"))
                )
            }
        }

        val persisted = db.productDao().getProductByIdDirect(productId)!!
        assertEquals("کالای اصلی برای آزمون درج گروهی", persisted.name)
        assertEquals("ORIGINAL-PRD", persisted.code)
    }

    @Test
    fun test_restore_rejects_audit_log_content_conflict_for_existing_id(): Unit = runBlocking {
        val logId = db.auditLogDao().insert(
            AuditLog(
                action = "ثبت سند",
                entityType = "فاکتور",
                entityId = 99L,
                description = "شرح اصلی سابقه",
                timestamp = 1_700_000_000_000L,
                dateShamsi = PersianDateHelper.getTodayPersianString()
            )
        )
        val original = db.auditLogDao().getAllDirect().single { it.id == logId }
        val backupRoot = JSONObject(BackupHelper.createBackupJson(repository))
        val logArray = backupRoot.getJSONArray("audit_logs")
        val backupLog = (0 until logArray.length())
            .map { logArray.getJSONObject(it) }
            .single { it.getLong("id") == logId }
        backupLog.put("description", "شرح دستکاری‌شده")

        assertFalse(BackupHelper.restoreBackupFromJson(backupRoot.toString(), repository))
        val persisted = db.auditLogDao().getAllDirect().single { it.id == logId }
        assertEquals(original, persisted)
    }

    @Test
    fun test_restore_rejects_paid_status_conflict_for_existing_loan_installment_id(): Unit = runBlocking {
        val loanId = db.loanDao().insertLoan(
            Loan(
                loanName = "وام آزمون تعارض پشتیبان",
                bankName = "بانک آزمون",
                totalAmount = 1_000L,
                notes = "اصل وام"
            )
        )
        val installmentId = db.loanDao().insertInstallment(
            LoanInstallment(
                loanId = loanId,
                dueDateShamsi = "1405/09/20",
                amount = 250L,
                isPaid = false,
                paidAt = null,
                notes = "قسط اصلی"
            )
        )
        val backupRoot = JSONObject(BackupHelper.createBackupJson(repository))
        val installmentArray = backupRoot.getJSONArray("loan_installments")
        val backupInstallment = (0 until installmentArray.length())
            .map { installmentArray.getJSONObject(it) }
            .single { it.getLong("id") == installmentId }
        backupInstallment.put("isPaid", true)
        backupInstallment.put("paidAt", 1_700_000_000_000L)

        assertFalse(BackupHelper.restoreBackupFromJson(backupRoot.toString(), repository))
        val persisted = db.loanDao().getAllInstallmentsDirect().single { it.id == installmentId }
        assertFalse(persisted.isPaid)
        assertNull(persisted.paidAt)
        assertEquals(250L, persisted.amount)
    }

    @Test
    fun test_financial_transaction_duplicate_id_cannot_replace_existing_history(): Unit = runBlocking {
        val originalId = db.transactionDao().insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 100L,
                category = "هزینه اصلی",
                paymentMethod = PaymentMethod.NON_CASH,
                trackingNumber = "ORIGINAL-LEDGER-EVENT",
                description = "رویداد اصلی"
            )
        )

        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            runBlocking {
                db.transactionDao().insertTransaction(
                    FinancialTransaction(
                        id = originalId,
                        type = "درآمد_متفرقه",
                        amount = 999L,
                        category = "رویداد جایگزین",
                        paymentMethod = PaymentMethod.NON_CASH,
                        trackingNumber = "REPLACEMENT-EVENT",
                        description = "نباید جایگزین شود"
                    )
                )
            }
        }

        val persisted = db.transactionDao().getAllTransactionsDirect().single { it.id == originalId }
        assertEquals("هزینه", persisted.type)
        assertEquals(100L, persisted.amount)
        assertEquals("ORIGINAL-LEDGER-EVENT", persisted.trackingNumber)
        assertEquals("رویداد اصلی", persisted.description)
    }

    @Test
    fun test_restore_rejects_transaction_date_conflict_for_existing_id(): Unit = runBlocking {
        val today = PersianDateHelper.getTodayPersianString()
        val transactionId = db.transactionDao().insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 125L,
                category = "هزینه آزمون",
                paymentMethod = PaymentMethod.NON_CASH,
                trackingNumber = "STOCK-MOVEMENT:DATE-CONFLICT",
                description = "هزینه غیرنقدی آزمون",
                timestamp = 1_700_000_000_000L,
                dateShamsi = today
            )
        )
        val original = db.transactionDao().getAllTransactionsDirect()
            .single { it.id == transactionId }
        val backupRoot = JSONObject(BackupHelper.createBackupJson(repository))
        val transactionArray = backupRoot.getJSONArray("transactions")
        val backupTransaction = (0 until transactionArray.length())
            .map { transactionArray.getJSONObject(it) }
            .single { it.getLong("id") == transactionId }
        backupTransaction.put("dateShamsi", if (today == "1405/01/01") "1405/01/02" else "1405/01/01")

        assertFalse(BackupHelper.restoreBackupFromJson(backupRoot.toString(), repository))
        val persisted = db.transactionDao().getAllTransactionsDirect()
            .single { it.id == transactionId }
        assertEquals(original.dateShamsi, persisted.dateShamsi)
        assertEquals(original.timestamp, persisted.timestamp)
        assertEquals(original.amount, persisted.amount)
    }

    @Test
    fun test_purchase_return_rounding_keeps_movement_consistent_with_zero_stock() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون تلرانس برگشت", type = "تأمین‌کننده")
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری آزمون تلرانس برگشت", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون تلرانس برگشت", purchasePrice = 100L, currentStock = 0.0)
        )

        val firstPurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-ROUNDING-SOURCE-1",
                type = "خرید",
                customerId = supplierId,
                subtotal = 100L,
                finalTotal = 100L,
                remainingBalance = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تلرانس برگشت",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        val firstPurchaseItem = repository.getInvoiceWithItemsDirect(firstPurchaseId)!!.items.single()

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-ROUNDING-SOURCE-2",
                type = "خرید",
                customerId = supplierId,
                subtotal = 102L,
                finalTotal = 102L,
                remainingBalance = 102L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تلرانس برگشت",
                    quantity = 1.0,
                    unitPrice = 102L,
                    totalPrice = 102L
                )
            )
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-ROUNDING-SALE",
                type = "فروش",
                customerId = customerId,
                subtotal = 340L,
                finalTotal = 340L,
                remainingBalance = 340L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تلرانس برگشت",
                    quantity = 1.7,
                    unitPrice = 200L,
                    totalPrice = 340L
                )
            )
        )
        assertEquals(0.3, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)

        val returnQuantity = 0.300000005
        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-ROUNDING-PURCHASE-RETURN",
                type = "برگشت_خرید",
                customerId = supplierId,
                subtotal = 30L,
                finalTotal = 30L,
                remainingBalance = 30L,
                sourceInvoiceId = firstPurchaseId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تلرانس برگشت",
                    quantity = returnQuantity,
                    unitPrice = 100L,
                    totalPrice = 30L,
                    sourceInvoiceItemId = firstPurchaseItem.id
                )
            )
        )

        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000000001)
        val returnItem = repository.getInvoiceWithItemsDirect(returnId)!!.items.single()
        assertEquals(returnQuantity, returnItem.quantity, 0.000000001)
        val movement = db.stockDao().getAllMovementsDirect()
            .single { it.referenceInvoiceNumber == "RETURN-ROUNDING-PURCHASE-RETURN" }
        assertEquals(0.0, movement.newStock, 0.000000001)
        assertEquals(-0.3, movement.quantity, 0.000000001)
        assertEquals(
            movement.newStock,
            movement.previousStock + movement.quantity,
            0.000000001
        )

        val returnInvoiceWithItems = repository.getInvoiceWithItemsDirect(returnId)!!
        repository.saveInvoiceWithItems(
            returnInvoiceWithItems.invoice.copy(subtotal = 30L, finalTotal = 30L, remainingBalance = 30L),
            returnInvoiceWithItems.items.map { it.copy(quantity = 0.3, totalPrice = 30L) }
        )
        val correctedMovement = db.stockDao().getAllMovementsDirect()
            .filter { it.referenceInvoiceNumber == "RETURN-ROUNDING-PURCHASE-RETURN" }
            .maxBy { it.id }
        val correctionMovement = db.stockDao().getAllMovementsDirect()
            .filter {
                it.referenceInvoiceNumber == "RETURN-ROUNDING-PURCHASE-RETURN" &&
                    it.type == "اصلاح_فاکتور"
            }
            .maxBy { it.id }
        assertEquals(0.3, correctionMovement.quantity, 0.000000001)
        assertEquals(0.0, correctedMovement.newStock, 0.000000001)
        assertEquals(-0.3, correctedMovement.quantity, 0.000000001)
        assertEquals(
            correctedMovement.newStock,
            correctedMovement.previousStock + correctedMovement.quantity,
            0.000000001
        )
        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000000001)
    }

    @Test
    fun test_manual_stock_adjustment_rejects_quantity_that_normalizes_to_zero() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون تغییر صفر", purchasePrice = 100L, currentStock = 0.0)
        )
        val before = db.productDao().getProductByIdDirect(productId)!!
        val movementsBefore = db.stockDao().getMovementsForProductDirect(productId)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = productId,
                    quantityDelta = -0.000000005,
                    type = "خروج_دستی",
                    reason = "مقدار کوچک‌تر از تلرانس"
                )
            }
        }

        assertEquals(before, db.productDao().getProductByIdDirect(productId))
        assertEquals(movementsBefore, db.stockDao().getMovementsForProductDirect(productId))
    }

    @Test
    fun test_manual_stock_rounding_keeps_movement_consistent_with_zero_stock() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون تلرانس موجودی", purchasePrice = 100L, currentStock = 0.3)
        )

        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = -0.300000005,
            type = "خروج_دستی",
            reason = "بستن اختلاف اعشاری کوچک"
        )

        val product = db.productDao().getProductByIdDirect(productId)!!
        val movement = db.stockDao().getMovementsForProductDirect(productId).last()
        assertEquals(0.0, product.currentStock, 0.000000001)
        assertEquals(0.0, movement.newStock, 0.000000001)
        assertEquals(-0.3, movement.quantity, 0.0000001)
        assertEquals(
            movement.newStock,
            movement.previousStock + movement.quantity,
            0.000000001
        )
        assertTrue(db.transactionDao().getAllTransactionsDirect().isEmpty())
    }

    @Test
    fun test_empty_product_cost_remains_editable_before_first_stock_movement() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای خالی برای اصلاح بهای خرید", purchasePrice = 100L)
        )
        assertTrue(db.stockDao().getMovementsForProductDirect(productId).isEmpty())

        repository.saveProduct(
            db.productDao().getProductByIdDirect(productId)!!.copy(purchasePrice = 125L)
        )
        assertEquals(125L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
        assertTrue(db.stockDao().getMovementsForProductDirect(productId).isEmpty())

        repository.saveProduct(
            db.productDao().getProductByIdDirect(productId)!!.copy(purchasePrice = 130L)
        )
        assertEquals(130L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
        assertTrue(db.stockDao().getMovementsForProductDirect(productId).isEmpty())
    }

    @Test
    fun test_inventory_write_off_cost_overflow_rolls_back_all_changes() = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون سرریز هزینه ضایعات",
                purchasePrice = Long.MAX_VALUE,
                currentStock = 3.0
            )
        )
        val productBefore = db.productDao().getProductByIdDirect(productId)!!
        val movementsBefore = db.stockDao().getMovementsForProductDirect(productId)
        val transactionsBefore = db.transactionDao().getAllTransactionsDirect()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = productId,
                    quantityDelta = -2.0,
                    type = "ضایعات",
                    reason = "آزمون سرریز"
                )
            }
        }

        assertEquals(productBefore, db.productDao().getProductByIdDirect(productId))
        assertEquals(movementsBefore, db.stockDao().getMovementsForProductDirect(productId))
        assertEquals(transactionsBefore, db.transactionDao().getAllTransactionsDirect())
    }

    @Test
    fun test_inventory_write_off_posts_non_cash_expense_without_changing_bank_balance() = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمایشی ضایعات",
                purchasePrice = 100L,
                currentStock = 5.0
            )
        )
        val accountBalancesBefore = repository.getActiveAccountsDirect()
            .associate { it.id to it.currentBalance }

        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = -2.0,
            type = "ضایعات",
            reason = "کالای آسیب‌دیده"
        )

        val productAfter = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(3.0, productAfter.currentStock, 0.001)

        val movements = db.stockDao().getMovementsForProductDirect(productId)
        val writeOffMovement = movements.single { it.type == "ضایعات" }
        assertEquals(-2.0, writeOffMovement.quantity, 0.001)
        assertEquals(100L, writeOffMovement.unitPrice)

        val expense = db.transactionDao().getAllTransactionsDirect()
            .single { it.type == "هزینه" && it.category == "ضایعات انبار" }
        assertEquals(200L, expense.amount)
        assertNull(expense.bankAccountId)
        assertEquals("غیرنقدی", expense.paymentMethod)
        assertTrue(expense.trackingNumber.startsWith("STOCK-MOVEMENT:"))
        assertTrue(expense.description.contains("کالای آسیب‌دیده"))

        val accountBalancesAfter = repository.getActiveAccountsDirect()
            .associate { it.id to it.currentBalance }
        assertEquals(accountBalancesBefore, accountBalancesAfter)

        val metrics = calculateDashboardFinancialMetrics(
            invoices = emptyList(),
            invoiceItems = emptyList(),
            products = listOf(productAfter),
            transactions = db.transactionDao().getAllTransactionsDirect(),
            accounts = repository.getActiveAccountsDirect(),
            customers = emptyList(),
            cheques = emptyList()
        )
        assertEquals(200L, metrics.totalExpenses)
        assertEquals(-200L, metrics.netProfit)
    }

    @Test
    fun test_restore_rejects_conflicting_content_for_existing_stock_movement_id(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای تعارض گردش پشتیبان", purchasePrice = 400L, currentStock = 2.0)
        )
        val originalMovement = db.stockDao().getMovementsForProductDirect(productId).single()
        val conflictingMovement = JSONObject()
            .put("id", originalMovement.id)
            .put("productId", originalMovement.productId)
            .put("productName", originalMovement.productName)
            .put("type", originalMovement.type)
            .put("quantity", originalMovement.quantity + 1.0)
            .put("previousStock", originalMovement.previousStock)
            .put("newStock", originalMovement.newStock)
            .put("unitPrice", originalMovement.unitPrice)
            .put("previousPurchaseUnitCost", originalMovement.previousPurchaseUnitCost)
            .put("newPurchaseUnitCost", originalMovement.newPurchaseUnitCost)
            .put("referenceInvoiceNumber", originalMovement.referenceInvoiceNumber)
            .put("reason", originalMovement.reason)
            .put("timestamp", originalMovement.timestamp)
            .put("dateShamsi", originalMovement.dateShamsi)
        val backup = JSONObject().put(
            "stock_movements",
            JSONArray().put(conflictingMovement)
        )

        assertFalse(BackupHelper.restoreBackupFromJson(backup.toString(), repository))
        assertEquals(
            listOf(originalMovement),
            db.stockDao().getMovementsForProductDirect(productId)
        )
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
    }

    @Test
    fun test_stock_movement_duplicate_id_cannot_replace_existing_history(): Unit = runBlocking {
        val productId = repository.saveProduct(Product(name = "کالای آزمون تاریخچه تغییرناپذیر"))
        val originalId = db.stockDao().insertMovement(
            StockMovement(
                productId = productId,
                productName = "کالای آزمون تاریخچه تغییرناپذیر",
                type = "ورود_دستی",
                quantity = 1.0,
                previousStock = 0.0,
                newStock = 1.0,
                unitPrice = 100L,
                reason = "رویداد اصلی"
            )
        )

        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            runBlocking {
                db.stockDao().insertMovement(
                    StockMovement(
                        id = originalId,
                        productId = productId,
                        productName = "کالای آزمون تاریخچه تغییرناپذیر",
                        type = "اصلاح_موجودی",
                        quantity = 99.0,
                        previousStock = 1.0,
                        newStock = 100.0,
                        unitPrice = 999L,
                        reason = "نباید جایگزین شود"
                    )
                )
            }
        }

        val persisted = db.stockDao().getAllMovementsDirect().single { it.id == originalId }
        assertEquals("رویداد اصلی", persisted.reason)
        assertEquals(1.0, persisted.quantity, 0.001)
        assertEquals(100L, persisted.unitPrice)
    }

    @Test
    fun test_new_product_rejects_negative_opening_stock_without_partial_writes(): Unit = runBlocking {
        val productName = "کالای با موجودی افتتاحیه منفی"

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveProduct(
                    Product(name = productName, purchasePrice = 100L, currentStock = -2.0)
                )
            }
        }

        assertFalse(db.productDao().getAllProductsDirect().any { it.name == productName })
        assertTrue(db.stockDao().getAllMovementsDirect().isEmpty())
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

        val serviceId = repository.saveProduct(
            Product(name = "خدمت دارای سابقه", isService = true, purchasePrice = 0L, salePrice = 25L)
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SERVICE-HISTORY-CLASSIFICATION",
                type = "فروش",
                subtotal = 25L,
                finalTotal = 25L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = serviceId,
                    productName = "خدمت دارای سابقه",
                    quantity = 1.0,
                    unitPrice = 25L,
                    totalPrice = 25L
                )
            )
        )
        val historicalService = db.productDao().getProductByIdDirect(serviceId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveProduct(historicalService.copy(isService = false)) }
        }
        assertTrue(db.productDao().getProductByIdDirect(serviceId)!!.isService)
    }


    @Test
    fun test_legacy_product_opening_cost_can_be_corrected_once_before_weighted_costing_starts() = runBlocking {
        val productId = db.productDao().insertProduct(
            Product(
                name = "کالای قدیمی برای بهای افتتاحیه",
                purchasePrice = 100L,
                currentStock = 2.0
            )
        )
        // Simulate a pre-v15 stock movement: its weighted-cost snapshots are absent.
        db.stockDao().insertMovement(
            StockMovement(
                productId = productId,
                productName = "کالای قدیمی برای بهای افتتاحیه",
                type = "ورود_دستی",
                quantity = 2.0,
                previousStock = 0.0,
                newStock = 2.0,
                unitPrice = 100L,
                timestamp = 1L,
                dateShamsi = "1404/01/01"
            )
        )

        val legacyProduct = db.productDao().getProductByIdDirect(productId)!!
        repository.saveProduct(legacyProduct.copy(purchasePrice = 125L))
        assertEquals(125L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        val correctionMovements = db.stockDao().getMovementsForProductDirect(productId)
            .filter { it.type == "اصلاح_بهای_افتتاحیه" }
        assertEquals(1, correctionMovements.size)
        assertEquals(0.0, correctionMovements.single().quantity, 0.001)
        assertEquals(2.0, correctionMovements.single().previousStock, 0.001)
        assertEquals(2.0, correctionMovements.single().newStock, 0.001)
        assertEquals(100L, correctionMovements.single().previousPurchaseUnitCost)
        assertEquals(125L, correctionMovements.single().newPurchaseUnitCost)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveProduct(
                    db.productDao().getProductByIdDirect(productId)!!.copy(purchasePrice = 126L)
                )
            }
        }
        assertEquals(125L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-OPENING-COST-FIRST-PURCHASE",
                type = "خرید",
                subtotal = 130L,
                finalTotal = 130L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای قدیمی برای بهای افتتاحیه",
                    quantity = 1.0,
                    unitPrice = 130L,
                    totalPrice = 130L
                )
            )
        )
        val weightedProduct = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(127L, weightedProduct.purchasePrice)
        assertEquals(3.0, weightedProduct.currentStock, 0.001)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveProduct(weightedProduct.copy(purchasePrice = 140L))
            }
        }
        assertEquals(127L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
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
    fun test_restore_refuses_conflicting_customer_id_without_overwriting_current_data_1(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری فعلی", phone = "09120000001", code = "CUS-001", currentBalance = 750_000L)
        )
        val oldBackup = JSONObject().put(
            "customers",
            JSONArray()
                .put(
                    JSONObject()
                        .put("id", 0L)
                        .put("name", "مشتری جدید نباید درج شود")
                        .put("phone", "09350000003")
                        .put("code", "CUS-NEW")
                )
                .put(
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
        assertTrue(
            db.customerDao().getAllCustomersDirect().none {
                it.name == "مشتری جدید نباید درج شود"
            }
        )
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
                paidAmount = 0L,
                remainingBalance = 1_000_000L,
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
        assertEquals(0L, preservedInvoice.paidAmount)
        assertEquals(1_000_000L, preservedInvoice.remainingBalance)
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

        // Forbid clearing, re-endorsing, or deleting an endorsed cheque
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.clearCheque(chequeId, bankId) }
        }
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
        // 1. Seed V8 records, including a note linked to both a party and an invoice.
        val loanId = repository.saveLoan(Loan(loanName = "وام تجهیز", bankName = "سپه", totalAmount = 200_000_000L))
        repository.addLoanInstallment(LoanInstallment(loanId = loanId, dueDateShamsi = "۱۴۰۵/۱۰/۰۱", amount = 20_000_000L, isPaid = true))
        val linkedPartyId = db.customerDao().insertCustomer(
            Customer(name = "طرف حساب یادداشت پشتیبان", type = "مشتری")
        )
        val linkedInvoiceId = db.invoiceDao().insertInvoice(
            Invoice(
                invoiceNumber = "BACKUP-NOTE-LINK-13",
                type = "فروش",
                dateShamsi = "1405/09/01",
                customerName = "طرف حساب فاکتور"
            )
        )
        repository.saveNote(
            Note(
                title = "پیگیری چک",
                content = "تماس با مشتری",
                dateShamsi = "۱۴۰۵/۰۹/۰۱",
                dueDateShamsi = "۱۴۰۵/۰۹/۰۵",
                isPrivateReminder = true,
                customerId = linkedPartyId,
                invoiceId = linkedInvoiceId
            )
        )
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
        val restoredNote = restoredDb.noteDao().getAllNotesDirect().single()
        assertTrue(restoredNote.isPrivateReminder)
        assertEquals(linkedPartyId, restoredNote.customerId)
        assertEquals(linkedInvoiceId, restoredNote.invoiceId)
        assertNotNull(restoredDb.customerDao().getCustomerByIdDirect(linkedPartyId))
        assertNotNull(restoredDb.invoiceDao().getInvoiceByIdDirect(linkedInvoiceId))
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

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-PURCHASE-CASH-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/01",
                finalTotal = 100L,
                paidAmount = 30L,
                bankAccountId = bankId
            ),
            emptyList(),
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
                finalTotal = 100L,
                paidAmount = 30L
            ),
            emptyList(),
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
                finalTotal = 50L,
                paidAmount = 20L
            ),
            emptyList(),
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
            Invoice(invoiceNumber = "S-1", type = "فروش", finalTotal = 1_000L),
            Invoice(invoiceNumber = "S-2", type = "برگشت_فروش", finalTotal = 250L),
            Invoice(invoiceNumber = "P-1", type = "خرید", finalTotal = 800L),
            Invoice(invoiceNumber = "P-2", type = "برگشت_خرید", finalTotal = 100L),
            Invoice(invoiceNumber = "DRAFT", type = "فروش", finalTotal = 5_000L, status = "پیش‌نویس")
        )
        assertEquals(750L to 700L, com.example.ui.viewmodel.calculateNetSalesAndPurchases(invoices))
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

        val expense = db.transactionDao().getAllTransactionsDirect()
            .single { it.type == "هزینه" && it.trackingNumber == "RCV-EXPENSE-001" }
        assertEquals("تعمیرات", expense.category)
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, expense.paymentMethod)
        assertEquals(275_000L, expense.amount)
        assertNull(expense.bankAccountId)
        assertTrue(
            db.transactionDao().getAllTransactionsDirect()
                .any { it.type == "مانده_افتتاحیه_حساب" }
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.spendReceivableChequeForExpense(
                    chequeId, "متفرقه", "۱۴۰۵/۰۹/۰۳"
                )
            }
        }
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

        val purchaseReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INCREMENTAL-RETURN-PURCHASE-01",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت خرید",
                dateShamsi = "1405/09/02",
                finalTotal = 100_000L,
                status = "قطعی"
            ),
            emptyList()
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
    fun test_deleting_invoice_cash_payment_preserves_original_and_appends_linked_reversal_30(): Unit = runBlocking {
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
        val preservedLedger = db.transactionDao()
            .getTransactionsForInvoiceDirect("DELETE-CASH-PAYMENT-LEDGER-01")
        assertEquals(2, preservedLedger.size)
        val originalLedger = preservedLedger.single { it.reversalOfTransactionId == null }
        val reversalLedger = preservedLedger.single { it.reversalOfTransactionId == originalLedger.id }
        assertEquals("پرداخت_به_تأمین_کننده", originalLedger.type)
        assertEquals("برگشت_پرداخت_به_تأمین_کننده", reversalLedger.type)
        assertEquals(originalLedger.amount, reversalLedger.amount)
        assertEquals(originalLedger.bankAccountId, reversalLedger.bankAccountId)
        assertEquals(originalLedger.customerId, reversalLedger.customerId)
        assertNull(reversalLedger.invoicePaymentId)
        assertEquals(originalLedger.id, reversalLedger.reversalOfTransactionId)
        assertEquals(0L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
        assertEquals(-100_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        val deletionAudit = db.auditLogDao().getAllDirect().single {
            it.action == "حذف پرداخت فاکتور" && it.entityId == payment.id
        }
        assertEquals("پرداخت فاکتور", deletionAudit.entityType)
        assertTrue(deletionAudit.description.contains("DELETE-CASH-PAYMENT-LEDGER-01"))
    }

    @Test
    fun test_invoice_payment_deletion_fails_when_its_financial_transaction_is_missing() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده تراکنش مفقود", type = "تأمین‌کننده")
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب آزمون تراکنش مفقود", currentBalance = 1_000L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "DELETE-PAYMENT-MISSING-TX-01",
                type = "خرید",
                customerId = supplierId,
                subtotal = 100L,
                finalTotal = 100L,
                paidAmount = 100L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 100L,
                    bankAccountId = accountId
                )
            )
        )
        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val linkedTransaction = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(payment.id)!!
        db.transactionDao().deleteTransaction(linkedTransaction)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteInvoicePayment(payment) }
        }

        assertEquals(payment.id, repository.getPaymentsForInvoiceDirect(invoiceId).single().id)
        assertEquals(100L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
        assertEquals(900L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertTrue(
            db.transactionDao().getTransactionsForInvoiceDirect("DELETE-PAYMENT-MISSING-TX-01").isEmpty()
        )
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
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
        val settlementTransactions = db.transactionDao().getAllTransactionsDirect()
            .filter { it.type == "پرداخت_به_تأمین_کننده" && it.referenceInvoiceNumber == "ADD-RCV-CHEQUE-SETTLE-01" }
        assertEquals(1, settlementTransactions.size)
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, settlementTransactions.single().paymentMethod)
        assertTrue(db.transactionDao().getAllTransactionsDirect().any { it.type == "مانده_افتتاحیه_حساب" })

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
    fun test_restore_rejects_invoice_id_collision_without_overwriting_existing_invoice() = runBlocking {
        val existingId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CURRENT-INVOICE-100",
                type = "فروش",
                customerName = "مشتری فعلی",
                dateShamsi = "1405/09/02",
                finalTotal = 90_000L,
                paidAmount = 0L,
                remainingBalance = 90_000L,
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
    fun test_paid_sales_invoice_can_remove_all_items_and_preserve_receipts_as_customer_credit_36(): Unit = runBlocking {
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

        repository.saveInvoiceWithItems(edited, emptyList(), loaded.payments)

        // The invoice becomes a receipt-only sale: the original receipt remains,
        // stock is restored, and the customer receives a 40,000 credit.
        val receiptOnly = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertTrue(receiptOnly.items.isEmpty())
        assertEquals(1, receiptOnly.payments.size)
        assertEquals(loaded.payments.single().id, receiptOnly.payments.single().id)
        assertEquals(0L, receiptOnly.invoice.finalTotal)
        assertEquals(40_000L, receiptOnly.invoice.paidAmount)
        assertEquals(0L, receiptOnly.invoice.remainingBalance)
        assertEquals(-40_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_040_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        val receiptLedgerHistory = db.transactionDao()
            .getTransactionsForInvoiceDirect("EDIT-REMOVE-ALL-ITEMS-36")
        assertEquals(3, receiptLedgerHistory.size)
        assertEquals(1, receiptLedgerHistory.count { it.reversalOfTransactionId != null })
        val effectiveReceipt = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(receiptOnly.payments.single().id)!!
        assertEquals(40_000L, effectiveReceipt.amount)
        assertNull(effectiveReceipt.reversalOfTransactionId)
    }

    @Test
    fun test_restore_preserves_original_audit_ids_without_creating_synthetic_settings_history() = runBlocking {
        repository.recordAudit(
            action = "ثبت رویداد مبدأ",
            entityType = "آزمون بازیابی",
            entityId = 77L,
            description = "شناسه تاریخچه باید عیناً حفظ شود",
            dateShamsi = "1405/09/02"
        )
        val expectedAudit = db.auditLogDao().getAllDirect()
        val backup = BackupHelper.createBackupJson(repository)

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backup, restoredRepository))
            assertEquals(expectedAudit, restoredDb.auditLogDao().getAllDirect())

            // Replaying the same backup must neither duplicate nor synthesize audit rows.
            assertTrue(BackupHelper.restoreBackupFromJson(backup, restoredRepository))
            assertEquals(expectedAudit, restoredDb.auditLogDao().getAllDirect())
        } finally {
            restoredDb.close()
        }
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

            // Raise the local balance through a real finalized sale, not by editing the
            // ledger-derived customer balance field directly.
            val productId = restoredRepository.saveProduct(
                Product(name = "کالای فروش پس از پشتیبان", purchasePrice = 0L, salePrice = 450_000L, currentStock = 1.0)
            )
            val laterInvoiceId = restoredRepository.saveInvoiceWithItems(
                Invoice(
                    invoiceNumber = "LOCAL-POST-BACKUP-SALE-37",
                    type = "فروش",
                    customerId = sourceCustomerId,
                    customerName = firstRestore.name,
                    dateShamsi = PersianDateHelper.getTodayPersianString(),
                    subtotal = 450_000L,
                    finalTotal = 450_000L,
                    paidAmount = 0L,
                    remainingBalance = 450_000L,
                    status = "قطعی"
                ),
                listOf(InvoiceItem(
                    productId = productId,
                    productName = "کالای فروش پس از پشتیبان",
                    quantity = 1.0,
                    unitPrice = 450_000L,
                    totalPrice = 450_000L
                ))
            )
            assertEquals(900_000L, restoredDb.customerDao().getCustomerByIdDirect(sourceCustomerId)!!.currentBalance)
            assertNotNull(restoredDb.invoiceDao().getInvoiceByIdDirect(laterInvoiceId))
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
        assertEquals(1, sourceLedger.count { it.type == "انتقال_حساب" })
        assertEquals(1, destinationLedger.count { it.type == "انتقال_حساب" })
        val sourceTransfer = sourceLedger.single { it.type == "انتقال_حساب" }
        val destinationTransfer = destinationLedger.single { it.type == "انتقال_حساب" }
        assertEquals(sourceTransfer.id, destinationTransfer.id)
        assertEquals(sourceId, sourceTransfer.bankAccountId)
        assertEquals(destinationId, sourceTransfer.toBankAccountId)
        assertTrue(sourceLedger.any { it.type == "مانده_افتتاحیه_حساب" })
        assertTrue(destinationLedger.any { it.type == "مانده_افتتاحیه_حساب" })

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
        assertEquals("پرداخت_به_تأمین_کننده", ledger.single { it.trackingNumber == "OVERDRAFT-PAYABLE-47" }.type)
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
            assertEquals(1, restoredDb.transactionDao().getTransactionsForAccountDirect(sourceId).count { it.type == "انتقال_حساب" })
            assertEquals(1, restoredDb.transactionDao().getTransactionsForAccountDirect(destinationId).count { it.type == "انتقال_حساب" })
            assertTrue(restoredDb.transactionDao().getTransactionsForAccountDirect(sourceId).any { it.type == "مانده_افتتاحیه_حساب" })

            val legacyTransactionBackup = JSONObject()
                .put("accounts", JSONArray().put(
                    JSONObject()
                        .put("id", 9002L)
                        .put("title", "حساب تراکنش قدیمی")
                        .put("type", "بانک")
                        .put("currentBalance", 0L)
                ))
                .put("transactions", JSONArray().put(
                    JSONObject()
                        .put("id", 9001L)
                        .put("type", "درآمد_متفرقه")
                        .put("amount", 125L)
                        .put("bankAccountId", 9002L)
                        .put("bankAccountName", "حساب تراکنش قدیمی")
                )).toString()
            assertTrue(BackupHelper.restoreBackupFromJson(legacyTransactionBackup, restoredRepository))
            val legacyTransaction = restoredDb.transactionDao().getAllTransactionsDirect().single { it.id == 9001L }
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

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = Long.MAX_VALUE,
                    quantityDelta = 5.0,
                    type = "ورود_دستی",
                    reason = "کالای ناموجود"
                )
            }
        }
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

        val auditExpenseAccountId = repository.saveAccount(
            BankAccount(title = "حساب هزینه آزمون تاریخچه", currentBalance = 5_000L)
        )
        repository.recordTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 1_250L,
                bankAccountId = auditExpenseAccountId,
                paymentMethod = PaymentMethod.CASH,
                category = "آزمایش"
            )
        )
        val afterTransaction = db.auditLogDao().getAllDirect()
        assertEquals(4, afterTransaction.size)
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
    fun test_restore_rejects_required_orphans_but_preserves_legacy_cheque_links() = runBlocking {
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
        val orphanChequeBookBackup = JSONObject()
            .put("accounts", accountBackup(907L))
            .put(
                "cheque_books",
                JSONArray().put(
                    JSONObject()
                        .put("id", 908L)
                        .put("bankAccountId", 999L)
                        .put("bankTitle", "بانک آزمایشی")
                        .put("seriesNumber", "ORPHAN-BOOK")
                        .put("startNumber", 1L)
                        .put("endNumber", 10L)
                        .put("totalLeaves", 10)
                )
            )
        assertTrue(BackupHelper.restoreBackupFromJson(orphanChequeBookBackup.toString(), repository))
        assertEquals(907L, repository.getAccountByIdDirect(907L)!!.id)
        assertEquals(999L, db.chequeBookDao().getChequeBookByIdDirect(908L)!!.bankAccountId)

        val orphanChequeBackup = JSONObject()
            .put("accounts", accountBackup(909L))
            .put(
                "cheques",
                JSONArray().put(
                    JSONObject()
                        .put("id", 910L)
                        .put("chequeNumber", "ORPHAN-CHEQUE")
                        .put("amount", 1_000L)
                        .put("bankName", "بانک آزمایشی")
                        .put("dueDateShamsi", "1405/10/20")
                        .put("chequeBookId", 999L)
                )
            )
        assertTrue(BackupHelper.restoreBackupFromJson(orphanChequeBackup.toString(), repository))
        assertEquals(909L, repository.getAccountByIdDirect(909L)!!.id)
        assertEquals(999L, db.chequeDao().getChequeByIdDirect(910L)!!.chequeBookId)
    }

 
    @Test
    fun test_cancelling_invoice_preserves_items_and_payment_history_and_is_idempotent() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "صندوق آزمون حفظ سابقه", type = "صندوق", currentBalance = 2_000L)
        )
        val customerId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون حفظ سابقه", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون ابطال", purchasePrice = 1_000L, salePrice = 1_000L, currentStock = 5.0)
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
        assertEquals(1_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-1_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        repository.cancelInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)

        val cancelled = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        assertEquals("باطل شده", cancelled.status)
        assertEquals(1, db.invoiceDao().getItemsForInvoiceDirect(invoiceId).size)
        assertEquals(1, db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).size)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(2_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        repository.cancelInvoice(cancelled)

        assertEquals(1, db.invoiceDao().getItemsForInvoiceDirect(invoiceId).size)
        assertEquals(1, db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).size)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(2_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(2, db.auditLogDao().getAllDirect().count { it.entityType == "فاکتور" && it.entityId == invoiceId })
    }

    @Test
    fun test_cancelling_draft_invoice_preserves_items_and_payment_history() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده پیش‌نویس", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای پیش‌نویس", currentStock = 3.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "CANCEL-DRAFT-HISTORY-01",
                type = "خرید",
                customerId = customerId,
                customerName = "تأمین‌کننده پیش‌نویس",
                dateShamsi = "1405/09/10",
                subtotal = 500L,
                finalTotal = 500L,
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
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده بهای جدید", type = "تأمین‌کننده")
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RETURN-HISTORICAL-COST-UPDATE-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده بهای جدید",
                subtotal = 120L,
                finalTotal = 120L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت تاریخی",
                    quantity = 1.0,
                    unitPrice = 120L,
                    totalPrice = 120L
                )
            )
        )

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
                db.invoiceDao().getAllInvoiceItemsDirect(),
                listOf(db.productDao().getProductByIdDirect(productId)!!)
            )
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
        assertEquals(stockAfterValidReturn, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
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
            // Legacy invoice line without a snapshot falls back to the product's current cost.
            InvoiceItem(invoiceId = 4L, productId = 1L, quantity = 1.0, unitPrice = 100L, totalPrice = 100L),
            InvoiceItem(invoiceId = 5L, productId = 2L, quantity = 1.0, unitPrice = 100L, purchaseUnitCost = 50L, totalPrice = 100L)
        )

        // 10 + 50 gross profit, less 10 returned, plus 10 legacy and 40 after discount (tax excluded).
        assertEquals(100L, calculateGrossProfit(invoices, items, products))
        assertEquals(370L, calculateNetSalesAndPurchases(invoices).first)
    }

    @Test
    fun test_negative_stock_sale_purchase_allocation_and_partial_sales_return_are_atomic() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون FIFO", purchasePrice = 60L, salePrice = 100L, currentStock = 0.0)
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-INTEGRATION-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 1_000L,
                subtotal = 500L,
                finalTotal = 500L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون FIFO",
                    quantity = 5.0,
                    unitPrice = 100L,
                    totalPrice = 500L
                )
            )
        )
        val saleItem = repository.getInvoiceWithItemsDirect(saleId)!!.items.single()
        assertTrue(saleItem.id > 0L)
        val layer = db.negativeStockCostDao().getShortageLayerForSourceItem(saleItem.id)!!
        assertEquals("5", layer.originalQuantity)
        assertEquals("5", layer.openQuantity)
        assertEquals("0", layer.returnedQuantity)

        // A caller cannot silently rewrite the historical cost snapshot of a sale
        // that already owns a negative-stock layer.
        val beforeSnapshotEdit = db.negativeStockCostDao().getAllShortageLayersDirect()
        val saleWithItems = repository.getInvoiceWithItemsDirect(saleId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    saleWithItems.invoice.copy(notes = "تغییر غیرمجاز بهای تاریخی"),
                    saleWithItems.items.map { it.copy(purchaseUnitCost = 999L) }
                )
            }
        }
        assertEquals(beforeSnapshotEdit, db.negativeStockCostDao().getAllShortageLayersDirect())
        assertEquals(60L, repository.getInvoiceWithItemsDirect(saleId)!!.items.single().purchaseUnitCost)

        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-INTEGRATION-PURCHASE-1",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 2_000L,
                subtotal = 160L,
                finalTotal = 160L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون FIFO",
                    quantity = 2.0,
                    unitPrice = 80L,
                    totalPrice = 160L
                )
            )
        )
        val purchaseItem = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()
        val allocation = db.negativeStockCostDao().getEntriesForPurchaseItem(purchaseItem.id).single()
        assertEquals("ALLOCATION", allocation.entryType)
        assertEquals("2", allocation.allocatedQuantity)
        assertEquals(60L, allocation.provisionalUnitCost)
        assertEquals(80L, allocation.actualUnitCost)
        assertEquals(40L, allocation.adjustmentAmount)
        assertEquals("3", db.negativeStockCostDao().getShortageLayerById(layer.id)!!.openQuantity)

        // Even before a later inventory movement exists, an allocated purchase cannot be edited.
        val beforeFailedEdit = db.negativeStockCostDao().getAllCostAllocationsDirect()
        val purchaseWithItems = repository.getInvoiceWithItemsDirect(purchaseId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    purchaseWithItems.invoice.copy(
                        notes = "تغییر مقدار نباید مجاز باشد",
                        subtotal = 80L,
                        finalTotal = 80L
                    ),
                    purchaseWithItems.items.map { it.copy(quantity = 1.0, totalPrice = 80L) }
                )
            }
        }
        assertEquals(beforeFailedEdit, db.negativeStockCostDao().getAllCostAllocationsDirect())
        assertEquals("3", db.negativeStockCostDao().getShortageLayerById(layer.id)!!.openQuantity)

        val secondPurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-INTEGRATION-PURCHASE-2",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 3_000L,
                subtotal = 300L,
                finalTotal = 300L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون FIFO",
                    quantity = 3.0,
                    unitPrice = 100L,
                    totalPrice = 300L
                )
            )
        )
        val secondPurchaseItem = repository.getInvoiceWithItemsDirect(secondPurchaseId)!!.items.single()
        val secondAllocation = db.negativeStockCostDao().getEntriesForPurchaseItem(secondPurchaseItem.id).single()
        assertEquals("3", secondAllocation.allocatedQuantity)
        assertEquals(100L, secondAllocation.actualUnitCost)
        assertEquals(120L, secondAllocation.adjustmentAmount)
        assertEquals("0", db.negativeStockCostDao().getShortageLayerById(layer.id)!!.openQuantity)

        // A return dated before the purchase that covered the shortage must not
        // move a later cost adjustment into an earlier reporting period.
        val entriesBeforeBackdatedReturn = db.negativeStockCostDao().getAllCostAllocationsDirect()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FIFO-BACKDATED-RETURN",
                        type = "برگشت_فروش",
                        sourceInvoiceId = saleId,
                        dateShamsi = PersianDateHelper.getTodayPersianString(),
                        timestamp = 1_500L,
                        subtotal = 100L,
                        finalTotal = 100L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون FIFO",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L,
                            sourceInvoiceItemId = saleItem.id
                        )
                    )
                )
            }
        }
        assertEquals(entriesBeforeBackdatedReturn, db.negativeStockCostDao().getAllCostAllocationsDirect())
        assertEquals("0", db.negativeStockCostDao().getShortageLayerById(layer.id)!!.openQuantity)

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-INTEGRATION-RETURN",
                type = "برگشت_فروش",
                sourceInvoiceId = saleId,
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 4_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون FIFO",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    sourceInvoiceItemId = saleItem.id
                )
            )
        )
        val returnItem = repository.getInvoiceWithItemsDirect(returnId)!!.items.single()
        val allEntries = db.negativeStockCostDao().getEntriesForSourceSaleItem(saleItem.id)
        val reversal = allEntries.single { it.entryType == "REVERSAL" }
        assertEquals(2.0, reversal.allocatedQuantity.toDouble(), 0.0001)
        assertEquals(secondAllocation.id, reversal.reversesAllocationId)
        assertEquals(-80L, reversal.adjustmentAmount)
        assertEquals(3, allEntries.size)
        assertEquals(returnId, reversal.sourceReturnInvoiceId)
        val updatedLayer = db.negativeStockCostDao().getShortageLayerById(layer.id)!!
        assertEquals("2", updatedLayer.returnedQuantity)
        assertEquals("0", updatedLayer.openQuantity)
        val returnedStockProduct = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(2.0, returnedStockProduct.currentStock, 0.0001)
        // Returned goods use the reconciled latest FIFO acquisition cost (100), not the provisional sale snapshot (60).
        assertEquals(100L, returnedStockProduct.purchasePrice)

        // A return tied to a costing ledger cannot be detached from its source sale.
        val returnWithItems = repository.getInvoiceWithItemsDirect(returnId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    returnWithItems.invoice.copy(sourceInvoiceId = secondPurchaseId),
                    returnWithItems.items
                )
            }
        }
        assertEquals(saleId, repository.getInvoiceWithItemsDirect(returnId)!!.invoice.sourceInvoiceId)

        assertEquals(
            40L,
            calculateGrossProfit(
                listOf(
                    repository.getInvoiceWithItemsDirect(saleId)!!.invoice,
                    repository.getInvoiceWithItemsDirect(returnId)!!.invoice
                ),
                listOf(saleItem, returnItem),
                listOf(db.productDao().getProductByIdDirect(productId)!!),
                allEntries
            )
        )

        val backupJson = BackupHelper.createBackupJson(repository)
        val backupRoot = JSONObject(backupJson)
        assertEquals(6, backupRoot.getInt("version"))
        assertEquals(1, backupRoot.getJSONArray("negative_stock_shortage_layers").length())
        assertEquals(3, backupRoot.getJSONArray("negative_stock_cost_allocations").length())

        val restoreDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoreRepository = BusinessRepository(restoreDb)
            var restoreFailure: String? = null
            val restoreSucceeded = BackupHelper.restoreBackupFromJsonWithDiagnostics(
                backupJson, restoreRepository
            ) { failure -> restoreFailure = "${failure.javaClass.simpleName}: ${failure.message}" }
            assertTrue("Restore failed: $restoreFailure", restoreSucceeded)
            val restoredLayer = restoreDb.negativeStockCostDao().getShortageLayerForSourceItem(saleItem.id)!!
            assertEquals("2", restoredLayer.returnedQuantity)
            assertEquals("0", restoredLayer.openQuantity)
            assertEquals(3, restoreDb.negativeStockCostDao().getAllCostAllocationsDirect().size)
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoreRepository))
            assertEquals(3, restoreDb.negativeStockCostDao().getAllCostAllocationsDirect().size)
        } finally {
            restoreDb.close()
        }

    }

    @Test
    fun test_partial_sales_return_consumes_open_shortage_then_reverses_latest_covered_cost() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون برگشت ترکیبی", purchasePrice = 60L, salePrice = 100L, currentStock = 0.0)
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-MIXED-RETURN-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 20_000L,
                subtotal = 500L,
                finalTotal = 500L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت ترکیبی",
                    quantity = 5.0,
                    unitPrice = 100L,
                    totalPrice = 500L
                )
            )
        )
        val saleItem = repository.getInvoiceWithItemsDirect(saleId)!!.items.single()
        val layer = db.negativeStockCostDao().getShortageLayerForSourceItem(saleItem.id)!!

        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-MIXED-RETURN-PURCHASE",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 21_000L,
                subtotal = 160L,
                finalTotal = 160L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت ترکیبی",
                    quantity = 2.0,
                    unitPrice = 80L,
                    totalPrice = 160L
                )
            )
        )
        val purchaseItem = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()
        val allocation = db.negativeStockCostDao().getEntriesForPurchaseItem(purchaseItem.id).single()
        assertEquals("2", allocation.allocatedQuantity)
        assertEquals("3", db.negativeStockCostDao().getShortageLayerById(layer.id)!!.openQuantity)

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-MIXED-RETURN",
                type = "برگشت_فروش",
                sourceInvoiceId = saleId,
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 22_000L,
                subtotal = 400L,
                finalTotal = 400L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت ترکیبی",
                    quantity = 4.0,
                    unitPrice = 100L,
                    totalPrice = 400L,
                    sourceInvoiceItemId = saleItem.id
                )
            )
        )
        val returnItem = repository.getInvoiceWithItemsDirect(returnId)!!.items.single()
        val reversal = db.negativeStockCostDao()
            .getEntriesForSourceSaleItem(saleItem.id).single { it.entryType == "REVERSAL" }
        assertEquals("1", reversal.allocatedQuantity)
        assertEquals(-20L, reversal.adjustmentAmount)
        val updatedLayer = db.negativeStockCostDao().getShortageLayerById(layer.id)!!
        assertEquals("4", updatedLayer.returnedQuantity)
        assertEquals("0", updatedLayer.openQuantity)

        val product = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(1.0, product.currentStock, 0.0001)
        // Three returned units still had provisional cost 60; one came from the
        // later purchase at actual cost 80. Their weighted return cost is 65.
        assertEquals(65L, product.purchasePrice)
        assertEquals(
            20L,
            calculateGrossProfit(
                listOf(
                    repository.getInvoiceWithItemsDirect(saleId)!!.invoice,
                    repository.getInvoiceWithItemsDirect(returnId)!!.invoice
                ),
                listOf(saleItem, returnItem),
                listOf(product),
                db.negativeStockCostDao().getAllCostAllocationsDirect()
            )
        )
    }

    @Test
    fun test_unrelated_sales_return_cannot_bypass_an_older_open_shortage() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون برگشت متقاطع", purchasePrice = 60L, salePrice = 100L, currentStock = 5.0)
        )
        val earlierSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-CROSS-RETURN-EARLIER-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 30_000L,
                subtotal = 500L,
                finalTotal = 500L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت متقاطع",
                    quantity = 5.0,
                    unitPrice = 100L,
                    totalPrice = 500L
                )
            )
        )
        val earlierSaleItem = repository.getInvoiceWithItemsDirect(earlierSaleId)!!.items.single()
        assertTrue(db.negativeStockCostDao().getShortageLayerForSourceItem(earlierSaleItem.id) == null)

        val laterShortageSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-CROSS-RETURN-LATER-SHORTAGE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 31_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت متقاطع",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )
        val laterSaleItem = repository.getInvoiceWithItemsDirect(laterShortageSaleId)!!.items.single()
        val openLayer = db.negativeStockCostDao().getShortageLayerForSourceItem(laterSaleItem.id)!!
        assertEquals("2", openLayer.openQuantity)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FIFO-CROSS-RETURN-UNSUPPORTED",
                        type = "برگشت_فروش",
                        sourceInvoiceId = earlierSaleId,
                        dateShamsi = PersianDateHelper.getTodayPersianString(),
                        timestamp = 32_000L,
                        subtotal = 200L,
                        finalTotal = 200L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون برگشت متقاطع",
                            quantity = 2.0,
                            unitPrice = 100L,
                            totalPrice = 200L,
                            sourceInvoiceItemId = earlierSaleItem.id
                        )
                    )
                )
            }
        }
        assertEquals(-2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertEquals("2", db.negativeStockCostDao().getShortageLayerById(openLayer.id)!!.openQuantity)
        assertTrue(db.negativeStockCostDao().getAllCostAllocationsDirect().isEmpty())
    }

    @Test
    fun test_untracked_negative_stock_blocks_new_sales_purchases_and_manual_adjustments() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون کسری بدون لایه", code = "FIFO-UNTRACKED-NEGATIVE-01", purchasePrice = 60L)
        )
        // Simulate a legacy/corrupt negative balance that has no source sale layer.
        db.productDao().updateStock(productId, -2.0)
        val movementsBefore = db.stockDao().getAllMovementsDirect().size

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FIFO-UNTRACKED-NEGATIVE-SALE",
                        type = "فروش",
                        subtotal = 100L,
                        finalTotal = 100L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون کسری بدون لایه",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("FIFO-UNTRACKED-NEGATIVE-SALE"))
        assertEquals(-2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect().size)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FIFO-UNTRACKED-NEGATIVE-PURCHASE",
                        type = "خرید",
                        subtotal = 300L,
                        finalTotal = 300L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون کسری بدون لایه",
                            quantity = 3.0,
                            unitPrice = 100L,
                            totalPrice = 300L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("FIFO-UNTRACKED-NEGATIVE-PURCHASE"))
        assertEquals(-2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect().size)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = productId,
                    quantityDelta = 3.0,
                    type = "ورود_دستی",
                    reason = "آزمون جلوگیری از پنهان شدن کسری بدون لایه"
                )
            }
        }
        assertEquals(-2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect().size)
        assertTrue(db.negativeStockCostDao().getAllShortageLayersDirect().isEmpty())
    }

    @Test
    fun test_return_of_covered_older_shortage_is_blocked_while_a_newer_shortage_remains_open() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون برگشت بین لایه‌ها", purchasePrice = 60L, currentStock = 0.0)
        )
        val firstSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-CROSS-LAYER-FIRST-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 40_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت بین لایه‌ها",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )
        val firstSaleItem = repository.getInvoiceWithItemsDirect(firstSaleId)!!.items.single()
        val firstLayer = db.negativeStockCostDao().getShortageLayerForSourceItem(firstSaleItem.id)!!

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-CROSS-LAYER-COVER-FIRST",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 41_000L,
                subtotal = 160L,
                finalTotal = 160L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت بین لایه‌ها",
                    quantity = 2.0,
                    unitPrice = 80L,
                    totalPrice = 160L
                )
            )
        )
        assertEquals("0", db.negativeStockCostDao().getShortageLayerById(firstLayer.id)!!.openQuantity)

        val secondSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-CROSS-LAYER-SECOND-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 42_000L,
                subtotal = 300L,
                finalTotal = 300L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون برگشت بین لایه‌ها",
                    quantity = 3.0,
                    unitPrice = 100L,
                    totalPrice = 300L
                )
            )
        )
        val secondSaleItem = repository.getInvoiceWithItemsDirect(secondSaleId)!!.items.single()
        val secondLayer = db.negativeStockCostDao().getShortageLayerForSourceItem(secondSaleItem.id)!!
        assertEquals(-3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertEquals("3", secondLayer.openQuantity)

        val movementsBeforeReturn = db.stockDao().getAllMovementsDirect().size
        val allocationsBeforeReturn = db.negativeStockCostDao().getAllCostAllocationsDirect()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FIFO-CROSS-LAYER-UNSAFE-RETURN",
                        type = "برگشت_فروش",
                        sourceInvoiceId = firstSaleId,
                        dateShamsi = PersianDateHelper.getTodayPersianString(),
                        timestamp = 43_000L,
                        subtotal = 100L,
                        finalTotal = 100L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون برگشت بین لایه‌ها",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L,
                            sourceInvoiceItemId = firstSaleItem.id
                        )
                    )
                )
            }
        }

        assertNull(db.invoiceDao().getInvoiceByNumberDirect("FIFO-CROSS-LAYER-UNSAFE-RETURN"))
        assertEquals(movementsBeforeReturn, db.stockDao().getAllMovementsDirect().size)
        assertEquals(allocationsBeforeReturn, db.negativeStockCostDao().getAllCostAllocationsDirect())
        assertEquals("0", db.negativeStockCostDao().getShortageLayerById(firstLayer.id)!!.openQuantity)
        assertEquals("3", db.negativeStockCostDao().getShortageLayerById(secondLayer.id)!!.openQuantity)
        assertEquals(-3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
    }

    @Test
    fun test_sales_return_before_later_purchase_reduces_shortage_without_reopening_it() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای برگشتی پیش از خرید", purchasePrice = 60L, salePrice = 100L, currentStock = 0.0)
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-EARLY-RETURN-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 10_000L,
                subtotal = 500L,
                finalTotal = 500L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشتی پیش از خرید",
                    quantity = 5.0,
                    unitPrice = 100L,
                    totalPrice = 500L
                )
            )
        )
        val saleItem = repository.getInvoiceWithItemsDirect(saleId)!!.items.single()
        val layer = db.negativeStockCostDao().getShortageLayerForSourceItem(saleItem.id)!!

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-EARLY-RETURN",
                type = "برگشت_فروش",
                sourceInvoiceId = saleId,
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 11_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشتی پیش از خرید",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    sourceInvoiceItemId = saleItem.id
                )
            )
        )
        val afterReturn = db.negativeStockCostDao().getShortageLayerById(layer.id)!!
        assertEquals("2", afterReturn.returnedQuantity)
        assertEquals("3", afterReturn.openQuantity)
        assertTrue(db.negativeStockCostDao().getEntriesForSourceSaleItem(saleItem.id).isEmpty())

        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-EARLY-RETURN-PURCHASE",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 12_000L,
                subtotal = 240L,
                finalTotal = 240L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشتی پیش از خرید",
                    quantity = 3.0,
                    unitPrice = 80L,
                    totalPrice = 240L
                )
            )
        )
        val purchaseItem = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()
        val allocation = db.negativeStockCostDao().getEntriesForPurchaseItem(purchaseItem.id).single()
        assertEquals("3", allocation.allocatedQuantity)
        assertEquals(60L, allocation.adjustmentAmount)
        val finalLayer = db.negativeStockCostDao().getShortageLayerById(layer.id)!!
        assertEquals("2", finalLayer.returnedQuantity)
        assertEquals("0", finalLayer.openQuantity)
        assertEquals(0.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)

        assertEquals(
            60L,
            calculateGrossProfit(
                listOf(
                    repository.getInvoiceWithItemsDirect(saleId)!!.invoice,
                    repository.getInvoiceWithItemsDirect(returnId)!!.invoice
                ),
                listOf(
                    saleItem,
                    repository.getInvoiceWithItemsDirect(returnId)!!.items.single()
                ),
                listOf(db.productDao().getProductByIdDirect(productId)!!),
                listOf(allocation)
            )
        )
    }

    @Test
    fun test_fifo_cost_adjustments_are_attributed_to_sale_and_return_periods() {
        val sale = Invoice(id = 1L, invoiceNumber = "FIFO-SALE", type = "فروش", finalTotal = 100L, status = "قطعی")
        val returned = Invoice(id = 2L, invoiceNumber = "FIFO-RETURN", type = "برگشت_فروش", finalTotal = 50L, status = "قطعی")
        val purchase = Invoice(id = 3L, invoiceNumber = "FIFO-PURCHASE", type = "خرید", finalTotal = 80L, status = "قطعی")
        val saleItem = InvoiceItem(
            id = 11L, invoiceId = 1L, productId = 1L, quantity = 1.0,
            unitPrice = 100L, totalPrice = 100L, purchaseUnitCost = 60L
        )
        val returnItem = InvoiceItem(
            id = 21L, invoiceId = 2L, productId = 1L, quantity = 0.5,
            unitPrice = 100L, totalPrice = 50L, purchaseUnitCost = 60L,
            sourceInvoiceItemId = 11L
        )
        val allocation = NegativeStockCostAllocationEntity(
            id = 1L,
            idempotencyKey = "purchase-item-31:shortage-layer-10",
            entryType = "ALLOCATION",
            shortageLayerId = 10L,
            productId = 1L,
            sourceInvoiceId = 1L,
            sourceInvoiceItemId = 11L,
            purchaseInvoiceId = 3L,
            purchaseInvoiceItemId = 31L,
            allocatedQuantity = "1",
            provisionalUnitCost = 60L,
            actualUnitCost = 80L,
            adjustmentAmount = 20L,
            createdAt = 300L
        )
        val reversal = NegativeStockCostAllocationEntity(
            id = 2L,
            idempotencyKey = "return-item-21:allocation-1",
            entryType = "REVERSAL",
            shortageLayerId = 10L,
            productId = 1L,
            sourceInvoiceId = 1L,
            sourceInvoiceItemId = 11L,
            purchaseInvoiceId = 3L,
            purchaseInvoiceItemId = 31L,
            allocatedQuantity = "0.5",
            provisionalUnitCost = 60L,
            actualUnitCost = 80L,
            adjustmentAmount = -10L,
            createdAt = 400L,
            reversesAllocationId = 1L,
            sourceReturnInvoiceId = 2L,
            sourceReturnInvoiceItemId = 21L
        )

        // The later purchase adjusts the original sale period by +20 COGS.
        assertEquals(20L, calculateGrossProfit(listOf(sale), listOf(saleItem), emptyList(), listOf(allocation)))
        // The later return period reverses only its returned half of that adjustment.
        assertEquals(-10L, calculateGrossProfit(listOf(returned), listOf(returnItem), emptyList(), listOf(allocation, reversal)))
        // Across both periods, net COGS is 40 and net sales are 50.
        assertEquals(10L, calculateGrossProfit(
            listOf(sale, returned),
            listOf(saleItem, returnItem),
            emptyList(),
            listOf(allocation, reversal)
        ))
    }

    @Test
    fun test_migration_15_16_creates_costing_ledger_tables_indexes_and_restrict_relation() {
        val dbName = "migration_15_16_cost_ledger_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(15) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_15_16.migrate(sqliteDb)

            listOf("negative_stock_shortage_layers", "negative_stock_cost_allocations").forEach { table ->
                sqliteDb.query(
                    "SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?",
                    arrayOf<Any?>(table)
                ).use { cursor -> assertTrue("Missing table " + table, cursor.moveToFirst()) }
            }

            sqliteDb.query("PRAGMA table_info(negative_stock_shortage_layers)").use { cursor ->
                var returnedQuantityDefault: String? = null
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("name")) == "returnedQuantity") {
                        returnedQuantityDefault = cursor.getString(cursor.getColumnIndex("dflt_value"))
                    }
                }
                assertEquals("'0'", returnedQuantityDefault)
            }

            sqliteDb.query("PRAGMA index_list(negative_stock_cost_allocations)").use { cursor ->
                val indexNames = mutableSetOf<String>()
                while (cursor.moveToNext()) indexNames.add(cursor.getString(cursor.getColumnIndex("name")))
                assertTrue(indexNames.contains("index_negative_stock_cost_allocations_idempotencyKey"))
            }

            sqliteDb.query("PRAGMA foreign_key_list(negative_stock_cost_allocations)").use { cursor ->
                var foundRestrictLayerReference = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("table")) == "negative_stock_shortage_layers" &&
                        cursor.getString(cursor.getColumnIndex("on_delete")) == "RESTRICT"
                    ) foundRestrictLayerReference = true
                }
                assertTrue(foundRestrictLayerReference)
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun test_migration_14_15_adds_nullable_weighted_cost_snapshots_without_losing_movements() {
        val dbName = "migration_14_15_weighted_cost_test"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""
                            CREATE TABLE stock_movements (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                productId INTEGER NOT NULL,
                                productName TEXT NOT NULL,
                                type TEXT NOT NULL,
                                quantity REAL NOT NULL,
                                previousStock REAL NOT NULL,
                                newStock REAL NOT NULL,
                                unitPrice INTEGER NOT NULL,
                                referenceInvoiceNumber TEXT NOT NULL,
                                reason TEXT NOT NULL,
                                timestamp INTEGER NOT NULL,
                                dateShamsi TEXT NOT NULL
                            )
                        """.trimIndent())
                        db.execSQL("""
                            INSERT INTO stock_movements (
                                id, productId, productName, type, quantity,
                                previousStock, newStock, unitPrice,
                                referenceInvoiceNumber, reason, timestamp, dateShamsi
                            ) VALUES (7, 3, 'کالای مهاجرت', 'ورود_خرید', 2, 0, 2, 100, 'OLD-INV', '', 1, '1405/01/01')
                        """.trimIndent())
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_14_15.migrate(sqliteDb)
            val columns = mutableMapOf<String, Boolean>()
            sqliteDb.query("PRAGMA table_info(stock_movements)").use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(cursor.getColumnIndex("name"))
                    if (name == "previousPurchaseUnitCost" || name == "newPurchaseUnitCost") {
                        columns[name] = cursor.getInt(cursor.getColumnIndex("notnull")) == 0
                    }
                }
            }
            assertEquals(true, columns["previousPurchaseUnitCost"])
            assertEquals(true, columns["newPurchaseUnitCost"])
            sqliteDb.query(
                "SELECT id, previousPurchaseUnitCost, newPurchaseUnitCost FROM stock_movements WHERE id = 7"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(7L, cursor.getLong(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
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
    fun test_draft_invoice_refreshes_live_cost_and_replacing_product_uses_replacement_average() = runBlocking {
        val originalProductId = repository.saveProduct(
            Product(name = "کالای اصلی بهای تاریخی", purchasePrice = 40L, salePrice = 100L)
        )
        val replacementProductId = repository.saveProduct(
            Product(name = "کالای جایگزین بهای تاریخی", purchasePrice = 70L, salePrice = 120L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INVOICE-EDIT-COST-BASIS-01",
                type = "فروش",
                dateShamsi = "1405/09/08",
                subtotal = 100L,
                finalTotal = 100L,
                status = "پیش‌نویس"
            ),
            listOf(
                InvoiceItem(
                    productId = originalProductId,
                    productName = "کالای اصلی بهای تاریخی",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        val original = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(40L, original.items.single().purchaseUnitCost)

        // A later finalized purchase changes the live weighted average; the draft
        // adopts that current average when it is finalized/edited, not its old draft cost.
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "INVOICE-EDIT-COST-BASIS-PURCHASE-01",
                type = "خرید",
                subtotal = 55L,
                finalTotal = 55L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = originalProductId,
                    productName = "کالای اصلی بهای تاریخی",
                    quantity = 1.0,
                    unitPrice = 55L,
                    totalPrice = 55L
                )
            )
        )
        repository.saveInvoiceWithItems(
            original.invoice.copy(subtotal = 200L, finalTotal = 200L),
            listOf(original.items.single().copy(quantity = 2.0, totalPrice = 200L))
        )
        val sameProductEdit = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(55L, sameProductEdit.items.single().purchaseUnitCost)

        // Replacing the product must use the replacement product's cost, not the old line's cost.
        repository.saveInvoiceWithItems(
            sameProductEdit.invoice.copy(subtotal = 120L, finalTotal = 120L),
            listOf(
                sameProductEdit.items.single().copy(
                    productId = replacementProductId,
                    productName = "کالای جایگزین بهای تاریخی",
                    quantity = 1.0,
                    unitPrice = 120L,
                    totalPrice = 120L
                )
            )
        )
        val replacedProductEdit = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(replacementProductId, replacedProductEdit.items.single().productId)
        assertEquals(70L, replacedProductEdit.items.single().purchaseUnitCost)
    }

    @Test
    fun test_sales_invoice_amounts_must_match_lines_and_tax_before_stock_or_balance_changes() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری کنترل جمع فروش", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای کنترل جمع فروش", purchasePrice = 40L, currentStock = 5.0)
        )
        val before = db.productDao().getProductByIdDirect(productId)!!
        val customerBefore = db.customerDao().getCustomerByIdDirect(customerId)!!
        val movementCount = db.stockDao().getAllMovementsDirect().count { it.productId == productId }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "SALE-SUBTOTAL-MISMATCH-01",
                        type = "فروش",
                        customerId = customerId,
                        subtotal = 101L,
                        finalTotal = 101L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای کنترل جمع فروش",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("SALE-SUBTOTAL-MISMATCH-01"))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "SALE-LINE-DISCOUNT-MISMATCH-02",
                        type = "فروش",
                        customerId = customerId,
                        subtotal = 100L,
                        finalTotal = 100L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای کنترل جمع فروش",
                            quantity = 1.0,
                            unitPrice = 100L,
                            discount = 120L,
                            totalPrice = 0L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("SALE-LINE-DISCOUNT-MISMATCH-02"))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "SALE-FINAL-TAX-MISMATCH-03",
                        type = "فروش",
                        customerId = customerId,
                        subtotal = 100L,
                        discountAmount = 10L,
                        taxAmount = 5L,
                        finalTotal = 94L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای کنترل جمع فروش",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("SALE-FINAL-TAX-MISMATCH-03"))

        assertEquals(before, db.productDao().getProductByIdDirect(productId))
        assertEquals(customerBefore, db.customerDao().getCustomerByIdDirect(customerId))
        assertEquals(
            movementCount,
            db.stockDao().getAllMovementsDirect().count { it.productId == productId }
        )
    }

    @Test
    fun test_receipt_only_invoice_still_allows_empty_items_but_rejects_negative_header_amounts() = runBlocking {
        val validId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "RECEIPT-ONLY-VALID-HEADER-01",
                type = "فروش",
                dateShamsi = "1405/09/08",
                subtotal = 0L,
                finalTotal = 0L,
                paidAmount = 0L,
                remainingBalance = 0L,
                status = "قطعی"
            ),
            emptyList()
        )
        assertEquals(
            0,
            repository.getInvoiceWithItemsDirect(validId)!!.items.size
        )

        val beforeCount = db.invoiceDao().getAllInvoicesDirect().size
        val base = Invoice(
            invoiceNumber = "NEGATIVE-HEADER-AMOUNT",
            type = "فروش",
            dateShamsi = "1405/09/08",
            status = "پیش‌نویس"
        )
        val invalidInvoices = listOf(
            base.copy(invoiceNumber = "NEG-SUBTOTAL", subtotal = -1L),
            base.copy(invoiceNumber = "NEG-DISCOUNT", discountAmount = -1L),
            base.copy(invoiceNumber = "NEG-TAX", taxAmount = -1L),
            base.copy(invoiceNumber = "NEG-FINAL", finalTotal = -1L),
            base.copy(invoiceNumber = "NEG-PAID", paidAmount = -1L),
            base.copy(invoiceNumber = "NEG-REMAINING", remainingBalance = -1L)
        )
        invalidInvoices.forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.saveInvoiceWithItems(invalid, emptyList()) }
            }
        }
        assertEquals(beforeCount, db.invoiceDao().getAllInvoicesDirect().size)
    }

    @Test
    fun test_purchase_invoice_totals_must_match_line_amounts_before_stock_changes() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای کنترل جمع خرید", purchasePrice = 100L, currentStock = 3.0)
        )
        val before = db.productDao().getProductByIdDirect(productId)!!
        val movementCount = db.stockDao().getAllMovementsDirect().count { it.productId == productId }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-TOTAL-MISMATCH-01",
                        type = "خرید",
                        subtotal = 101L,
                        finalTotal = 101L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای کنترل جمع خرید",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-TOTAL-MISMATCH-01"))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-LINE-MISMATCH-02",
                        type = "خرید",
                        subtotal = 100L,
                        finalTotal = 100L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای کنترل جمع خرید",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 99L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-LINE-MISMATCH-02"))

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-FINAL-MISMATCH-03",
                        type = "خرید",
                        subtotal = 100L,
                        discountAmount = 10L,
                        finalTotal = 95L,
                        taxAmount = 0L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای کنترل جمع خرید",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-FINAL-MISMATCH-03"))

        assertEquals(before, db.productDao().getProductByIdDirect(productId))
        assertEquals(
            movementCount,
            db.stockDao().getAllMovementsDirect().count { it.productId == productId }
        )
    }

    @Test
    fun test_purchase_discount_is_allocated_across_multiple_products_and_tax_is_excluded_from_stock_cost() = runBlocking {
        val productA = repository.saveProduct(
            Product(name = "کالای تخفیف ردیفی", purchasePrice = 0L)
        )
        val productB = repository.saveProduct(
            Product(name = "کالای سهم تخفیف کل", purchasePrice = 0L)
        )

        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "WEIGHTED-DISCOUNT-ALLOCATION-01",
                type = "خرید",
                subtotal = 290L,
                discountAmount = 29L,
                taxAmount = 26L,
                finalTotal = 287L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productA,
                    productName = "کالای تخفیف ردیفی",
                    quantity = 1.0,
                    unitPrice = 100L,
                    discount = 10L,
                    totalPrice = 90L
                ),
                InvoiceItem(
                    productId = productB,
                    productName = "کالای سهم تخفیف کل",
                    quantity = 1.0,
                    unitPrice = 200L,
                    totalPrice = 200L
                )
            )
        )

        // Invoice discount 29 is split proportionally over net line amounts 90:200.
        // VAT 26 stays separate and does not increase inventory acquisition cost.
        assertEquals(81L, db.productDao().getProductByIdDirect(productA)!!.purchasePrice)
        assertEquals(180L, db.productDao().getProductByIdDirect(productB)!!.purchasePrice)
        val movements = db.stockDao().getAllMovementsDirect()
            .filter { it.referenceInvoiceNumber == "WEIGHTED-DISCOUNT-ALLOCATION-01" }
            .associateBy { it.productId }
        assertEquals(81L, movements[productA]!!.unitPrice)
        assertEquals(180L, movements[productB]!!.unitPrice)
        val savedLines = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.associateBy { it.productId }
        assertEquals("81", savedLines[productA]!!.purchaseLineNetValueExact)
        assertEquals("81", savedLines[productA]!!.purchaseUnitCostExact)
        assertEquals("VERIFIED", savedLines[productA]!!.costSnapshotStatus)
        assertEquals("180", savedLines[productB]!!.purchaseLineNetValueExact)
        assertEquals("180", savedLines[productB]!!.purchaseUnitCostExact)
        assertEquals("VERIFIED", savedLines[productB]!!.costSnapshotStatus)
    }

    @Test
    fun test_moving_weighted_average_cost_uses_purchase_discounts_and_freezes_sale_cost_snapshot() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای میانگین موزون", purchasePrice = 0L, salePrice = 200L)
        )

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "MOVING-AVG-PURCHASE-01",
                type = "خرید",
                subtotal = 1_000L,
                discountAmount = 100L,
                finalTotal = 900L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای میانگین موزون",
                    quantity = 10.0,
                    unitPrice = 100L,
                    discount = 0L,
                    totalPrice = 1_000L
                )
            )
        )
        assertEquals(90L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "MOVING-AVG-PURCHASE-02",
                type = "خرید",
                subtotal = 1_500L,
                finalTotal = 1_500L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای میانگین موزون",
                    quantity = 10.0,
                    unitPrice = 150L,
                    totalPrice = 1_500L
                )
            )
        )
        assertEquals(120L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)

        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "MOVING-AVG-SALE-01",
                type = "فروش",
                subtotal = 800L,
                finalTotal = 800L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای میانگین موزون",
                    quantity = 4.0,
                    unitPrice = 200L,
                    totalPrice = 800L,
                    // A client-supplied value must not override repository cost calculation.
                    purchaseUnitCost = 999L
                )
            )
        )
        assertEquals(120L, repository.getInvoiceWithItemsDirect(saleId)!!.items.single().purchaseUnitCost)
        assertEquals(16.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "MOVING-AVG-PURCHASE-03",
                type = "خرید",
                subtotal = 2_000L,
                finalTotal = 2_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای میانگین موزون",
                    quantity = 10.0,
                    unitPrice = 200L,
                    totalPrice = 2_000L
                )
            )
        )
        assertEquals(151L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
        // A later purchase may change the live average, never the past sale snapshot.
        assertEquals(120L, repository.getInvoiceWithItemsDirect(saleId)!!.items.single().purchaseUnitCost)
    }

    @Test
    fun test_return_of_legacy_sale_keeps_unknown_historical_cost_visible() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای فروش قدیمی بدون بهای ثبت‌شده", purchasePrice = 150L, currentStock = 0.0)
        )
        // Seed an existing legacy row without the historical cost snapshot. New finalized
        // sales created through the repository must always capture the current purchase cost.
        val sourceSaleId = db.invoiceDao().insertInvoice(
            Invoice(
                invoiceNumber = "LEGACY-SALE-WITHOUT-COST-SNAPSHOT",
                type = "فروش",
                dateShamsi = "1405/08/01",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            )
        )
        db.invoiceDao().insertInvoiceItems(listOf(
            InvoiceItem(
                invoiceId = sourceSaleId,
                productId = productId,
                productName = "کالای فروش قدیمی بدون بهای ثبت‌شده",
                quantity = 1.0,
                unitPrice = 100L,
                totalPrice = 100L,
                purchaseUnitCost = null
            )
        ))
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()
        assertNull(sourceItem.purchaseUnitCost)

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-RETURN-WITHOUT-COST-SNAPSHOT",
                type = "برگشت_فروش",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی",
                sourceInvoiceId = sourceSaleId
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = sourceItem.productName,
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    sourceInvoiceItemId = sourceItem.id
                )
            )
        )
        val returnedItem = repository.getInvoiceWithItemsDirect(returnId)!!.items.single()
        assertNull(returnedItem.purchaseUnitCost)
        // The legacy sale already reduced stock to zero; returning one unit restores it to one.
        assertEquals(1.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        // The warehouse uses today's average only as the operational estimate,
        // but the return line remains explicitly marked as lacking historical cost.
        val movement = db.stockDao().getAllMovementsDirect()
            .single { it.referenceInvoiceNumber == "LEGACY-RETURN-WITHOUT-COST-SNAPSHOT" }
        assertEquals(150L, movement.unitPrice)
    }

    @Test
    fun test_invoice_line_decimal_amounts_match_repository_big_decimal_rounding() {
        assertEquals(29L, calculateInvoiceLineTotal(0.29, 100L, 0L))
        assertEquals(10L, calculateInvoiceLineTotal(0.1, 101L, 0L))
        assertEquals(28L, calculateInvoiceLineTotal(0.29, 100L, 1L))
        assertNull(calculateInvoiceLineTotal(0.29, 100L, 30L))
        assertNull(calculateInvoiceLineTotal(Double.NaN, 100L, 0L))
        assertNull(calculateInvoiceLineTotal(Double.POSITIVE_INFINITY, 100L, 0L))
        assertNull(calculateInvoiceLineTotal(1.0, -1L, 0L))
        assertNull(calculateInvoiceLineTotal(1.0, 100L, -1L))
        assertNull(calculateInvoiceLineTotal(Double.MAX_VALUE, 2L, 0L))
    }

    @Test
    fun test_dashboard_financial_totals_use_exact_big_integer_sums_and_flag_overflow() {
        val accountBalancesThatTemporarilyExceedLongButResolve =
            listOf(Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE)
        val safeSum = calculateSafeLongSum(accountBalancesThatTemporarilyExceedLongButResolve)
        assertEquals(Long.MAX_VALUE - 1L, safeSum.value)
        assertFalse(safeSum.overflowed)

        val sale = Invoice(
            id = 1L,
            invoiceNumber = "SAFE-PNL-SALE",
            type = "فروش",
            subtotal = 100L,
            finalTotal = 100L,
            status = "قطعی"
        )
        val saleReturn = Invoice(
            id = 2L,
            invoiceNumber = "SAFE-PNL-RETURN",
            type = "برگشت_فروش",
            subtotal = 25L,
            finalTotal = 25L,
            status = "قطعی"
        )
        val saleItems = listOf(
            InvoiceItem(
                invoiceId = 1L,
                productId = 1L,
                productName = "کالای سودآزمایی",
                quantity = 1.0,
                unitPrice = 100L,
                totalPrice = 100L,
                purchaseUnitCost = 60L
            ),
            InvoiceItem(
                invoiceId = 2L,
                productId = 1L,
                productName = "کالای سودآزمایی",
                quantity = 0.25,
                unitPrice = 100L,
                totalPrice = 25L,
                purchaseUnitCost = 60L
            )
        )
        val normalMetrics = calculateDashboardFinancialMetrics(
            invoices = listOf(sale, saleReturn),
            invoiceItems = saleItems,
            products = emptyList(),
            transactions = listOf(
                FinancialTransaction(type = "هزینه", amount = 20L),
                FinancialTransaction(type = "درآمد_متفرقه", amount = 10L)
            ),
            accounts = listOf(BankAccount(title = "حساب سالم", currentBalance = 500L)),
            customers = listOf(
                Customer(name = "مشتری سالم", currentBalance = 200L),
                Customer(name = "تأمین‌کننده سالم", type = "تأمین‌کننده", currentBalance = -100L)
            ),
            cheques = listOf(
                Cheque(
                    chequeNumber = "PENDING-SAFE-01",
                    amount = 40L,
                    bankName = "بانک",
                    dueDateShamsi = "1405/10/20",
                    type = ChequeType.RECEIVABLE,
                    status = ChequeStatus.PENDING
                )
            )
        )
        assertEquals(75L, normalMetrics.totalSales)
        assertEquals(45L, normalMetrics.totalCostOfGoodsSold)
        assertEquals(30L, normalMetrics.grossProfit)
        assertEquals(20L, normalMetrics.netProfit)
        assertEquals(500L, normalMetrics.totalCashAndBank)
        assertEquals(200L, normalMetrics.totalReceivables)
        assertEquals(100L, normalMetrics.totalPayables)
        assertEquals(40L, normalMetrics.pendingChequesAmount)
        assertFalse(normalMetrics.hasFinancialOverflow)

        val overflowMetrics = calculateDashboardFinancialMetrics(
            invoices = emptyList(),
            invoiceItems = emptyList(),
            products = listOf(
                Product(name = "موجودی با ارزش سرریز", purchasePrice = Long.MAX_VALUE, currentStock = 2.0)
            ),
            transactions = emptyList(),
            accounts = listOf(
                BankAccount(title = "حساب بزرگ اول", currentBalance = Long.MAX_VALUE),
                BankAccount(title = "حساب بزرگ دوم", currentBalance = 1L)
            ),
            customers = listOf(
                Customer(name = "مشتری بزرگ اول", currentBalance = Long.MAX_VALUE),
                Customer(name = "مشتری بزرگ دوم", currentBalance = Long.MAX_VALUE)
            ),
            cheques = listOf(
                Cheque(
                    chequeNumber = "PENDING-OVERFLOW-01",
                    amount = Long.MAX_VALUE,
                    bankName = "بانک",
                    dueDateShamsi = "1405/10/20",
                    type = ChequeType.RECEIVABLE,
                    status = ChequeStatus.PENDING
                ),
                Cheque(
                    chequeNumber = "PENDING-OVERFLOW-02",
                    amount = 1L,
                    bankName = "بانک",
                    dueDateShamsi = "1405/10/20",
                    type = ChequeType.RECEIVABLE,
                    status = ChequeStatus.PENDING
                )
            )
        )
        assertEquals(Long.MAX_VALUE, overflowMetrics.totalCashAndBank)
        assertEquals(Long.MAX_VALUE, overflowMetrics.totalReceivables)
        assertEquals(Long.MAX_VALUE, overflowMetrics.inventoryValue)
        assertEquals(Long.MAX_VALUE, overflowMetrics.pendingChequesAmount)
        assertTrue(overflowMetrics.hasFinancialOverflow)

        val productTotals = calculateProductValueTotals(
            listOf(
                Product(
                    name = "کالای ارزش‌گذاری سرریز",
                    currentStock = 2.0,
                    purchasePrice = Long.MAX_VALUE,
                    salePrice = Long.MAX_VALUE
                )
            )
        )
        assertEquals(Long.MAX_VALUE, productTotals.purchaseValue.value)
        assertEquals(Long.MAX_VALUE, productTotals.saleValue.value)
        assertTrue(productTotals.overflowed)
        assertTrue(calculateSafeProductValue(2.0, Long.MAX_VALUE).overflowed)
        assertTrue(calculateSafeLongDifference(Long.MAX_VALUE, Long.MIN_VALUE).overflowed)
    }

    @Test
    fun test_customer_and_account_classification_cannot_change_after_financial_history() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده دارای فاکتور", type = "تأمین‌کننده")
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PARTY-TYPE-HISTORY-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده دارای فاکتور",
                finalTotal = 100L,
                status = "قطعی"
            ),
            emptyList()
        )
        val supplier = db.customerDao().getCustomerByIdDirect(supplierId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCustomer(supplier.copy(type = "مشتری"))
            }
        }
        assertEquals(
            "تأمین‌کننده",
            db.customerDao().getCustomerByIdDirect(supplierId)!!.type
        )

        val accountId = repository.saveAccount(
            BankAccount(title = "حساب بانکی دارای سابقه", type = "بانک", currentBalance = 0L)
        )
        repository.recordAccountDeposit(accountId, 50L, category = "واریز آزمایشی")
        val bankAccount = repository.getAccountByIdDirect(accountId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveAccount(bankAccount.copy(type = "صندوق"))
            }
        }
        assertEquals("بانک", repository.getAccountByIdDirect(accountId)!!.type)
        assertEquals(50L, repository.getAccountByIdDirect(accountId)!!.currentBalance)

        // Classification remains editable before any balance or financial history exists.
        val cleanPartyId = repository.saveCustomer(
            Customer(name = "طرف حساب بدون سابقه", type = "تأمین‌کننده")
        )
        repository.saveCustomer(
            db.customerDao().getCustomerByIdDirect(cleanPartyId)!!.copy(type = "هر دو")
        )
        assertEquals("هر دو", db.customerDao().getCustomerByIdDirect(cleanPartyId)!!.type)

        val cleanAccountId = repository.saveAccount(
            BankAccount(title = "حساب آزمایشی بدون سابقه", type = "بانک", currentBalance = 0L)
        )
        repository.saveAccount(
            repository.getAccountByIdDirect(cleanAccountId)!!.copy(type = "صندوق")
        )
        assertEquals("صندوق", repository.getAccountByIdDirect(cleanAccountId)!!.type)
    }

    @Test
    fun test_editing_customer_or_account_from_stale_form_does_not_restore_old_balance() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری قبل از دریافت", type = "مشتری", currentBalance = 500L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب قبل از دریافت", currentBalance = 1_000L)
        )
        // Simulate forms opened before the financial transaction was posted.
        val staleCustomer = db.customerDao().getCustomerByIdDirect(customerId)!!
        val staleAccount = repository.getAccountByIdDirect(accountId)!!

        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100L,
                customerId = customerId,
                bankAccountId = accountId,
                paymentMethod = PaymentMethod.CASH
            )
        )
        assertEquals(400L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_100L, repository.getAccountByIdDirect(accountId)!!.currentBalance)

        repository.saveCustomer(staleCustomer.copy(name = "مشتری با نام ویرایش‌شده"))
        repository.saveAccount(staleAccount.copy(title = "حساب با عنوان ویرایش‌شده"))

        assertEquals("مشتری با نام ویرایش‌شده", db.customerDao().getCustomerByIdDirect(customerId)!!.name)
        assertEquals("حساب با عنوان ویرایش‌شده", repository.getAccountByIdDirect(accountId)!!.title)
        assertEquals(400L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_100L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
    }

    @Test
    fun test_direct_invoice_save_cannot_bypass_required_account_for_cash_settlement() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری مسیر مستقیم بدون حساب", type = "مشتری")
        )
        val beforeTransactions = db.transactionDao().getAllTransactionsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "DIRECT-PAYMENT-MISSING-ACCOUNT-01",
                        type = "فروش",
                        customerId = customerId,
                        subtotal = 100L,
                        finalTotal = 100L,
                        paidAmount = 100L,
                        remainingBalance = 0L,
                        paymentMethod = PaymentMethod.CASH,
                        status = "قطعی"
                    ),
                    emptyList(),
                    listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 100L))
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("DIRECT-PAYMENT-MISSING-ACCOUNT-01"))
        assertTrue(db.invoiceDao().getAllInvoicePaymentsDirect().isEmpty())
        assertEquals(beforeTransactions, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "LEGACY-PAYMENT-MISSING-ACCOUNT-02",
                        type = "فروش",
                        customerId = customerId,
                        subtotal = 100L,
                        finalTotal = 100L,
                        paidAmount = 100L,
                        remainingBalance = 0L,
                        paymentMethod = PaymentMethod.CASH,
                        status = "قطعی"
                    ),
                    emptyList()
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("LEGACY-PAYMENT-MISSING-ACCOUNT-02"))
        assertEquals(beforeTransactions, db.transactionDao().getAllTransactionsDirect().size)

        val inactiveAccountId = repository.saveAccount(
            BankAccount(title = "حساب غیرفعال تسویه قدیمی", currentBalance = 1_000L)
        )
        repository.setAccountActiveStatus(inactiveAccountId, false)
        val inactiveAccountTransactionsBefore = db.transactionDao().getAllTransactionsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "LEGACY-PAYMENT-INACTIVE-ACCOUNT-03",
                        type = "فروش",
                        customerId = customerId,
                        subtotal = 100L,
                        finalTotal = 100L,
                        paidAmount = 100L,
                        remainingBalance = 0L,
                        paymentMethod = PaymentMethod.CASH,
                        bankAccountId = inactiveAccountId,
                        status = "قطعی"
                    ),
                    emptyList()
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("LEGACY-PAYMENT-INACTIVE-ACCOUNT-03"))
        assertEquals(1_000L, repository.getAccountByIdDirect(inactiveAccountId)!!.currentBalance)
        assertEquals(inactiveAccountTransactionsBefore, db.transactionDao().getAllTransactionsDirect().size)
    }

    @Test
    fun test_immediate_invoice_payment_cannot_be_recorded_without_cash_or_bank_account() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری بدون حساب تسویه", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای بدون حساب تسویه", purchasePrice = 20L, currentStock = 5.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PAYMENT-MISSING-ACCOUNT-01",
                type = "فروش",
                customerId = customerId,
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای بدون حساب تسویه",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        val beforeCustomer = db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        val beforeTransactions = db.transactionDao().getAllTransactionsDirect().size

        listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER).forEachIndexed { index, method ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.addPaymentToInvoice(
                        invoiceId,
                        InvoicePayment(method = method, amount = 100L)
                    )
                }
            }
            assertTrue(db.invoiceDao().getPaymentsForInvoiceDirect(invoiceId).isEmpty())
            assertEquals(0L, db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.paidAmount)
            assertEquals(beforeCustomer, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
            assertEquals(beforeTransactions, db.transactionDao().getAllTransactionsDirect().size)
        }
    }

    @Test
    fun test_payment_rows_that_overflow_long_cannot_match_invoice_paid_amount_by_wrapping() = runBlocking {
        val invoiceNumber = "PAYMENT-SUM-OVERFLOW-01"
        val transactionCount = db.transactionDao().getAllTransactionsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = invoiceNumber,
                        type = "فروش",
                        subtotal = 0L,
                        finalTotal = Long.MAX_VALUE - 2L,
                        paidAmount = Long.MAX_VALUE - 2L,
                        remainingBalance = 0L,
                        status = "قطعی"
                    ),
                    emptyList(),
                    listOf(
                        InvoicePayment(method = PaymentMethod.CASH, amount = Long.MAX_VALUE),
                        InvoicePayment(method = PaymentMethod.CASH, amount = Long.MAX_VALUE),
                        InvoicePayment(method = PaymentMethod.CASH, amount = Long.MAX_VALUE)
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber))
        assertEquals(transactionCount, db.transactionDao().getAllTransactionsDirect().size)
        assertTrue(db.invoiceDao().getAllInvoicePaymentsDirect().isEmpty())
    }

    @Test
    fun test_customer_and_bank_balance_overflow_is_rejected_with_full_transaction_rollback() = runBlocking {
        val maxCustomerId = repository.saveCustomer(
            Customer(name = "مشتری مرز مثبت", type = "مشتری", currentBalance = Long.MAX_VALUE)
        )
        val minCustomerId = repository.saveCustomer(
            Customer(name = "مشتری مرز منفی", type = "مشتری", currentBalance = Long.MIN_VALUE)
        )
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون سرریز حساب", purchasePrice = 10L, currentStock = 2.0)
        )
        val accountForReceipt = repository.saveAccount(
            BankAccount(title = "حساب دریافت سرریز مشتری", currentBalance = 500L)
        )

        val beforeProduct = db.productDao().getProductByIdDirect(productId)!!
        val beforeMovements = db.stockDao().getAllMovementsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "CUSTOMER-BALANCE-OVERFLOW-SALE",
                        type = "فروش",
                        customerId = maxCustomerId,
                        subtotal = 100L,
                        finalTotal = 100L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون سرریز حساب",
                            quantity = 1.0,
                            unitPrice = 100L,
                            totalPrice = 100L
                        )
                    )
                )
            }
        }
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("CUSTOMER-BALANCE-OVERFLOW-SALE"))
        assertEquals(Long.MAX_VALUE, db.customerDao().getCustomerByIdDirect(maxCustomerId)!!.currentBalance)
        assertEquals(beforeProduct, db.productDao().getProductByIdDirect(productId))
        assertEquals(beforeMovements, db.stockDao().getAllMovementsDirect().size)

        val transactionCount = db.transactionDao().getAllTransactionsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "دریافت_از_مشتری",
                        amount = 1L,
                        customerId = minCustomerId,
                        bankAccountId = accountForReceipt,
                        paymentMethod = PaymentMethod.CASH
                    )
                )
            }
        }
        assertEquals(Long.MIN_VALUE, db.customerDao().getCustomerByIdDirect(minCustomerId)!!.currentBalance)
        assertEquals(500L, repository.getAccountByIdDirect(accountForReceipt)!!.currentBalance)
        assertEquals(transactionCount, db.transactionDao().getAllTransactionsDirect().size)

        val maxAccountId = repository.saveAccount(
            BankAccount(title = "حساب مرز مثبت", currentBalance = Long.MAX_VALUE)
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.recordAccountDeposit(maxAccountId, 1L) }
        }
        assertEquals(Long.MAX_VALUE, repository.getAccountByIdDirect(maxAccountId)!!.currentBalance)

        val minAccountId = repository.saveAccount(
            BankAccount(title = "حساب مرز منفی", currentBalance = Long.MIN_VALUE)
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.recordAccountWithdrawal(minAccountId, 1L) }
        }
        assertEquals(Long.MIN_VALUE, repository.getAccountByIdDirect(minAccountId)!!.currentBalance)

        val transferSourceId = repository.saveAccount(
            BankAccount(title = "حساب مبدأ انتقال سرریز", currentBalance = 100L)
        )
        val transferDestinationId = repository.saveAccount(
            BankAccount(title = "حساب مقصد انتقال سرریز", currentBalance = Long.MAX_VALUE)
        )
        val transferTransactionCount = db.transactionDao().getAllTransactionsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.transferBetweenAccounts(
                    fromAccountId = transferSourceId,
                    toAccountId = transferDestinationId,
                    amount = 1L,
                    description = "انتقال نباید مقصد را سرریز کند"
                )
            }
        }
        assertEquals(100L, repository.getAccountByIdDirect(transferSourceId)!!.currentBalance)
        assertEquals(Long.MAX_VALUE, repository.getAccountByIdDirect(transferDestinationId)!!.currentBalance)
        assertEquals(transferTransactionCount, db.transactionDao().getAllTransactionsDirect().size)
    }


    @Test
    fun test_open_negative_stock_layers_reconcile_to_physical_quantity_and_distinct_provisional_costs() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون تطبیق لایه‌های کسری",
                purchasePrice = 60L,
                salePrice = 100L,
                currentStock = 0.0
            )
        )

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SHORTFALL-LAYER-SALE-ONE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 10_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تطبیق لایه‌های کسری",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SHORTFALL-LAYER-PURCHASE-PARTIAL",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 20_000L,
                subtotal = 80L,
                finalTotal = 80L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تطبیق لایه‌های کسری",
                    quantity = 1.0,
                    unitPrice = 80L,
                    totalPrice = 80L
                )
            )
        )

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SHORTFALL-LAYER-SALE-TWO",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 30_000L,
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون تطبیق لایه‌های کسری",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )

        val product = db.productDao().getProductByIdDirect(productId)!!
        val openLayers = db.negativeStockCostDao().getAllShortageLayersDirect()
            .filter { it.openQuantity.toBigDecimal().signum() > 0 }
            .sortedBy { it.createdAt }

        assertEquals(-2.0, product.currentStock, 0.0001)
        assertEquals(80L, product.purchasePrice)
        assertEquals(2, openLayers.size)
        assertEquals(listOf("1", "1"), openLayers.map { it.openQuantity })
        assertEquals(listOf(60L, 80L), openLayers.map { it.provisionalUnitCost })

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = productId,
                    quantityDelta = 1.0,
                    type = "ورود_دستی",
                    reason = "تست جلوگیری از شکستن لایه FIFO"
                )
            }
        }
        assertEquals(-2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.0001)
        assertEquals(
            listOf("1", "1"),
            db.negativeStockCostDao().getAllShortageLayersDirect()
                .filter { it.openQuantity.toBigDecimal().signum() > 0 }
                .sortedBy { it.createdAt }
                .map { it.openQuantity }
        )

        val valuation = calculateInventoryValuation(listOf(product), openLayers)
        assertEquals(140L, valuation.shortfallCost)
        assertEquals(1, valuation.negativeStockProductCount)
        assertEquals(0, valuation.unreconciledShortageProductCount)

        val dashboardMetrics = calculateDashboardFinancialMetrics(
            invoices = emptyList(),
            invoiceItems = emptyList(),
            products = listOf(product),
            transactions = emptyList(),
            accounts = emptyList(),
            customers = emptyList(),
            cheques = emptyList(),
            shortageLayers = openLayers
        )
        assertEquals(140L, dashboardMetrics.inventoryShortfallCost)
        assertEquals(0, dashboardMetrics.unreconciledShortageProductCount)

        // The old product-average-only calculation would value both units at 80.
        val legacyFallback = calculateInventoryValuation(listOf(product))
        assertEquals(160L, legacyFallback.shortfallCost)
        assertEquals(1, legacyFallback.unreconciledShortageProductCount)
    }


    @Test
    fun test_purchase_rolls_back_atomically_when_open_fifo_layers_do_not_match_negative_stock() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون مغایرت لایه و موجودی",
                purchasePrice = 60L,
                salePrice = 100L,
                currentStock = 0.0
            )
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SHORTFALL-MISMATCH-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 41_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون مغایرت لایه و موجودی",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )
        val layersBefore = db.negativeStockCostDao().getAllShortageLayersDirect()
        assertEquals("2", layersBefore.single().openQuantity)

        // Simulate an old/manual stock edit that bypassed the FIFO-aware repository.
        db.productDao().updateStock(productId, -1.0)
        val movementsBefore = db.stockDao().getAllMovementsDirect()
        val invoicesBefore = db.invoiceDao().getAllInvoicesDirect()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "SHORTFALL-MISMATCH-PURCHASE",
                        type = "خرید",
                        dateShamsi = PersianDateHelper.getTodayPersianString(),
                        timestamp = 42_000L,
                        subtotal = 80L,
                        finalTotal = 80L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون مغایرت لایه و موجودی",
                            quantity = 1.0,
                            unitPrice = 80L,
                            totalPrice = 80L
                        )
                    )
                )
            }
        }

        val productAfterFailure = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(-1.0, productAfterFailure.currentStock, 0.0001)
        assertEquals(60L, productAfterFailure.purchasePrice)
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect())
        assertEquals(invoicesBefore.map { it.id }.toSet(), db.invoiceDao().getAllInvoicesDirect().map { it.id }.toSet())
        assertEquals(layersBefore, db.negativeStockCostDao().getAllShortageLayersDirect())
        assertTrue(db.negativeStockCostDao().getAllCostAllocationsDirect().isEmpty())
    }

    @Test
    fun test_purchase_after_negative_stock_resets_live_average_without_rewriting_past_sale_cost() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای کسری موجودی", purchasePrice = 80L, salePrice = 150L)
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "NEGATIVE-STOCK-COST-SALE",
                type = "فروش",
                subtotal = 450L,
                finalTotal = 450L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای کسری موجودی",
                    quantity = 3.0,
                    unitPrice = 150L,
                    totalPrice = 450L
                )
            )
        )
        assertEquals(-3.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(80L, repository.getInvoiceWithItemsDirect(saleId)!!.items.single().purchaseUnitCost)

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "NEGATIVE-STOCK-COST-PURCHASE",
                type = "خرید",
                subtotal = 600L,
                finalTotal = 600L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای کسری موجودی",
                    quantity = 5.0,
                    unitPrice = 120L,
                    totalPrice = 600L
                )
            )
        )
        val updated = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(2.0, updated.currentStock, 0.001)
        assertEquals(120L, updated.purchasePrice)
        assertEquals(80L, repository.getInvoiceWithItemsDirect(saleId)!!.items.single().purchaseUnitCost)
    }

    @Test
    fun test_finalized_invoice_cannot_be_downgraded_to_draft_or_change_stock_effects() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای تبدیل قطعی به پیش‌نویس", purchasePrice = 80L, currentStock = 4.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FINALIZED-TO-DRAFT-STOCK-01",
                type = "فروش",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای تبدیل قطعی به پیش‌نویس",
                    quantity = 2.0,
                    unitPrice = 100L,
                    discount = 100L,
                    totalPrice = 100L
                )
            )
        )
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)

        val finalized = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    finalized.invoice.copy(status = "پیش‌نویس"),
                    finalized.items,
                    finalized.payments
                )
            }
        }

        assertEquals("قطعی", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(
            1,
            db.stockDao().getAllMovementsDirect()
                .count { it.referenceInvoiceNumber == "FINALIZED-TO-DRAFT-STOCK-01" }
        )
    }

    @Test
    fun test_finalized_sale_metadata_edit_after_later_stock_movements_does_not_replay_inventory() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای ویرایش غیرانباری", purchasePrice = 100L, currentStock = 5.0)
        )
        val firstSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SAFE-METADATA-EDIT-SALE-01",
                type = "فروش",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای ویرایش غیرانباری",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SAFE-METADATA-EDIT-SALE-02",
                type = "فروش",
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای ویرایش غیرانباری",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L
                )
            )
        )
        val stockBeforeEdit = db.productDao().getProductByIdDirect(productId)!!
        val movementCountBeforeEdit = db.stockDao().getAllMovementsDirect()
            .count { it.productId == productId }
        val originalSale = repository.getInvoiceWithItemsDirect(firstSaleId)!!

        repository.saveInvoiceWithItems(
            originalSale.invoice.copy(notes = "توضیحات تکمیل‌شده پس از ثبت"),
            originalSale.items,
            originalSale.payments
        )

        val stockAfterEdit = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(2.0, stockBeforeEdit.currentStock, 0.001)
        assertEquals(stockBeforeEdit.currentStock, stockAfterEdit.currentStock, 0.001)
        assertEquals(stockBeforeEdit.purchasePrice, stockAfterEdit.purchasePrice)
        assertEquals(
            movementCountBeforeEdit,
            db.stockDao().getAllMovementsDirect().count { it.productId == productId }
        )
        assertEquals(
            "توضیحات تکمیل‌شده پس از ثبت",
            repository.getInvoiceWithItemsDirect(firstSaleId)!!.invoice.notes
        )
    }

    @Test
    fun test_legacy_finalized_invoice_without_linked_stock_movement_cannot_change_inventory_after_any_stock_history() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای فاکتور legacy", purchasePrice = 100L, currentStock = 0.0)
        )
        val invoiceId = db.invoiceDao().insertInvoice(
            Invoice(
                invoiceNumber = "LEGACY-INVOICE-WITHOUT-STOCK-MOVEMENT",
                type = "فروش",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            )
        )
        db.invoiceDao().insertInvoiceItems(
            listOf(
                InvoiceItem(
                    invoiceId = invoiceId,
                    productId = productId,
                    productName = "کالای فاکتور legacy",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        // A later/manual movement exists, but no movement is linked to the legacy invoice.
        repository.recordManualStockAdjustment(productId, 2.0, "ورود_دستی", "گردش پس از فاکتور قدیمی")

        val legacyInvoice = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    legacyInvoice.invoice,
                    listOf(legacyInvoice.items.single().copy(quantity = 2.0, totalPrice = 200L)),
                    legacyInvoice.payments
                )
            }
        }
        assertEquals(2.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(
            1.0,
            repository.getInvoiceWithItemsDirect(invoiceId)!!.items.single().quantity,
            0.001
        )
    }

    @Test
    fun test_editing_purchase_after_a_later_stock_movement_is_rejected_atomically() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای وابسته به گردش بعدی", purchasePrice = 100L, currentStock = 10.0)
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-DEPENDENCY-PURCHASE",
                type = "خرید",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای وابسته به گردش بعدی",
                    quantity = 5.0,
                    unitPrice = 200L,
                    totalPrice = 1_000L
                )
            )
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "COST-DEPENDENCY-SALE",
                type = "فروش",
                subtotal = 600L,
                finalTotal = 600L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای وابسته به گردش بعدی",
                    quantity = 3.0,
                    unitPrice = 200L,
                    totalPrice = 600L
                )
            )
        )
        val productBeforeEdit = db.productDao().getProductByIdDirect(productId)!!
        val purchaseBeforeEdit = repository.getInvoiceWithItemsDirect(purchaseId)!!
        assertEquals(12.0, productBeforeEdit.currentStock, 0.001)
        assertEquals(133L, productBeforeEdit.purchasePrice)
        assertEquals(133L, repository.getInvoiceWithItemsDirect(saleId)!!.items.single().purchaseUnitCost)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    purchaseBeforeEdit.invoice.copy(subtotal = 1_250L, finalTotal = 1_250L),
                    listOf(
                        purchaseBeforeEdit.items.single().copy(
                            unitPrice = 250L,
                            totalPrice = 1_250L
                        )
                    )
                )
            }
        }
        assertEquals(productBeforeEdit, db.productDao().getProductByIdDirect(productId))
        assertEquals(
            200L,
            repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single().unitPrice
        )
    }

    @Test
    fun test_editing_purchase_restores_exact_pre_invoice_weighted_average_without_rounding_drift() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای بازگشت دقیق میانگین", purchasePrice = 100L, currentStock = 1.0)
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "EXACT-AVERAGE-EDIT-01",
                type = "خرید",
                subtotal = 101L,
                finalTotal = 101L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای بازگشت دقیق میانگین",
                    quantity = 1.0,
                    unitPrice = 101L,
                    totalPrice = 101L
                )
            )
        )
        // (100 + 101) / 2 = 100.5, rounded to 101 in Product.purchasePrice.
        assertEquals(101L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
        val beforeEdit = repository.getInvoiceWithItemsDirect(purchaseId)!!

        repository.saveInvoiceWithItems(
            beforeEdit.invoice.copy(subtotal = 120L, finalTotal = 120L),
            listOf(
                beforeEdit.items.single().copy(
                    unitPrice = 120L,
                    totalPrice = 120L
                )
            )
        )

        val updatedProduct = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(2.0, updatedProduct.currentStock, 0.001)
        // The pre-invoice average is restored from the stock movement snapshot:
        // (100 + 120) / 2 = 110, not 111 from reversing the rounded average.
        assertEquals(110L, updatedProduct.purchasePrice)
        assertEquals(
            120L,
            repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single().purchaseUnitCost
        )
    }

    @Test
    fun test_existing_product_weighted_average_cannot_be_overwritten_from_product_form() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای بهای خودکار", purchasePrice = 100L, currentStock = 2.0)
        )
        val current = db.productDao().getProductByIdDirect(productId)!!
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveProduct(current.copy(purchasePrice = 125L)) }
        }
        assertEquals(100L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)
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

        // A later purchase updates the live weighted average without rewriting
        // the historical sale's unit-cost snapshot.
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "BACKUP-HISTORICAL-COST-PURCHASE-01",
                type = "خرید",
                subtotal = 240L,
                finalTotal = 240L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون بهای تاریخی",
                    quantity = 2.0,
                    unitPrice = 120L,
                    totalPrice = 240L
                )
            )
        )
        val loadedInvoice = repository.getInvoiceWithItemsDirect(
            db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber)!!.id
        )!!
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
            var restoreFailure: String? = null
            val restoreSucceeded = BackupHelper.restoreBackupFromJsonWithDiagnostics(
                backupJson, restoredRepository
            ) { failure -> restoreFailure = "${failure.javaClass.simpleName}: ${failure.message}" }
            assertTrue("Restore failed: $restoreFailure", restoreSucceeded)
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

            val restoredPurchaseMovement = restoredDb.stockDao()
                .getAllMovementsDirect()
                .single { it.referenceInvoiceNumber == "BACKUP-HISTORICAL-COST-PURCHASE-01" }
            assertEquals(90L, restoredPurchaseMovement.previousPurchaseUnitCost)
            assertEquals(120L, restoredPurchaseMovement.newPurchaseUnitCost)
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun test_invoice_rejects_invalid_quantities_without_changing_stock_or_saving_invoice(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون مقدار فاکتور", currentStock = 5.0)
        )
        val stockMovementsBefore = db.stockDao().getAllMovementsDirect()
        val invalidQuantities = listOf(
            Double.NaN,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
            0.0,
            -1.0
        )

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
        assertEquals(stockMovementsBefore, db.stockDao().getAllMovementsDirect())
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
                        subtotal = 200_000L,
                        finalTotal = 200_000L,
                        paidAmount = 0L,
                        remainingBalance = 200_000L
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
        val bankId = repository.saveAccount(BankAccount(title = "حساب تعارض پرداخت", type = "بانک", currentBalance = 0L))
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
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 40_000L, bankAccountId = bankId))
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
        val bankId = repository.saveAccount(BankAccount(title = "حساب تعارض گردش", type = "بانک", currentBalance = 0L))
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
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 30_000L, bankAccountId = bankId))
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
    fun test_restore_skips_duplicate_invoice_payment_ledger_but_keeps_cheque_lifecycle_event() = runBlocking {
        val bankId = repository.saveAccount(BankAccount(title = "حساب ادغام پرداخت", type = "بانک", currentBalance = 0L))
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
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 25_000L, bankAccountId = bankId))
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

        var restoreFailure: String? = null
        val restoreSucceeded = BackupHelper.restoreBackupFromJsonWithDiagnostics(
            crossDeviceBackup.toString(), repository
        ) { failure -> restoreFailure = "${failure.javaClass.simpleName}: ${failure.message}" }
        assertTrue("Restore failed: $restoreFailure", restoreSucceeded)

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
    fun test_restore_rejects_cross_device_invoice_number_when_financial_header_differs() = runBlocking {
        val invoiceNumber = "CROSS-DEVICE-HEADER-CONFLICT-9705"
        val localInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                dateShamsi = "1405/09/05",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 0L,
                remainingBalance = 100_000L,
                status = "قطعی"
            ),
            emptyList()
        )
        val original = db.invoiceDao().getInvoiceByIdDirect(localInvoiceId)!!
        val conflictingBackup = JSONObject()
            .put(
                "invoices",
                JSONArray().put(
                    JSONObject()
                        .put("id", 987654321L)
                        .put("invoiceNumber", invoiceNumber)
                        .put("type", "فروش")
                        .put("status", "قطعی")
                        .put("subtotal", 100_000L)
                        .put("finalTotal", 90_000L)
                        .put("paidAmount", 0L)
                        .put("remainingBalance", 90_000L)
                )
            )

        assertFalse(
            "Restore must reject the same invoice number with a different financial total.",
            BackupHelper.restoreBackupFromJson(conflictingBackup.toString(), repository)
        )
        assertEquals(original, db.invoiceDao().getInvoiceByIdDirect(localInvoiceId))
        assertEquals(1, db.invoiceDao().getAllInvoicesDirect().count { it.invoiceNumber == invoiceNumber })
    }

    @Test
    fun test_restore_keeps_new_invoice_transaction_when_payment_id_collides_with_local_payment() = runBlocking {
        val bankId = repository.saveAccount(BankAccount(title = "حساب تعارض محلی", type = "بانک", currentBalance = 0L))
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
            listOf(InvoicePayment(method = PaymentMethod.CASH, amount = 5_000L, bankAccountId = bankId))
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

        assertTrue(BackupHelper.restoreBackupFromJson(backupFromOtherDevice.toString(), repository))

        val restoredInvoice = db.invoiceDao().getInvoiceByNumberDirect(newInvoiceNumber)
        assertNotNull(restoredInvoice)
        val restoredTransactions = db.transactionDao()
            .getTransactionsForInvoiceDirect(newInvoiceNumber)
        assertEquals(1, restoredTransactions.size)
        assertEquals(localPaymentId, restoredTransactions.single().invoicePaymentId)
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
            Customer(name = "مشتری مستقل برای چک قدیمی", type = "مشتری")
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون چک مستقل", type = "تأمین‌کننده")
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "LEGACY-CHEQUE-EDIT-CANCEL-01",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون چک مستقل",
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
                customerName = "تأمین‌کننده آزمون چک مستقل",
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
    fun test_legacy_single_payment_invoice_cannot_post_cheque_without_cheque_record_48(): Unit = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب جلوگیری از چک بدون شناسه", type = "بانک", currentBalance = 5_000L)
        )
        val invoiceCountBefore = db.invoiceDao().getAllInvoicesDirect().size
        val transactionCountBefore = db.transactionDao().getAllTransactionsDirect().size

        listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE).forEachIndexed { index, method ->
            val invoiceNumber = "LEGACY-CHEQUE-FALLBACK-$index"
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.saveInvoiceWithItems(
                        Invoice(
                            invoiceNumber = invoiceNumber,
                            type = "فروش",
                            dateShamsi = "1405/09/08",
                            finalTotal = 300L,
                            paidAmount = 300L,
                            remainingBalance = 0L,
                            paymentMethod = method,
                            bankAccountId = accountId,
                            status = "قطعی"
                        ),
                        emptyList()
                    )
                }
            }
            assertNull(db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber))
        }

        // Failed legacy cheque postings must roll back the invoice and every financial effect.
        assertEquals(invoiceCountBefore, db.invoiceDao().getAllInvoicesDirect().size)
        assertEquals(transactionCountBefore, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(5_000L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertTrue(db.chequeDao().getAllChequesDirect().isEmpty())
    }

    @Test
    fun test_direct_supplier_payment_reduces_the_selected_supplier_payable_once() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده پرداخت مستقیم", type = "تأمین‌کننده", currentBalance = -700L)
        )
        val wrongPartyId = repository.saveCustomer(
            Customer(name = "مشتری نباید تأمین‌کننده باشد", type = "مشتری", currentBalance = 300L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب پرداخت مستقیم تأمین‌کننده", currentBalance = 1_000L)
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = 100L,
                        customerId = wrongPartyId,
                        bankAccountId = accountId,
                        paymentMethod = PaymentMethod.CASH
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
                        bankAccountId = accountId,
                        paymentMethod = PaymentMethod.CASH
                    )
                )
            }
        }
        assertEquals(-700L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(1_000L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        val openingTransactionCount = db.transactionDao().getAllTransactionsDirect().size
        assertEquals(
            3,
            db.transactionDao().getAllTransactionsDirect().count {
                it.type == "مانده_افتتاحیه_طرف_حساب" || it.type == "مانده_افتتاحیه_حساب"
            }
        )

        repository.recordTransaction(
            FinancialTransaction(
                type = "پرداخت_به_تأمین_کننده",
                amount = 250L,
                customerId = supplierId,
                customerName = "نام قدیمی/نامعتبر ارسالی از رابط",
                bankAccountId = accountId,
                paymentMethod = PaymentMethod.CASH,
                description = "پرداخت مستقیم به تأمین‌کننده"
            )
        )

        assertEquals(-450L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(750L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        val saved = db.transactionDao().getAllTransactionsDirect()
            .single { it.type == "پرداخت_به_تأمین_کننده" }
        assertEquals(openingTransactionCount + 1, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(supplierId, saved.customerId)
        assertEquals("تأمین‌کننده پرداخت مستقیم", saved.customerName)
        assertEquals(PaymentMethod.CASH, saved.paymentMethod)
    }

    @Test
    fun test_invoice_and_cheque_lifecycle_transaction_types_cannot_be_posted_standalone() = runBlocking {
        val partyId = repository.saveCustomer(
            Customer(name = "طرف حساب برای رویداد سیستمی", type = "هر دو", currentBalance = -500L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب رویداد سیستمی", currentBalance = 800L)
        )
        val beforeCount = db.transactionDao().getAllTransactionsDirect().size
        val reservedTypes = listOf(
            "دریافت_از_تأمین_کننده",
            "پرداخت_به_مشتری",
            "تسویه_فاکتور",
            "برگشت_وصول_چک",
            "برگشت_پرداخت_چک",
            "انتقال_حساب"
        )
        reservedTypes.forEachIndexed { index, reservedType ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.recordTransaction(
                        FinancialTransaction(
                            type = reservedType,
                            amount = 100L,
                            customerId = partyId,
                            bankAccountId = accountId,
                            paymentMethod = PaymentMethod.CASH,
                            description = "رویداد سیستمی نباید مستقل ثبت شود: $reservedType"
                        )
                    )
                }
            }
        }
        assertEquals(-500L, db.customerDao().getCustomerByIdDirect(partyId)!!.currentBalance)
        assertEquals(800L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertEquals(beforeCount, db.transactionDao().getAllTransactionsDirect().size)
    }

    @Test
    fun test_standalone_transactions_reject_missing_or_inactive_bank_account_without_ledger_effects() = runBlocking {
        val partyId = repository.saveCustomer(
            Customer(name = "مشتری برای تراکنش بدون حساب", type = "مشتری", currentBalance = 400L)
        )
        val beforeCount = db.transactionDao().getAllTransactionsDirect().size
        val missingAccountTypes = listOf("هزینه", "درآمد_متفرقه")
        missingAccountTypes.forEachIndexed { index, type ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.recordTransaction(
                        FinancialTransaction(
                            type = type,
                            amount = 50L,
                            paymentMethod = PaymentMethod.CASH
                        )
                    )
                }
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "دریافت_از_مشتری",
                        amount = 50L,
                        customerId = partyId,
                        paymentMethod = PaymentMethod.CASH
                    )
                )
            }
        }

        val inactiveAccountId = repository.saveAccount(
            BankAccount(title = "حساب غیرفعال تراکنش", currentBalance = 200L, isActive = false)
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "هزینه",
                        amount = 50L,
                        bankAccountId = inactiveAccountId,
                        paymentMethod = PaymentMethod.CASH
                    )
                )
            }
        }
        assertEquals(400L, db.customerDao().getCustomerByIdDirect(partyId)!!.currentBalance)
        assertEquals(200L, repository.getAccountByIdDirect(inactiveAccountId)!!.currentBalance)
        assertEquals(beforeCount + 1, db.transactionDao().getAllTransactionsDirect().size)
    }

    @Test
    fun test_standalone_transaction_rejects_unknown_payment_method_without_any_side_effect() = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب روش پرداخت نامعتبر", currentBalance = 700L)
        )
        val transactionCount = db.transactionDao().getAllTransactionsDirect().size
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "هزینه",
                        amount = 100L,
                        bankAccountId = accountId,
                        paymentMethod = "روش پرداخت ناشناخته"
                    )
                )
            }
        }
        assertEquals(700L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertEquals(transactionCount, db.transactionDao().getAllTransactionsDirect().size)
    }

    @Test
    fun test_standalone_unregistered_cheques_are_rejected_for_income_expense_and_supplier_payment_49(): Unit = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب تراکنش چکی مستقل", type = "بانک", currentBalance = 100L)
        )
        val transactionsBefore = repository.allTransactions.first().size
        val chequeTransactions = listOf(
            "دریافت_از_مشتری",
            "پرداخت_به_تأمین_کننده",
            "هزینه",
            "درآمد_متفرقه"
        )

        listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE).forEach { chequeMethod ->
            chequeTransactions.forEach { transactionType ->
                assertThrows(IllegalArgumentException::class.java) {
                    runBlocking {
                        repository.recordTransaction(
                            FinancialTransaction(
                                type = transactionType,
                                amount = 300L,
                                bankAccountId = accountId,
                                bankAccountName = "حساب تراکنش چکی مستقل",
                                paymentMethod = chequeMethod,
                                description = "چک ثبت‌نشده برای آزمون نوع $transactionType و روش $chequeMethod"
                            )
                        )
                    }
                }
            }
        }

        // A cheque without a cheque-ledger record is not cleared cash.
        assertEquals(100L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertEquals(transactionsBefore, repository.allTransactions.first().size)
        assertTrue(db.chequeDao().getAllChequesDirect().isEmpty())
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
        assertEquals(2, incomingHistory.count { it.trackingNumber == "REFUND-RECEIVABLE-50" })
        assertTrue(incomingHistory.any { it.type == "مانده_افتتاحیه_حساب" })
        assertEquals(1, incomingHistory.count { it.type == "دریافت_از_مشتری" })
        assertEquals(1, incomingHistory.count { it.type == "برگشت_وصول_چک" })

        // Repeating the same terminal transition must not apply the reversal twice.
        repository.refundCheque(incomingChequeId, "تکرار درخواست")
        assertEquals(100L, repository.getAccountByIdDirect(incomingAccountId)!!.currentBalance)
        assertEquals(2, repository.getTransactionsForAccountDirect(incomingAccountId).count { it.trackingNumber == "REFUND-RECEIVABLE-50" })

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
        assertEquals(2, outgoingHistory.count { it.trackingNumber == "VOID-PAYABLE-50" })
        assertTrue(outgoingHistory.any { it.type == "مانده_افتتاحیه_حساب" })
        assertEquals(1, outgoingHistory.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, outgoingHistory.count { it.type == "برگشت_پرداخت_چک" })

        repository.voidCheque(outgoingChequeId, "تکرار درخواست")
        assertEquals(1_000L, repository.getAccountByIdDirect(outgoingAccountId)!!.currentBalance)
        assertEquals(2, repository.getTransactionsForAccountDirect(outgoingAccountId).count { it.trackingNumber == "VOID-PAYABLE-50" })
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
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })

        // Repeating the refund is idempotent: no second bank reversal or ledger event.
        repository.refundCheque(cheque.id, "تکرار استرداد")
        assertEquals(100L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })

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
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })

        // A sale invoice is never cancelled through the ordinary cancellation path,
        // even after its cleared cheque has been refunded.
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
        val historyAfterCancelAttempt = db.transactionDao()
            .getTransactionsForInvoiceDirect("SALE-REFUND-CLEARED-CHEQUE-51")
        assertEquals(1, historyAfterCancelAttempt.count { it.type == "دریافت_از_مشتری" })
        assertEquals(1, historyAfterCancelAttempt.count { it.type == "برگشت_وصول_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })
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
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })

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
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })

        repository.cancelInvoice(editedInvoice)
        assertEquals("باطل شده", db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!.status)
        assertEquals(0L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(cheque.id)!!.status)
        val historyAfterCancel = db.transactionDao()
            .getTransactionsForInvoiceDirect("PUR-BOUNCED-CHEQUE-EDIT-CANCEL-52")
        assertEquals(1, historyAfterCancel.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, historyAfterCancel.count { it.type == "برگشت_پرداخت_چک" })
        assertEquals(2, repository.getTransactionsForAccountDirect(bankId).count { it.trackingNumber == cheque.chequeNumber })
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

            // Both refund and void reverse the bank debit from the earlier clearance.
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
    fun test_edit_sales_invoice_to_receipt_only_preserves_existing_customer_receipts_58() = runBlocking {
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

        val receiptOnly = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val preservedPayment = receiptOnly.payments.single()
        assertTrue(receiptOnly.items.isEmpty())
        assertEquals(0L, receiptOnly.invoice.finalTotal)
        assertEquals(80L, receiptOnly.invoice.paidAmount)
        assertEquals(0L, receiptOnly.invoice.remainingBalance)
        assertEquals(originalPayment.method, preservedPayment.method)
        assertEquals(originalPayment.amount, preservedPayment.amount)
        assertEquals(originalPayment.bankAccountId, preservedPayment.bankAccountId)
        assertEquals(originalPayment.trackingNumber, preservedPayment.trackingNumber)
        assertEquals(1_080L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(-80L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        val receiptTransactions = db.transactionDao().getTransactionsForInvoiceDirect("SALE-RECEIPT-ONLY-58")
        assertEquals(3, receiptTransactions.size)
        assertEquals(1, receiptTransactions.count { it.reversalOfTransactionId != null })
        val effectiveReceipt = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(preservedPayment.id)!!
        assertEquals(80L, effectiveReceipt.amount)
        assertEquals(preservedPayment.id, effectiveReceipt.invoicePaymentId)
        assertNull(effectiveReceipt.reversalOfTransactionId)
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
        assertEquals(2, invoiceTransactions.count { it.type == "پرداخت_به_تأمین_کننده" })
        assertEquals(1, invoiceTransactions.count { it.reversalOfTransactionId != null })
        val effectiveSupplierPayment = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(edited.payments.single().id)!!
        assertEquals(80L, effectiveSupplierPayment.amount)
        assertEquals("پرداخت_به_تأمین_کننده", effectiveSupplierPayment.type)
        assertNull(effectiveSupplierPayment.reversalOfTransactionId)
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
        val sourcePurchaseItem = repository.getInvoiceWithItemsDirect(sourcePurchaseId)!!.items.single()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-RETURN-OVER-QUANTITY-61",
                        type = "برگشت_خرید",
                        customerId = supplierId,
                        customerName = "تأمین‌کننده ویرایش برگشت خرید",
                        dateShamsi = "1405/10/28",
                        sourceInvoiceId = sourcePurchaseId,
                        subtotal = 500L,
                        finalTotal = 500L,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای برگشت خرید قابل ویرایش",
                            quantity = 5.0,
                            unitPrice = 100L,
                            totalPrice = 500L,
                            sourceInvoiceItemId = sourcePurchaseItem.id
                        )
                    )
                )
            }
        }
        assertEquals(6.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)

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
                sourceInvoiceId = sourcePurchaseId,
                paymentMethod = PaymentMethod.CASH,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت خرید قابل ویرایش",
                    quantity = 2.0,
                    unitPrice = 100L,
                    totalPrice = 200L,
                    purchaseUnitCost = 100L,
                    sourceInvoiceItemId = sourcePurchaseItem.id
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
        assertEquals(2, returnTransactions.count { it.type == "دریافت_از_تأمین_کننده" })
        assertEquals(1, returnTransactions.count { it.reversalOfTransactionId != null })
        val effectiveReturnReceipt = db.transactionDao()
            .getTransactionByInvoicePaymentIdDirect(editedReturn.payments.single().id)!!
        assertEquals(30L, effectiveReturnReceipt.amount)
        assertEquals("دریافت_از_تأمین_کننده", effectiveReturnReceipt.type)
        assertNull(effectiveReturnReceipt.reversalOfTransactionId)
    }

    @Test
    fun test_editing_purchase_return_replaces_pending_and_preserves_unchanged_cleared_receivable_cheques_59() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون برگشت خرید", type = "بانک", currentBalance = 1_000L)
        )

        val pendingSupplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک در انتظار برگشت خرید", type = "تأمین‌کننده")
        )
        val pendingReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-PENDING-CHEQUE-59",
                type = "برگشت_خرید",
                customerId = pendingSupplierId,
                customerName = "تأمین‌کننده چک در انتظار برگشت خرید",
                dateShamsi = "1405/10/28",
                finalTotal = 100L,
                paidAmount = 30L,
                remainingBalance = 70L,
                paymentMethod = PaymentMethod.CHEQUE,
                status = "قطعی"
            ),
            emptyList(),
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
                finalTotal = 80L,
                paidAmount = 25L,
                remainingBalance = 55L,
                notes = "ویرایش برگشت خرید با جایگزینی چک"
            ),
            emptyList(),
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

        val clearedSupplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده چک وصول‌شده برگشت خرید", type = "تأمین‌کننده")
        )
        val clearedReturnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-CLEARED-CHEQUE-59",
                type = "برگشت_خرید",
                customerId = clearedSupplierId,
                customerName = "تأمین‌کننده چک وصول‌شده برگشت خرید",
                dateShamsi = "1405/10/28",
                finalTotal = 50L,
                paidAmount = 20L,
                remainingBalance = 30L,
                paymentMethod = PaymentMethod.CHEQUE,
                status = "قطعی"
            ),
            emptyList(),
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
            emptyList(),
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
        assertEquals(6, invoiceTransactions.size)
        assertEquals(2, invoiceTransactions.count { it.reversalOfTransactionId != null })
        editedPayments.forEach { payment ->
            val linkedTransaction = db.transactionDao()
                .getTransactionByInvoicePaymentIdDirect(payment.id)
            assertNotNull(linkedTransaction)
            assertEquals("SALES-MIXED-PAYMENTS-62", linkedTransaction!!.referenceInvoiceNumber)
            assertEquals(payment.amount, linkedTransaction.amount)
            assertEquals(payment.method, linkedTransaction.paymentMethod)
            assertNull(linkedTransaction.reversalOfTransactionId)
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
    fun test_product_validation_rejects_negative_prices_alert_threshold_and_negative_opening_stock(): Unit = runBlocking {
        // Negative stock is permitted only as a result of a sale invoice; a newly
        // created product must never start with an uncosted negative opening balance.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveProduct(
                    Product(
                        name = "کالای دارای موجودی اولیه نامعتبر",
                        currentStock = -2.5
                    )
                )
            }
        }

        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون اعتبارسنجی",
                purchasePrice = 0L,
                salePrice = 0L,
                currentStock = 0.0,
                minStockAlert = 0.0
            )
        )
        val saved = db.productDao().getProductByIdDirect(productId)!!
        val movementCount = db.stockDao().getAllMovementsDirect().count { it.productId == productId }
        val invalidProducts = listOf(
            saved.copy(purchasePrice = -1L),
            saved.copy(salePrice = -1L),
            saved.copy(minStockAlert = -1.0),
            saved.copy(minStockAlert = Double.NaN),
            saved.copy(minStockAlert = Double.POSITIVE_INFINITY)
        )
        invalidProducts.forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.saveProduct(invalid) }
            }
        }

        assertEquals(saved, db.productDao().getProductByIdDirect(productId))
        assertEquals(
            movementCount,
            db.stockDao().getAllMovementsDirect().count { it.productId == productId }
        )
    }

    @Test
    fun test_manual_stock_adjustment_enforces_direction_product_and_service_rules(): Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای عملیات دستی", currentStock = 4.0)
        )
        val serviceId = repository.saveProduct(
            Product(name = "خدمت بدون انبار", isService = true)
        )
        val initialMovementCount = db.stockDao().getAllMovementsDirect().size
        val initialAuditCount = db.auditLogDao().getAllDirect().size

        val invalidOperations = listOf(
            "ورود_دستی" to -1.0,
            "خروج_دستی" to 1.0,
            "ضایعات" to 1.0
        )
        invalidOperations.forEach { (type, delta) ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.recordManualStockAdjustment(
                        productId = productId,
                        quantityDelta = delta,
                        type = type,
                        reason = "جهت نامعتبر"
                    )
                }
            }
        }

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = Long.MAX_VALUE,
                    quantityDelta = 1.0,
                    type = "ورود_دستی",
                    reason = "کالای ناموجود"
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordManualStockAdjustment(
                    productId = serviceId,
                    quantityDelta = 1.0,
                    type = "ورود_دستی",
                    reason = "خدمت"
                )
            }
        }

        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(0.0, db.productDao().getProductByIdDirect(serviceId)!!.currentStock, 0.001)
        assertEquals(initialMovementCount, db.stockDao().getAllMovementsDirect().size)
        assertEquals(initialAuditCount, db.auditLogDao().getAllDirect().size)

        // Manual exits and waste cannot create an undocumented negative layer.
        listOf("خروج_دستی", "ضایعات").forEach { type ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.recordManualStockAdjustment(
                        productId = productId,
                        quantityDelta = -5.0,
                        type = type,
                        reason = "خروج بیش از موجودی"
                    )
                }
            }
        }
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(initialMovementCount, db.stockDao().getAllMovementsDirect().size)
        assertEquals(initialAuditCount, db.auditLogDao().getAllDirect().size)

        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = 2.0,
            type = "ورود_دستی",
            reason = "ورود معتبر"
        )
        repository.recordManualStockAdjustment(
            productId = productId,
            quantityDelta = -1.0,
            type = "ضایعات",
            reason = "ضایعات معتبر"
        )

        val updated = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(5.0, updated.currentStock, 0.001)
        val newMovements = db.stockDao().getAllMovementsDirect()
            .filter { it.productId == productId }
            .takeLast(2)
        assertEquals("ورود_دستی", newMovements[0].type)
        assertEquals(2.0, newMovements[0].quantity, 0.001)
        assertEquals("ضایعات", newMovements[1].type)
        assertEquals(-1.0, newMovements[1].quantity, 0.001)
    }

    @Test
    fun test_direct_customer_receipt_updates_customer_and_bank_once_with_authoritative_name(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری دریافت مستقیم", type = "مشتری", currentBalance = 800L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "صندوق دریافت مستقیم", type = "صندوق", currentBalance = 1_000L)
        )

        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 250L,
                customerId = customerId,
                customerName = "نام اشتباه ارسالی از رابط",
                bankAccountId = accountId,
                bankAccountName = "صندوق دریافت مستقیم",
                paymentMethod = PaymentMethod.CASH,
                description = "دریافت مستقیم بابت بدهی مشتری"
            )
        )

        assertEquals(550L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_250L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        val customerTransactions = repository.getTransactionsForCustomer(customerId).first()
        val receiptTransaction = customerTransactions.single { it.type == "دریافت_از_مشتری" }
        assertEquals("مشتری دریافت مستقیم", receiptTransaction.customerName)
        assertEquals(250L, receiptTransaction.amount)
        assertEquals(1, customerTransactions.count { it.type == "مانده_افتتاحیه_طرف_حساب" })
    }

    @Test
    fun test_direct_customer_receipt_rejects_missing_invalid_or_noncustomer_party_and_missing_account(): Unit = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری معتبر", type = "مشتری", currentBalance = 500L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده نامعتبر برای دریافت مشتری", type = "تأمین‌کننده", currentBalance = -700L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب دریافت", type = "بانک", currentBalance = 900L)
        )
        val transactionCountBefore = repository.allTransactions.first().size

        val invalidTransactions = listOf(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100L,
                bankAccountId = accountId
            ),
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100L,
                customerId = Long.MAX_VALUE,
                bankAccountId = accountId
            ),
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100L,
                customerId = supplierId,
                bankAccountId = accountId
            ),
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100L,
                customerId = customerId
            ),
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 100L,
                customerId = customerId,
                bankAccountId = accountId,
                paymentMethod = PaymentMethod.CHEQUE
            )
        )
        invalidTransactions.forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repository.recordTransaction(invalid) }
            }
        }

        assertEquals(500L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(-700L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(900L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        assertEquals(transactionCountBefore, repository.allTransactions.first().size)
    }

    @Test
    fun test_notes_allow_optional_customer_invoice_links_and_protect_linked_records(): Unit = runBlocking {
        val partyId = repository.saveCustomer(
            Customer(name = "طرف حساب فقط برای یادداشت", type = "مشتری")
        )
        val invoiceId = db.invoiceDao().insertInvoice(
            Invoice(
                invoiceNumber = "NOTE-LINK-DELETE-GUARD",
                type = "فروش",
                dateShamsi = "1405/09/05"
            )
        )
        val noteId = repository.saveNote(
            Note(
                title = "یادداشت پیوندخورده",
                content = "مراجعه و پیگیری",
                dateShamsi = "1405/09/05",
                customerId = partyId,
                invoiceId = invoiceId
            )
        )

        val saved = db.noteDao().getNoteByIdDirect(noteId)!!
        assertEquals(partyId, saved.customerId)
        assertEquals(invoiceId, saved.invoiceId)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.deleteCustomer(db.customerDao().getCustomerByIdDirect(partyId)!!)
            }
        }
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            runBlocking {
                db.invoiceDao().deleteInvoice(db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!)
            }
        }

        assertNotNull(db.customerDao().getCustomerByIdDirect(partyId))
        assertNotNull(db.invoiceDao().getInvoiceByIdDirect(invoiceId))
        assertNotNull(db.noteDao().getNoteByIdDirect(noteId))
    }

    @Test
    fun test_notes_reject_missing_customer_or_invoice_references_atomically(): Unit = runBlocking {
        val invalidCustomer = Note(
            title = "یادداشت با طرف حساب ناموجود",
            content = "",
            dateShamsi = "1405/09/05",
            customerId = Long.MAX_VALUE
        )
        val invalidInvoice = Note(
            title = "یادداشت با فاکتور ناموجود",
            content = "",
            dateShamsi = "1405/09/05",
            invoiceId = Long.MAX_VALUE
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveNote(invalidCustomer) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.saveNote(invalidInvoice) }
        }
        assertTrue(db.noteDao().getAllNotesDirect().isEmpty())

        val independentId = repository.saveNote(
            Note(title = "یادداشت مستقل", content = "", dateShamsi = "1405/09/05")
        )
        val independent = db.noteDao().getNoteByIdDirect(independentId)!!
        assertNull(independent.customerId)
        assertNull(independent.invoiceId)
    }

    @Test
    fun test_room_migration_13_to_14_adds_note_links_without_losing_existing_notes(): Unit {
        val dbName = "notes_migration_13_14.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE customers (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                        db.execSQL("CREATE TABLE invoices (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
                        db.execSQL(
                            """
                            CREATE TABLE notes (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                title TEXT NOT NULL,
                                content TEXT NOT NULL,
                                dateShamsi TEXT NOT NULL,
                                dueDateShamsi TEXT NOT NULL,
                                timestamp INTEGER NOT NULL,
                                isDone INTEGER NOT NULL,
                                priority TEXT NOT NULL,
                                isPinned INTEGER NOT NULL,
                                isPrivateReminder INTEGER NOT NULL DEFAULT 0
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO notes (id, title, content, dateShamsi, dueDateShamsi, timestamp, isDone, priority, isPinned, isPrivateReminder) VALUES (7, 'یادداشت قدیمی', 'متن حفظ‌شده', '1405/09/05', '', 1234, 0, 'مهم', 1, 1)"
                        )
                        db.execSQL("INSERT INTO customers (id) VALUES (10)")
                        db.execSQL("INSERT INTO invoices (id) VALUES (20)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqliteDb = helper.writableDatabase
        AppDatabase.MIGRATION_13_14.migrate(sqliteDb)

        val columnNames = mutableSetOf<String>()
        sqliteDb.query("PRAGMA table_info(notes)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) columnNames.add(cursor.getString(nameIndex))
        }
        assertTrue(columnNames.containsAll(listOf("customerId", "invoiceId", "isPrivateReminder")))

        sqliteDb.query("SELECT title, content, isPrivateReminder, customerId, invoiceId FROM notes WHERE id = 7").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("یادداشت قدیمی", cursor.getString(0))
            assertEquals("متن حفظ‌شده", cursor.getString(1))
            assertEquals(1, cursor.getInt(2))
            assertTrue(cursor.isNull(3))
            assertTrue(cursor.isNull(4))
        }

        sqliteDb.execSQL("PRAGMA foreign_keys = ON")
        sqliteDb.execSQL(
            "INSERT INTO notes (title, content, dateShamsi, dueDateShamsi, timestamp, isDone, priority, isPinned, isPrivateReminder, customerId, invoiceId) VALUES ('یادداشت جدید', '', '1405/09/05', '', 1235, 0, 'عادی', 0, 0, 10, 20)"
        )
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            sqliteDb.execSQL("DELETE FROM customers WHERE id = 10")
        }
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            sqliteDb.execSQL("DELETE FROM invoices WHERE id = 20")
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun test_general_business_settings_update_cannot_overwrite_security_state_or_credentials(): Unit = runBlocking {
        repository.updateBusinessProfileSettings(
            BusinessSettings(
                id = 1,
                businessName = "نام پیشین",
                lockTimeoutMinutes = 5
            )
        )
        repository.updateSecuritySettings(
            isPinLockEnabled = true,
            isBiometricEnabled = true,
            isSecuritySetupCompleted = true,
            pinCode = "legacy-pin",
            passwordHash = "PBKDF2-SHA256\$test-hash"
        )

        repository.updateBusinessProfileSettings(
            BusinessSettings(
                id = 1,
                businessName = "نام جدید",
                ownerName = "مدیریت جدید",
                phoneNumber = "02112345678",
                currency = "ریال",
                preventNegativeStock = false,
                isPinLockEnabled = false,
                pinCode = "",
                passwordHash = "",
                isBiometricEnabled = false,
                isSecuritySetupCompleted = false,
                lockTimeoutMinutes = 15,
                invoiceFooterNote = "پاورقی جدید"
            )
        )

        val saved = repository.getSettingsDirect()
        assertEquals("نام جدید", saved.businessName)
        assertEquals("مدیریت جدید", saved.ownerName)
        assertEquals("ریال", saved.currency)
        assertFalse(saved.preventNegativeStock)
        assertEquals(15, saved.lockTimeoutMinutes)
        assertEquals("پاورقی جدید", saved.invoiceFooterNote)

        assertTrue(saved.isPinLockEnabled)
        assertEquals("legacy-pin", saved.pinCode)
        assertEquals("PBKDF2-SHA256\$test-hash", saved.passwordHash)
        assertTrue(saved.isBiometricEnabled)
        assertTrue(saved.isSecuritySetupCompleted)
    }

    @Test
    fun test_login_lockout_attempts_persist_and_reset_after_success(): Unit {
        context.getSharedPreferences("mika_security_state", Context.MODE_PRIVATE)
            .edit().clear().commit()
        val now = System.currentTimeMillis()
        repeat(4) { attempt ->
            assertEquals(0L, SecurityHelper.recordFailedAttempt(context, nowMillis = now + attempt))
        }
        assertEquals(4, SecurityHelper.getFailedAttempts(context))
        assertEquals(30L, SecurityHelper.recordFailedAttempt(context, nowMillis = now + 4L))
        assertTrue(SecurityHelper.isLockedOut(context, nowMillis = now + 5L))
        assertEquals(
            29L,
            SecurityHelper.getRemainingLockoutSeconds(context, nowMillis = now + 1_004L)
        )

        // Expiration clears the persisted lockout counter.
        assertFalse(SecurityHelper.isLockedOut(context, nowMillis = now + 30_005L))
        assertEquals(0, SecurityHelper.getFailedAttempts(context))
        SecurityHelper.recordFailedAttempt(context, nowMillis = now + 31_000L)
        assertEquals(1, SecurityHelper.getFailedAttempts(context))
        SecurityHelper.recordSuccessfulAttempt(context)
        assertEquals(0, SecurityHelper.getFailedAttempts(context))
    }

    @Test
    fun test_app_background_lock_timeout_handles_immediate_and_configured_delays(): Unit {
        SecurityHelper.clearBackgroundState(context)
        val now = 1_000_000L

        SecurityHelper.recordAppBackgrounded(context, timeoutMinutes = 0, backgroundAtMillis = now)
        assertTrue(SecurityHelper.shouldLockAfterBackground(context, nowMillis = now))

        SecurityHelper.recordAppBackgrounded(context, timeoutMinutes = 5, backgroundAtMillis = now)
        assertFalse(
            SecurityHelper.shouldLockAfterBackground(
                context,
                nowMillis = now + 4L * 60_000L
            )
        )

        SecurityHelper.recordAppBackgrounded(context, timeoutMinutes = 5, backgroundAtMillis = now)
        assertTrue(
            SecurityHelper.shouldLockAfterBackground(
                context,
                nowMillis = now + 5L * 60_000L
            )
        )

        SecurityHelper.recordAppBackgrounded(context, timeoutMinutes = 15, backgroundAtMillis = now)
        assertFalse(
            SecurityHelper.shouldLockAfterBackground(
                context,
                nowMillis = now + 14L * 60_000L
            )
        )
        SecurityHelper.recordAppBackgrounded(context, timeoutMinutes = 15, backgroundAtMillis = now)
        assertTrue(
            SecurityHelper.shouldLockAfterBackground(
                context,
                nowMillis = now + 15L * 60_000L
            )
        )
        SecurityHelper.recordAppBackgrounded(context, timeoutMinutes = 15, backgroundAtMillis = now)
        assertTrue(SecurityHelper.shouldLockAfterBackground(context, nowMillis = now - 1L))
        SecurityHelper.clearBackgroundState(context)
    }

    @Test
    fun test_security_setting_update_preserves_latest_business_profile_values(): Unit = runBlocking {
        repository.updateBusinessProfileSettings(
            BusinessSettings(
                businessName = "پروفایل به‌روز",
                ownerName = "مدیریت جدید",
                phoneNumber = "02155555555",
                currency = "ریال",
                invoiceFooterNote = "شرایط جدید"
            )
        )

        repository.updateSecuritySettings(
            isPinLockEnabled = true,
            isSecuritySetupCompleted = true,
            passwordHash = "نسخه-هش-جدید",
            pinCode = ""
        )

        val saved = repository.getSettingsDirect()
        assertEquals("پروفایل به‌روز", saved.businessName)
        assertEquals("مدیریت جدید", saved.ownerName)
        assertEquals("02155555555", saved.phoneNumber)
        assertEquals("ریال", saved.currency)
        assertEquals("شرایط جدید", saved.invoiceFooterNote)
        assertTrue(saved.isPinLockEnabled)
        assertTrue(saved.isSecuritySetupCompleted)
        assertEquals("نسخه-هش-جدید", saved.passwordHash)
    }

    @Test
    fun test_invoice_presentation_titles_party_roles_and_outstanding_directions(): Unit {
        assertEquals(
            "فاکتور فروش کالا و خدمات",
            InvoicePresentation.documentTitle(
                InvoiceWithItems(Invoice(invoiceNumber = "SALE-PRESENTATION", type = "فروش"), emptyList())
            )
        )
        assertEquals(
            "فاکتور خرید کالا و خدمات",
            InvoicePresentation.documentTitle(
                InvoiceWithItems(Invoice(invoiceNumber = "PURCHASE-PRESENTATION", type = "خرید"), emptyList())
            )
        )
        assertEquals(
            "فاکتور برگشت از فروش",
            InvoicePresentation.documentTitle(
                InvoiceWithItems(Invoice(invoiceNumber = "RETURN-SALE-PRESENTATION", type = "برگشت_فروش"), emptyList())
            )
        )
        assertEquals(
            "فاکتور برگشت از خرید",
            InvoicePresentation.documentTitle(
                InvoiceWithItems(Invoice(invoiceNumber = "RETURN-PURCHASE-PRESENTATION", type = "برگشت_خرید"), emptyList())
            )
        )

        assertEquals("خریدار", InvoicePresentation.partyLabel("فروش"))
        assertEquals("فروشنده", InvoicePresentation.partyLabel("خرید"))
        assertEquals("مشتری / برگشت‌دهنده", InvoicePresentation.partyLabel("برگشت_فروش"))
        assertEquals("تأمین‌کننده", InvoicePresentation.partyLabel("برگشت_خرید"))

        assertEquals("مانده دریافت از مشتری", InvoicePresentation.outstandingLabel("فروش", 100L))
        assertEquals("مانده پرداخت به تأمین‌کننده", InvoicePresentation.outstandingLabel("خرید", 100L))
        assertEquals("مانده پرداخت به مشتری", InvoicePresentation.outstandingLabel("برگشت_فروش", 100L))
        assertEquals("مانده دریافت از تأمین‌کننده", InvoicePresentation.outstandingLabel("برگشت_خرید", 100L))

        assertEquals("بستانکاری مشتری", InvoicePresentation.outstandingLabel("فروش", -100L))
        assertEquals("بستانکاری ما نزد تأمین‌کننده", InvoicePresentation.outstandingLabel("خرید", -100L))
        assertEquals("مانده دریافت از مشتری", InvoicePresentation.outstandingLabel("برگشت_فروش", -100L))
        assertEquals("مانده پرداخت به تأمین‌کننده", InvoicePresentation.outstandingLabel("برگشت_خرید", -100L))
        assertEquals("", InvoicePresentation.outstandingLabel("فروش", 0L))
    }

    @Test
    fun test_receipt_only_sale_is_presented_as_customer_receipt_not_paid_invoice(): Unit {
        val receipt = InvoiceWithItems(
            invoice = Invoice(
                invoiceNumber = "RECEIPT-ONLY-PRESENTATION",
                type = "فروش",
                finalTotal = 0L,
                paidAmount = 1_250L,
                remainingBalance = 0L
            ),
            items = emptyList(),
            payments = listOf(
                InvoicePayment(
                    method = PaymentMethod.CASH,
                    amount = 1_250L
                )
            )
        )

        assertTrue(InvoicePresentation.isReceiptOnlySale(receipt))
        assertEquals("رسید دریافت وجه از مشتری", InvoicePresentation.documentTitle(receipt))
        assertEquals(1_250L, InvoicePresentation.amountForWords(receipt))
        assertTrue(InvoicePresentation.receiptOnlyDescription(receipt)!!.contains("قلم فروش ندارد"))

        val ordinarySale = receipt.copy(
            invoice = receipt.invoice.copy(finalTotal = 1_250L),
            items = listOf(InvoiceItem(productId = 1L, productName = "کالای آزمایشی", quantity = 1.0))
        )
        assertFalse(InvoicePresentation.isReceiptOnlySale(ordinarySale))
        assertEquals(1_250L, InvoicePresentation.amountForWords(ordinarySale))
    }

    @Test
    fun test_date_filter_seven_recent_days_uses_rolling_window_and_clear_label(): Unit {
        val now = System.currentTimeMillis()
        val sevenDays = 7L * 24L * 60L * 60L * 1000L

        assertEquals("۷ روز اخیر", DateFilter.THIS_WEEK.title)
        assertTrue(DateFilter.THIS_WEEK.includes(now, now))
        assertTrue(DateFilter.THIS_WEEK.includes(now - sevenDays, now))
        assertFalse(DateFilter.THIS_WEEK.includes(now - sevenDays - 1L, now))
        assertFalse(DateFilter.THIS_WEEK.includes(now + 1L, now))
        assertTrue(DateFilter.ALL.includes(now - 100L * sevenDays, now))
        assertTrue(DateFilter.TODAY.includes(now, now))
    }

    @Test
    fun test_inventory_valuation_separates_positive_assets_from_negative_stock_shortfall(): Unit {
        val valuation = calculateInventoryValuation(
            listOf(
                Product(name = "کالای موجود", purchasePrice = 100L, currentStock = 10.0),
                Product(name = "کسری اول", purchasePrice = 100L, currentStock = -3.0),
                Product(name = "کسری دوم", purchasePrice = 50L, currentStock = -2.0),
                Product(name = "موجودی صفر", purchasePrice = 500L, currentStock = 0.0),
                Product(name = "خدمت", purchasePrice = 100L, currentStock = -20.0, isService = true)
            )
        )

        assertEquals(1_000L, valuation.positiveStockValue)
        assertEquals(400L, valuation.shortfallCost)
        assertEquals(2, valuation.negativeStockProductCount)
    }


    @Test
    fun test_inventory_shortfall_uses_each_open_fifo_layer_cost_when_quantities_reconcile(): Unit {
        val product = Product(
            id = 700L,
            name = "کالای دارای چند بهای موقت",
            purchasePrice = 80L,
            currentStock = -2.0
        )
        val layers = listOf(
            NegativeStockShortageLayerEntity(
                id = 1L,
                productId = product.id,
                sourceInvoiceId = 101L,
                sourceInvoiceItemId = 1001L,
                createdAt = 1_000L,
                originalQuantity = "2",
                returnedQuantity = "1",
                openQuantity = "1",
                provisionalUnitCost = 60L
            ),
            NegativeStockShortageLayerEntity(
                id = 2L,
                productId = product.id,
                sourceInvoiceId = 102L,
                sourceInvoiceItemId = 1002L,
                createdAt = 2_000L,
                originalQuantity = "1",
                returnedQuantity = "0",
                openQuantity = "1",
                provisionalUnitCost = 80L
            )
        )

        val exact = calculateInventoryValuation(listOf(product), layers)
        assertEquals(140L, exact.shortfallCost)
        assertEquals(1, exact.negativeStockProductCount)
        assertEquals(0, exact.unreconciledShortageProductCount)
        val productDetail = calculateProductShortfallValuation(product, layers)
        assertEquals(140L, productDetail.amount.value)
        assertTrue(productDetail.hasMatchingFifoLayers)

        val mismatchedProduct = product.copy(currentStock = -3.0)
        val mismatchedDetail = calculateProductShortfallValuation(mismatchedProduct, layers)
        assertEquals(240L, mismatchedDetail.amount.value)
        assertFalse(mismatchedDetail.hasMatchingFifoLayers)

        val mismatched = calculateInventoryValuation(
            listOf(product.copy(currentStock = -3.0)),
            layers
        )
        assertEquals(240L, mismatched.shortfallCost)
        assertEquals(1, mismatched.unreconciledShortageProductCount)

        val legacyWithoutLayers = calculateInventoryValuation(listOf(product))
        assertEquals(160L, legacyWithoutLayers.shortfallCost)
        assertEquals(1, legacyWithoutLayers.unreconciledShortageProductCount)

        // A partial return reduces both physical shortage and the source layer.
        // The outstanding cost stays attached to each layer's original snapshot.
        val afterPartialReturn = calculateInventoryValuation(
            listOf(product.copy(currentStock = -1.5)),
            listOf(layers[0].copy(openQuantity = "0.5"), layers[1])
        )
        assertEquals(110L, afterPartialReturn.shortfallCost)
        assertEquals(0, afterPartialReturn.unreconciledShortageProductCount)

        // An open costing layer with no negative physical balance is a mismatch too.
        val orphanedLayer = calculateInventoryValuation(
            listOf(product.copy(currentStock = 0.0)),
            layers
        )
        assertEquals(0L, orphanedLayer.shortfallCost)
        assertEquals(1, orphanedLayer.unreconciledShortageProductCount)

        val malformedOrphanedLayer = calculateInventoryValuation(
            listOf(product.copy(currentStock = 0.0)),
            listOf(layers[0].copy(openQuantity = "-1"))
        )
        assertEquals(1, malformedOrphanedLayer.unreconciledShortageProductCount)
    }

    @Test
    fun test_party_balance_totals_include_all_party_types_without_mislabeling_by_sign(): Unit {
        val totals = calculatePartyBalanceTotals(
            listOf(
                Customer(name = "مشتری بدهکار", type = "مشتری", currentBalance = 500L),
                Customer(name = "مشتری بستانکار", type = "مشتری", currentBalance = -150L),
                Customer(name = "تأمین‌کننده طلبکار", type = "تأمین‌کننده", currentBalance = 300L),
                Customer(name = "تأمین‌کننده بستانکار", type = "تأمین‌کننده", currentBalance = -700L),
                Customer(name = "طرف حساب دوگانه مثبت", type = "هر دو", currentBalance = 100L),
                Customer(name = "طرف حساب دوگانه منفی", type = "هر دو", currentBalance = -50L)
            )
        )

        assertEquals(900L, totals.receivables)
        assertEquals(900L, totals.payables)

        val minimumBalance = calculatePartyBalanceTotals(
            listOf(Customer(name = "مانده حداقل", currentBalance = Long.MIN_VALUE))
        )
        assertEquals(Long.MAX_VALUE, minimumBalance.payables)
    }


    @Test
    fun test_new_receipt_only_sale_cannot_use_existing_invoice_edit_exception() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "صندوق کنترل سند دریافت جدید", type = "صندوق", currentBalance = 25_000L)
        )
        val beforeBalance = repository.getAccountByIdDirect(bankId)!!.currentBalance
        val beforeTransactions = db.transactionDao().getAllTransactionsDirect().size
        val invoiceNumber = "NEW-RECEIPT-ONLY-MUST-FAIL-01"

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = invoiceNumber,
                        type = "فروش",
                        finalTotal = 0L,
                        paidAmount = 10_000L,
                        remainingBalance = 0L,
                        paymentMethod = PaymentMethod.CASH,
                        bankAccountId = bankId,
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
            }
        }

        assertNull(db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber))
        assertTrue(db.invoiceDao().getAllInvoicePaymentsDirect().isEmpty())
        assertEquals(beforeTransactions, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(beforeBalance, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }

    @Test
    fun test_invoice_save_and_incremental_payment_reject_foreign_persisted_row_ids_atomically() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای محافظ شناسه ردیف", salePrice = 50_000L, currentStock = 2.0)
        )
        val sourceDraftId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SOURCE-DRAFT-ROW-IDENTITY-01",
                type = "فروش",
                subtotal = 50_000L,
                finalTotal = 50_000L,
                status = "پیش‌نویس"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای محافظ شناسه ردیف",
                    quantity = 1.0,
                    unitPrice = 50_000L,
                    totalPrice = 50_000L
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceDraftId)!!.items.single()

        val bankId = repository.saveAccount(
            BankAccount(title = "حساب محافظ شناسه پرداخت", currentBalance = 500_000L)
        )
        val sourcePaidInvoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SOURCE-INVOICE-PAYMENT-IDENTITY-01",
                type = "فروش",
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
        val sourcePayment = repository.getPaymentsForInvoiceDirect(sourcePaidInvoiceId).single()
        val sourceLedger = db.transactionDao().getTransactionsForInvoiceDirect(
            "SOURCE-INVOICE-PAYMENT-IDENTITY-01"
        )
        val accountBalanceBefore = repository.getAccountByIdDirect(bankId)!!.currentBalance
        val invoiceCountBefore = db.invoiceDao().getAllInvoicesDirect().size

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FOREIGN-ITEM-ID-MUST-FAIL-01",
                        type = "فروش",
                        subtotal = 50_000L,
                        finalTotal = 50_000L,
                        status = "پیش‌نویس"
                    ),
                    listOf(sourceItem)
                )
            }
        }
        assertEquals(sourceItem, repository.getInvoiceWithItemsDirect(sourceDraftId)!!.items.single())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "FOREIGN-PAYMENT-ID-MUST-FAIL-01",
                        type = "فروش",
                        finalTotal = 100_000L,
                        paidAmount = 40_000L,
                        remainingBalance = 60_000L,
                        status = "قطعی"
                    ),
                    emptyList(),
                    listOf(sourcePayment)
                )
            }
        }
        assertEquals(sourcePayment, repository.getPaymentsForInvoiceDirect(sourcePaidInvoiceId).single())

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.addPaymentToInvoice(
                    sourcePaidInvoiceId,
                    sourcePayment.copy(amount = 10_000L)
                )
            }
        }
        assertEquals(sourcePayment, repository.getPaymentsForInvoiceDirect(sourcePaidInvoiceId).single())
        assertEquals(
            sourceLedger,
            db.transactionDao().getTransactionsForInvoiceDirect("SOURCE-INVOICE-PAYMENT-IDENTITY-01")
        )
        assertEquals(accountBalanceBefore, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(invoiceCountBefore, db.invoiceDao().getAllInvoicesDirect().size)
    }

    @Test
    fun test_invoice_repository_rejects_customer_supplier_role_mismatch_before_insert() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده برای کنترل نوع سند", type = "تأمین‌کننده")
        )
        val invoiceNumber = "SALE-WITH-SUPPLIER-ID-MUST-FAIL-01"
        val beforeCount = db.invoiceDao().getAllInvoicesDirect().size

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = invoiceNumber,
                        type = "فروش",
                        customerId = supplierId,
                        status = "پیش‌نویس"
                    ),
                    emptyList()
                )
            }
        }

        assertNull(db.invoiceDao().getInvoiceByNumberDirect(invoiceNumber))
        assertEquals(beforeCount, db.invoiceDao().getAllInvoicesDirect().size)
    }


    @Test
    fun test_standalone_transaction_rejects_reused_identity_and_foreign_invoice_payment_link() = runBlocking {
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب آزمون شناسه تراکنش", currentBalance = 100_000L)
        )
        repository.recordTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = 5_000L,
                bankAccountId = bankId,
                paymentMethod = PaymentMethod.CASH,
                category = "هزینه آزمایشی",
                description = "تراکنش مستقل اولیه"
            )
        )
        val original = db.transactionDao().getAllTransactionsDirect()
            .single { it.description == "تراکنش مستقل اولیه" }
        assertTrue(original.id > 0L)
        val accountBefore = repository.getAccountByIdDirect(bankId)!!.currentBalance
        val transactionCount = db.transactionDao().getAllTransactionsDirect().size

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(original.copy(amount = 2_500L))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.recordTransaction(
                    FinancialTransaction(
                        type = "هزینه",
                        amount = 2_500L,
                        bankAccountId = bankId,
                        paymentMethod = PaymentMethod.CASH,
                        invoicePaymentId = 987_654_321L
                    )
                )
            }
        }

        assertEquals(transactionCount, db.transactionDao().getAllTransactionsDirect().size)
        assertEquals(
            original,
            db.transactionDao().getAllTransactionsDirect().single { it.id == original.id }
        )
        assertEquals(accountBefore, repository.getAccountByIdDirect(bankId)!!.currentBalance)
    }


    @Test
    fun test_deleting_invoice_payment_fails_atomically_when_multiple_ledger_rows_share_its_id() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری گردش تکراری", type = "مشتری")
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب گردش تکراری", currentBalance = 300_000L)
        )
        val invoiceNumber = "DUPLICATE-PAYMENT-LEDGER-FAIL-CLOSED-01"
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                customerId = customerId,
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
        val payment = repository.getPaymentsForInvoiceDirect(invoiceId).single()
        val originalLedger = db.transactionDao().getTransactionsByInvoicePaymentIdDirect(payment.id).single()
        db.transactionDao().insertTransaction(originalLedger.copy(id = 0L, description = "ردیف تکراری آزمایشی"))

        val ledgerBefore = db.transactionDao().getTransactionsByInvoicePaymentIdDirect(payment.id)
        val customerBefore = db.customerDao().getCustomerByIdDirect(customerId)!!
        val accountBefore = repository.getAccountByIdDirect(bankId)!!

        assertEquals(2, ledgerBefore.size)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.deleteInvoicePayment(payment) }
        }

        assertEquals(payment, repository.getPaymentsForInvoiceDirect(invoiceId).single())
        assertEquals(ledgerBefore, db.transactionDao().getTransactionsByInvoicePaymentIdDirect(payment.id))
        assertEquals(customerBefore, db.customerDao().getCustomerByIdDirect(customerId))
        assertEquals(accountBefore, repository.getAccountByIdDirect(bankId))
    }


    @Test
    fun test_restore_fails_closed_for_new_transaction_linked_to_existing_party_or_account() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری موجود برای کنترل Restore", type = "مشتری", currentBalance = 75_000L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب موجود برای کنترل Restore", type = "بانک", currentBalance = 250_000L)
        )
        val customerBefore = db.customerDao().getCustomerByIdDirect(customerId)!!
        val accountBefore = repository.getAccountByIdDirect(accountId)!!
        val transactionCountBefore = db.transactionDao().getAllTransactionsDirect().size

        val backupWithNewLinkedTransaction = JSONObject()
            .put(
                "transactions",
                JSONArray().put(
                    JSONObject()
                        .put("id", 99001L)
                        .put("type", "دریافت_از_مشتری")
                        .put("amount", 10_000L)
                        .put("customerId", customerId)
                        .put("customerName", customerBefore.name)
                        .put("bankAccountId", accountId)
                        .put("bankAccountName", accountBefore.title)
                        .put("paymentMethod", PaymentMethod.CASH)
                        .put("description", "تراکنش جدید از دستگاه دیگر")
                )
            )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                backupWithNewLinkedTransaction.toString(),
                repository
            )
        )
        assertEquals(customerBefore, db.customerDao().getCustomerByIdDirect(customerId))
        assertEquals(accountBefore, repository.getAccountByIdDirect(accountId))
        assertEquals(transactionCountBefore, db.transactionDao().getAllTransactionsDirect().size)
        assertFalse(
            db.transactionDao().getAllTransactionsDirect().any { it.id == 99001L }
        )
    }

    @Test
    fun test_restore_fails_closed_for_new_stock_movement_on_existing_product() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای موجود برای کنترل Restore", currentStock = 12.0, purchasePrice = 400L)
        )
        val productBefore = db.productDao().getProductByIdDirect(productId)!!
        val movementsBefore = db.stockDao().getAllMovementsDirect()

        val backupWithNewMovement = JSONObject()
            .put(
                "stock_movements",
                JSONArray().put(
                    JSONObject()
                        .put("id", 99011L)
                        .put("productId", productId)
                        .put("productName", productBefore.name)
                        .put("type", "ورود_خرید")
                        .put("quantity", 5.0)
                        .put("previousStock", 12.0)
                        .put("newStock", 17.0)
                        .put("unitPrice", 450L)
                        .put("previousPurchaseUnitCost", 400L)
                        .put("newPurchaseUnitCost", 415L)
                        .put("referenceInvoiceNumber", "REMOTE-NEW-STOCK-EVENT-99011")
                )
            )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                backupWithNewMovement.toString(),
                repository
            )
        )
        assertEquals(productBefore, db.productDao().getProductByIdDirect(productId))
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect())
        assertFalse(
            db.stockDao().getAllMovementsDirect().any { it.id == 99011L }
        )
    }

    @Test
    fun test_restore_fails_closed_for_new_finalized_invoice_linked_to_existing_customer() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "طرف حساب موجود برای فاکتور Restore", type = "مشتری", currentBalance = 125_000L)
        )
        val customerBefore = db.customerDao().getCustomerByIdDirect(customerId)!!
        val invoiceCountBefore = db.invoiceDao().getAllInvoicesDirect().size

        val backupWithNewInvoice = JSONObject()
            .put(
                "invoices",
                JSONArray().put(
                    JSONObject()
                        .put("id", 99021L)
                        .put("invoiceNumber", "REMOTE-NEW-INVOICE-99021")
                        .put("type", "فروش")
                        .put("customerId", customerId)
                        .put("customerName", customerBefore.name)
                        .put("dateShamsi", "1405/09/09")
                        .put("subtotal", 200_000L)
                        .put("finalTotal", 200_000L)
                        .put("paidAmount", 0L)
                        .put("remainingBalance", 200_000L)
                        .put("status", "قطعی")
                )
            )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                backupWithNewInvoice.toString(),
                repository
            )
        )
        assertNull(db.invoiceDao().getInvoiceByIdDirect(99021L))
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("REMOTE-NEW-INVOICE-99021"))
        assertEquals(invoiceCountBefore, db.invoiceDao().getAllInvoicesDirect().size)
        assertEquals(customerBefore, db.customerDao().getCustomerByIdDirect(customerId))
    }


    @Test
    fun test_restore_rejects_cheque_lifecycle_changes_and_duplicate_number_on_existing_device() = runBlocking {
        val existingChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "RESTORE-CHEQUE-IDENTITY-99031",
                amount = 80_000L,
                bankName = "بانک آزمایشی چک",
                drawerName = "صادرکننده آزمون",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE,
                status = ChequeStatus.PENDING
            )
        )
        val chequeBefore = db.chequeDao().getChequeByIdDirect(existingChequeId)!!
        val chequeCountBefore = db.chequeDao().getAllChequesDirect().size

        val changedLifecycleBackup = JSONObject()
            .put(
                "cheques",
                JSONArray().put(
                    JSONObject()
                        .put("id", existingChequeId)
                        .put("chequeNumber", chequeBefore.chequeNumber)
                        .put("amount", chequeBefore.amount)
                        .put("bankName", chequeBefore.bankName)
                        .put("type", chequeBefore.type)
                        .put("status", ChequeStatus.CLEARED)
                        .put("dueDateShamsi", chequeBefore.dueDateShamsi)
                        .put("clearedDateShamsi", "1405/10/20")
                )
            )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                changedLifecycleBackup.toString(),
                repository
            )
        )
        assertEquals(chequeBefore, db.chequeDao().getChequeByIdDirect(existingChequeId))
        assertEquals(chequeCountBefore, db.chequeDao().getAllChequesDirect().size)

        val duplicateNumberBackup = JSONObject()
            .put(
                "cheques",
                JSONArray().put(
                    JSONObject()
                        .put("id", 99032L)
                        .put("chequeNumber", chequeBefore.chequeNumber)
                        .put("amount", chequeBefore.amount)
                        .put("bankName", chequeBefore.bankName)
                        .put("type", chequeBefore.type)
                        .put("status", ChequeStatus.PENDING)
                        .put("dueDateShamsi", chequeBefore.dueDateShamsi)
                )
            )

        assertFalse(
            BackupHelper.restoreBackupFromJson(
                duplicateNumberBackup.toString(),
                repository
            )
        )
        assertEquals(chequeBefore, db.chequeDao().getChequeByIdDirect(existingChequeId))
        assertEquals(chequeCountBefore, db.chequeDao().getAllChequesDirect().size)
        assertNull(db.chequeDao().getChequeByIdDirect(99032L))
    }


    @Test
    fun test_pending_cheque_bounce_refund_and_void_reverse_party_balance_and_keep_nonposting_history() = runBlocking {
        val cases = listOf(
            ChequeStatus.BOUNCED to "برگشت_چک_وصول_نشده",
            ChequeStatus.REFUNDED to "استرداد_چک_وصول_نشده",
            ChequeStatus.VOIDED to "ابطال_چک_وصول_نشده"
        )
        val invoiceIds = mutableListOf<Long>()
        val chequeIds = mutableListOf<Long>()
        val customerIds = mutableListOf<Long>()

        cases.forEachIndexed { index, (nextStatus, _) ->
            val customerId = repository.saveCustomer(
                Customer(name = "مشتری چک در انتظار $index", type = "مشتری")
            )
            customerIds.add(customerId)
            val invoiceNumber = "PENDING-CHEQUE-LIFECYCLE-$index"
            val invoiceId = repository.saveInvoiceWithItems(
                Invoice(
                    invoiceNumber = invoiceNumber,
                    type = "فروش",
                    customerId = customerId,
                    customerName = "مشتری چک در انتظار $index",
                    dateShamsi = "1405/09/20",
                    subtotal = 100_000L,
                    finalTotal = 100_000L,
                    paidAmount = 40_000L,
                    remainingBalance = 60_000L,
                    status = "قطعی"
                ),
                emptyList(),
                listOf(
                    InvoicePayment(
                        method = PaymentMethod.CHEQUE,
                        amount = 40_000L,
                        trackingNumber = "PENDING-CHEQUE-$index",
                        notes = "سررسید: 1405/10/20"
                    )
                )
            )
            invoiceIds.add(invoiceId)
            val cheque = db.chequeDao().getChequesForInvoiceDirect(invoiceNumber).single()
            chequeIds.add(cheque.id)
            assertEquals(60_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
            assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isNotEmpty())
            repository.updateChequeStatusWithFinancialEffect(
                chequeId = cheque.id,
                newStatus = nextStatus,
                reasonOrNotes = "آزمون رویداد غیرنقدی"
            )
        }

        cases.forEachIndexed { index, (nextStatus, expectedEventType) ->
            val invoiceId = invoiceIds[index]
            val invoice = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
            val cheque = db.chequeDao().getChequeByIdDirect(chequeIds[index])!!
            val customer = db.customerDao().getCustomerByIdDirect(customerIds[index])!!
            assertEquals(nextStatus, cheque.status)
            assertTrue(repository.getPaymentsForInvoiceDirect(invoiceId).isEmpty())
            assertEquals(100_000L, customer.currentBalance)
            assertEquals(0L, invoice.paidAmount)
            assertEquals(100_000L, invoice.remainingBalance)

            val events = db.transactionDao().getTransactionsForInvoiceDirect(invoice.invoiceNumber)
            assertEquals(1, events.size)
            val event = events.single()
            assertEquals(expectedEventType, event.type)
            assertEquals(PaymentMethod.CHEQUE, event.paymentMethod)
            assertEquals(cheque.chequeNumber, event.trackingNumber)
            assertEquals(invoice.invoiceNumber, event.referenceInvoiceNumber)
            assertNull(event.bankAccountId)
            assertTrue(
                BusinessRepository.filterInvoiceChequeHistoryTransactions(events)
                    .any { it.id == event.id }
            )
        }

        val allInvoices = db.invoiceDao().getAllInvoicesDirect()
        val allTransactions = db.transactionDao().getAllTransactionsDirect()
        val allCustomers = db.customerDao().getAllCustomersDirect()
        val metrics = calculateDashboardFinancialMetrics(
            invoices = allInvoices,
            invoiceItems = db.invoiceDao().getAllInvoiceItemsDirect(),
            products = db.productDao().getAllProductsDirect(),
            transactions = allTransactions,
            accounts = db.accountAndSettingsDao().getAllAccountsDirect(),
            customers = allCustomers,
            cheques = db.chequeDao().getAllChequesDirect()
        )
        assertEquals(0L, metrics.totalExpenses)
        assertEquals(0L, metrics.totalOtherIncome)
    }


    @Test
    fun test_manual_receivable_cheque_endorsement_is_a_nonposting_audited_history_event() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری واگذاری فیزیکی چک", type = "مشتری")
        )
        val invoiceNumber = "PHYSICAL-CHEQUE-TRANSFER-HISTORY-01"
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = invoiceNumber,
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری واگذاری فیزیکی چک",
                dateShamsi = "1405/09/20",
                subtotal = 100_000L,
                finalTotal = 100_000L,
                paidAmount = 40_000L,
                remainingBalance = 60_000L,
                status = "قطعی"
            ),
            emptyList(),
            listOf(
                InvoicePayment(
                    method = PaymentMethod.CHEQUE,
                    amount = 40_000L,
                    trackingNumber = "PHYSICAL-TRANSFER-001",
                    notes = "سررسید: 1405/10/20"
                )
            )
        )
        val cheque = db.chequeDao().getChequesForInvoiceDirect(invoiceNumber).single()
        val customerBefore = db.customerDao().getCustomerByIdDirect(customerId)!!
        val invoiceBefore = db.invoiceDao().getInvoiceByIdDirect(invoiceId)!!
        val transactionCountBefore = db.transactionDao().getAllTransactionsDirect().size

        repository.transferReceivableCheque(
            chequeId = cheque.id,
            recipientName = "تأمین‌کننده خارج از فاکتور",
            transferDateShamsi = "1405/09/21",
            notes = "ثبت واگذاری فیزیکی برای پیگیری"
        )

        val transferred = db.chequeDao().getChequeByIdDirect(cheque.id)!!
        assertEquals(ChequeStatus.TRANSFERRED, transferred.status)
        assertEquals("تأمین‌کننده خارج از فاکتور", transferred.transferredToName)
        assertEquals(customerBefore, db.customerDao().getCustomerByIdDirect(customerId))
        assertEquals(invoiceBefore, db.invoiceDao().getInvoiceByIdDirect(invoiceId))
        assertEquals(
            1,
            db.transactionDao().getAllTransactionsDirect().size - transactionCountBefore
        )

        val event = db.transactionDao().getTransactionsForInvoiceDirect(invoiceNumber).single()
        assertEquals("واگذاری_چک_دریافتی", event.type)
        assertEquals(PaymentMethod.RECEIVED_CHEQUE, event.paymentMethod)
        assertEquals(cheque.chequeNumber, event.trackingNumber)
        assertEquals(customerId, event.customerId)
        assertNull(event.bankAccountId)
        assertTrue(event.description.contains("مانده تأمین‌کننده"))
        assertTrue(
            BusinessRepository.filterInvoiceChequeHistoryTransactions(listOf(event))
                .any { it.id == event.id }
        )

        val metrics = calculateDashboardFinancialMetrics(
            invoices = db.invoiceDao().getAllInvoicesDirect(),
            invoiceItems = db.invoiceDao().getAllInvoiceItemsDirect(),
            products = db.productDao().getAllProductsDirect(),
            transactions = db.transactionDao().getAllTransactionsDirect(),
            accounts = db.accountAndSettingsDao().getAllAccountsDirect(),
            customers = db.customerDao().getAllCustomersDirect(),
            cheques = db.chequeDao().getAllChequesDirect()
        )
        assertEquals(0L, metrics.totalExpenses)
        assertEquals(0L, metrics.totalOtherIncome)
    }


    @Test
    fun test_generic_account_deposits_and_withdrawals_do_not_change_profit_by_default() = runBlocking {
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب آزمون ماهیت واریز و برداشت", type = "بانک", currentBalance = 0L)
        )

        repository.recordAccountDeposit(
            bankAccountId = accountId,
            amount = 30_000L,
            category = "آورده مالک",
            description = "واریز آزمایشی غیرعملیاتی"
        )
        repository.recordAccountWithdrawal(
            bankAccountId = accountId,
            amount = 15_000L,
            category = "برداشت مالک",
            description = "برداشت آزمایشی غیرعملیاتی"
        )

        val transactions = db.transactionDao().getAllTransactionsDirect()
        assertEquals(2, transactions.size)
        assertTrue(transactions.any { it.type == "واریز_غیرعملیاتی" })
        assertTrue(transactions.any { it.type == "برداشت_غیرعملیاتی" })
        assertEquals(15_000L, repository.getAccountByIdDirect(accountId)!!.currentBalance)

        val metrics = calculateDashboardFinancialMetrics(
            invoices = db.invoiceDao().getAllInvoicesDirect(),
            invoiceItems = db.invoiceDao().getAllInvoiceItemsDirect(),
            products = db.productDao().getAllProductsDirect(),
            transactions = transactions,
            accounts = db.accountAndSettingsDao().getAllAccountsDirect(),
            customers = db.customerDao().getAllCustomersDirect(),
            cheques = db.chequeDao().getAllChequesDirect()
        )
        assertEquals(0L, metrics.totalExpenses)
        assertEquals(0L, metrics.totalOtherIncome)
        assertEquals(0L, metrics.netProfit)
    }


    @Test
    fun test_opening_balances_create_nonposting_history_without_double_adjusting_snapshots() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری مانده افتتاحیه", type = "مشتری", currentBalance = 350_000L)
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده مانده افتتاحیه", type = "تأمین‌کننده", currentBalance = -200_000L)
        )
        val bankId = repository.saveAccount(
            BankAccount(title = "حساب مثبت افتتاحیه", type = "بانک", currentBalance = 1_000_000L)
        )
        val cashId = repository.saveAccount(
            BankAccount(title = "صندوق منفی افتتاحیه", type = "صندوق", currentBalance = -50_000L)
        )

        assertEquals(350_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(-200_000L, db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance)
        assertEquals(1_000_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(-50_000L, repository.getAccountByIdDirect(cashId)!!.currentBalance)

        val customerOpening = repository.getTransactionsForCustomer(customerId).first()
            .single { it.type == "مانده_افتتاحیه_طرف_حساب" }
        val supplierOpening = repository.getTransactionsForCustomer(supplierId).first()
            .single { it.type == "مانده_افتتاحیه_طرف_حساب" }
        assertEquals(350_000L, customerOpening.amount)
        assertTrue(customerOpening.description.contains("بدهکار به ما"))
        assertEquals(200_000L, supplierOpening.amount)
        assertTrue(supplierOpening.description.contains("بستانکار از ما"))

        val bankOpening = repository.getTransactionsForAccountDirect(bankId)
            .single { it.type == "مانده_افتتاحیه_حساب" }
        val cashOpening = repository.getTransactionsForAccountDirect(cashId)
            .single { it.type == "مانده_افتتاحیه_حساب" }
        assertEquals(1_000_000L, bankOpening.amount)
        assertTrue(bankOpening.description.contains("مثبت"))
        assertEquals(50_000L, cashOpening.amount)
        assertTrue(cashOpening.description.contains("منفی"))

        val staleCustomer = db.customerDao().getCustomerByIdDirect(customerId)!!
        val staleAccount = repository.getAccountByIdDirect(bankId)!!
        repository.recordTransaction(
            FinancialTransaction(
                type = "دریافت_از_مشتری",
                amount = 25_000L,
                customerId = customerId,
                bankAccountId = bankId,
                paymentMethod = PaymentMethod.CASH,
                description = "دریافت پس از مانده افتتاحیه"
            )
        )
        repository.saveCustomer(staleCustomer.copy(name = "مشتری پس از ویرایش"))
        repository.saveAccount(staleAccount.copy(title = "حساب پس از ویرایش"))

        assertEquals(325_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(1_025_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(
            1,
            repository.getTransactionsForCustomer(customerId).first()
                .count { it.type == "مانده_افتتاحیه_طرف_حساب" }
        )
        assertEquals(
            1,
            repository.getTransactionsForAccountDirect(bankId)
                .count { it.type == "مانده_افتتاحیه_حساب" }
        )

        val transactions = db.transactionDao().getAllTransactionsDirect()
        val metrics = calculateDashboardFinancialMetrics(
            invoices = db.invoiceDao().getAllInvoicesDirect(),
            invoiceItems = db.invoiceDao().getAllInvoiceItemsDirect(),
            products = db.productDao().getAllProductsDirect(),
            transactions = transactions,
            accounts = db.accountAndSettingsDao().getAllAccountsDirect(),
            customers = db.customerDao().getAllCustomersDirect(),
            cheques = db.chequeDao().getAllChequesDirect()
        )
        assertEquals(0L, metrics.totalExpenses)
        assertEquals(0L, metrics.totalOtherIncome)
        assertEquals(0L, metrics.netProfit)
    }


    @Test
    fun test_backup_restore_preserves_opening_balance_events_and_is_idempotent() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری افتتاحیه پشتیبان", type = "مشتری", currentBalance = 275_000L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب افتتاحیه پشتیبان", type = "بانک", currentBalance = 825_000L)
        )
        val backup = BackupHelper.createBackupJson(repository)

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backup, restoredRepository))
            assertEquals(275_000L, restoredDb.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
            assertEquals(825_000L, restoredRepository.getAccountByIdDirect(accountId)!!.currentBalance)
            assertEquals(
                1,
                restoredDb.transactionDao().getAllTransactionsDirect()
                    .count { it.type == "مانده_افتتاحیه_طرف_حساب" && it.customerId == customerId }
            )
            assertEquals(
                1,
                restoredDb.transactionDao().getAllTransactionsDirect()
                    .count { it.type == "مانده_افتتاحیه_حساب" && it.bankAccountId == accountId }
            )

            assertTrue(BackupHelper.restoreBackupFromJson(backup, restoredRepository))
            assertEquals(275_000L, restoredDb.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
            assertEquals(825_000L, restoredRepository.getAccountByIdDirect(accountId)!!.currentBalance)
            assertEquals(
                1,
                restoredDb.transactionDao().getAllTransactionsDirect()
                    .count { it.type == "مانده_افتتاحیه_طرف_حساب" && it.customerId == customerId }
            )
            assertEquals(
                1,
                restoredDb.transactionDao().getAllTransactionsDirect()
                    .count { it.type == "مانده_افتتاحیه_حساب" && it.bankAccountId == accountId }
            )
        } finally {
            restoredDb.close()
        }
    }


    @Test
    fun test_standalone_receivable_cheque_updates_linked_customer_on_clear_and_restores_on_bounce() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(
                name = "مشتری چک مستقل",
                type = "مشتری",
                currentBalance = 180_000L
            )
        )
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده نامعتبر برای چک دریافتی", type = "تأمین‌کننده")
        )
        val bankId = repository.saveAccount(
            BankAccount(
                title = "حساب وصول چک مستقل",
                type = "بانک",
                currentBalance = 500_000L
            )
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "STANDALONE-RECEIVABLE-CUSTOMER-01",
                amount = 70_000L,
                bankName = "بانک صادرکننده مشتری",
                drawerName = "صاحب چک مستقل",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE,
                customerName = "صاحب چک مستقل"
            )
        )
        val pendingCustomerBalance = db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        val pendingBankBalance = repository.getAccountByIdDirect(bankId)!!.currentBalance

        assertEquals(180_000L, pendingCustomerBalance)
        assertEquals(500_000L, pendingBankBalance)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    db.chequeDao().getChequeByIdDirect(chequeId)!!.copy(customerId = supplierId)
                )
            }
        }
        assertNull(db.chequeDao().getChequeByIdDirect(chequeId)!!.customerId)

        repository.saveCheque(
            db.chequeDao().getChequeByIdDirect(chequeId)!!.copy(
                customerId = customerId,
                customerName = "مشتری چک مستقل"
            )
        )
        assertEquals(
            customerId,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.customerId
        )
        assertEquals(
            110_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveCheque(
                    db.chequeDao().getChequeByIdDirect(chequeId)!!.copy(customerId = supplierId)
                )
            }
        }
        assertEquals(
            customerId,
            db.chequeDao().getChequeByIdDirect(chequeId)!!.customerId
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.deleteCheque(db.chequeDao().getChequeByIdDirect(chequeId)!!) }
        }
        assertEquals(
            110_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )

        repository.clearCheque(chequeId, bankId, "1405/10/20")
        assertEquals(
            110_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
        assertEquals(570_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)

        val receipt = db.transactionDao().getAllTransactionsDirect()
            .single { it.type == "دریافت_چک_از_مشتری" && it.trackingNumber == "STANDALONE-RECEIVABLE-CUSTOMER-01" }
        assertEquals(customerId, receipt.customerId)
        assertEquals("", receipt.referenceInvoiceNumber)
        val bankClearance = db.transactionDao().getAllTransactionsDirect()
            .single { it.type == "وصول_چک_دریافتی" && it.trackingNumber == "STANDALONE-RECEIVABLE-CUSTOMER-01" }
        assertEquals(customerId, bankClearance.customerId)
        assertEquals(bankId, bankClearance.bankAccountId)
        assertNull(bankClearance.toBankAccountId)

        repository.bounceCheque(chequeId, "برگشت چک مستقل پس از وصول")
        assertEquals(
            180_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
        assertEquals(500_000L, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        assertEquals(ChequeStatus.BOUNCED, db.chequeDao().getChequeByIdDirect(chequeId)!!.status)

        val chequeHistory = db.transactionDao().getAllTransactionsDirect()
            .filter { it.trackingNumber == "STANDALONE-RECEIVABLE-CUSTOMER-01" }
        assertEquals(4, chequeHistory.size)
        assertEquals(1, chequeHistory.count { it.type == "دریافت_چک_از_مشتری" })
        assertEquals(1, chequeHistory.count { it.type == "برگشت_دریافت_چک_از_مشتری" })
        assertEquals(1, chequeHistory.count { it.type == "وصول_چک_دریافتی" })
        assertEquals(1, chequeHistory.count { it.type == "برگشت_وصول_چک" })
        val originalCustomerReceipt = chequeHistory.single { it.type == "دریافت_چک_از_مشتری" }
        val customerReceiptReversal = chequeHistory.single { it.type == "برگشت_دریافت_چک_از_مشتری" }
        assertEquals(originalCustomerReceipt.id, customerReceiptReversal.reversalOfTransactionId)
        assertEquals(
            customerReceiptReversal.id,
            db.transactionDao().getReversalForTransactionDirect(originalCustomerReceipt.id)?.id
        )
        val clearedBankEvent = chequeHistory.single { it.type == "وصول_چک_دریافتی" }
        val bankReversalEvent = chequeHistory.single { it.type == "برگشت_وصول_چک" }
        assertEquals(clearedBankEvent.id, bankReversalEvent.reversalOfTransactionId)
        assertEquals(
            bankReversalEvent.id,
            db.transactionDao().getReversalForTransactionDirect(clearedBankEvent.id)?.id
        )
        assertTrue(chequeHistory.all { it.customerId == customerId })
        assertTrue(chequeHistory.all { it.referenceInvoiceNumber.isBlank() })

        val pendingChequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "STANDALONE-PENDING-CUSTOMER-BOUNCE-03",
                amount = 20_000L,
                bankName = "بانک صادرکننده",
                drawerName = "صاحب چک در انتظار",
                dueDateShamsi = "1405/10/22",
                type = ChequeType.RECEIVABLE,
                customerId = customerId,
                customerName = "مشتری چک مستقل"
            )
        )
        assertEquals(
            160_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
        val bankBeforePendingBounce = repository.getAccountByIdDirect(bankId)!!.currentBalance
        repository.bounceCheque(pendingChequeId, "برگشت پیش از وصول بانکی")
        assertEquals(
            180_000L,
            db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance
        )
        assertEquals(bankBeforePendingBounce, repository.getAccountByIdDirect(bankId)!!.currentBalance)
        val pendingChequeEvents = db.transactionDao().getAllTransactionsDirect()
            .filter { it.trackingNumber == "STANDALONE-PENDING-CUSTOMER-BOUNCE-03" }
        val pendingOriginalReceipt = pendingChequeEvents.single {
            it.type == "دریافت_چک_از_مشتری"
        }
        val pendingBounceEvent = pendingChequeEvents.single {
            it.type == "برگشت_چک_وصول_نشده"
        }
        assertEquals(pendingOriginalReceipt.id, pendingBounceEvent.reversalOfTransactionId)
        assertEquals(
            pendingBounceEvent.id,
            db.transactionDao().getReversalForTransactionDirect(pendingOriginalReceipt.id)?.id
        )
    }

    @Test
    fun test_standalone_receivable_cheque_without_customer_does_not_change_any_party_balance() = runBlocking {
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری بدون ارتباط با چک", type = "مشتری", currentBalance = 95_000L)
        )
        val accountId = repository.saveAccount(
            BankAccount(title = "حساب چک بدون طرف حساب", currentBalance = 20_000L)
        )
        val chequeId = repository.saveCheque(
            Cheque(
                chequeNumber = "STANDALONE-RECEIVABLE-UNLINKED-02",
                amount = 15_000L,
                bankName = "بانک صادرکننده",
                drawerName = "صاحب چک نامرتبط",
                dueDateShamsi = "1405/10/20",
                type = ChequeType.RECEIVABLE
            )
        )

        repository.clearCheque(chequeId, accountId, "1405/10/20")

        assertEquals(95_000L, db.customerDao().getCustomerByIdDirect(customerId)!!.currentBalance)
        assertEquals(35_000L, repository.getAccountByIdDirect(accountId)!!.currentBalance)
        val transaction = db.transactionDao().getAllTransactionsDirect()
            .single { it.trackingNumber == "STANDALONE-RECEIVABLE-UNLINKED-02" }
        assertEquals("دریافت_از_مشتری", transaction.type)
        assertNull(transaction.customerId)
    }


    @Test
    fun test_purchase_return_recalculates_remaining_moving_average_from_source_purchase_cost_62() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون میانگین برگشت", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون میانگین برگشت",
                purchasePrice = 100L,
                salePrice = 250L,
                currentStock = 10.0
            )
        )

        val expensivePurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-AVG-EXPENSIVE-62",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون میانگین برگشت",
                dateShamsi = "1405/10/28",
                subtotal = 2_000L,
                finalTotal = 2_000L,
                remainingBalance = 2_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون میانگین برگشت",
                    quantity = 10.0,
                    unitPrice = 200L,
                    totalPrice = 2_000L
                )
            )
        )
        val expensivePurchaseItem = repository.getInvoiceWithItemsDirect(expensivePurchaseId)!!.items.single()

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-AVG-CHEAP-62",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون میانگین برگشت",
                dateShamsi = "1405/10/28",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                remainingBalance = 1_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون میانگین برگشت",
                    quantity = 10.0,
                    unitPrice = 100L,
                    totalPrice = 1_000L
                )
            )
        )

        assertEquals(30.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.001)
        assertEquals(133L, db.productDao().getProductByIdDirect(productId)!!.purchasePrice)

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-AVG-62",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون میانگین برگشت",
                dateShamsi = "1405/10/28",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                remainingBalance = 1_000L,
                sourceInvoiceId = expensivePurchaseId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون میانگین برگشت",
                    quantity = 5.0,
                    unitPrice = 200L,
                    totalPrice = 1_000L,
                    sourceInvoiceItemId = expensivePurchaseItem.id
                )
            )
        )

        val productAfterReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(25.0, productAfterReturn.currentStock, 0.001)
        assertEquals(120L, productAfterReturn.purchasePrice)
        val returnMovement = db.stockDao().getAllMovementsDirect()
            .single { it.referenceInvoiceNumber == "PURCHASE-RETURN-AVG-62" }
        assertEquals(133L, returnMovement.previousPurchaseUnitCost)
        assertEquals(120L, returnMovement.newPurchaseUnitCost)
    }



    @Test
    fun test_purchase_return_cannot_make_available_stock_negative_atomically() : Unit = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده برگشت بیش از موجودی", type = "تأمین‌کننده")
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری فروش پیش از برگشت خرید", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای برگشت بیش از موجودی",
                purchasePrice = 100L,
                salePrice = 300L,
                currentStock = 0.0
            )
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-AVAILABILITY-SOURCE",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت بیش از موجودی",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                remainingBalance = 1_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت بیش از موجودی",
                    quantity = 5.0,
                    unitPrice = 200L,
                    totalPrice = 1_000L
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-AVAILABILITY-SALE",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری فروش پیش از برگشت خرید",
                subtotal = 1_200L,
                finalTotal = 1_200L,
                remainingBalance = 1_200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت بیش از موجودی",
                    quantity = 4.0,
                    unitPrice = 300L,
                    totalPrice = 1_200L
                )
            )
        )

        val beforeReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(1.0, beforeReturn.currentStock, 0.0001)
        val movementsBefore = db.stockDao().getAllMovementsDirect()
        val invoicesBefore = db.invoiceDao().getAllInvoicesDirect()
        val supplierBalanceBefore = db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-RETURN-AVAILABILITY-TOO-MUCH",
                        type = "برگشت_خرید",
                        customerId = supplierId,
                        customerName = "تأمین‌کننده برگشت بیش از موجودی",
                        subtotal = 400L,
                        finalTotal = 400L,
                        remainingBalance = 400L,
                        sourceInvoiceId = purchaseId,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای برگشت بیش از موجودی",
                            quantity = 2.0,
                            unitPrice = 200L,
                            totalPrice = 400L,
                            sourceInvoiceItemId = sourceItem.id
                        )
                    )
                )
            }
        }

        val afterRejectedReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(beforeReturn.currentStock, afterRejectedReturn.currentStock, 0.0001)
        assertEquals(beforeReturn.purchasePrice, afterRejectedReturn.purchasePrice)
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect())
        assertEquals(
            invoicesBefore.map { it.id }.toSet(),
            db.invoiceDao().getAllInvoicesDirect().map { it.id }.toSet()
        )
        assertEquals(
            supplierBalanceBefore,
            db.customerDao().getCustomerByIdDirect(supplierId)!!.currentBalance
        )
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-RETURN-AVAILABILITY-TOO-MUCH"))
    }

    @Test
    fun test_purchase_return_to_zero_stock_requires_zero_remaining_carrying_value() : Unit = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده اختلاف ارزش برگشت کامل", type = "تأمین‌کننده")
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری فروش اختلاف ارزش برگشت کامل", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای اختلاف ارزش برگشت کامل",
                purchasePrice = 300L,
                salePrice = 300L,
                currentStock = 10.0
            )
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-ZERO-VALUE-SOURCE",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده اختلاف ارزش برگشت کامل",
                subtotal = 1_000L,
                finalTotal = 1_000L,
                remainingBalance = 1_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای اختلاف ارزش برگشت کامل",
                    quantity = 10.0,
                    unitPrice = 100L,
                    totalPrice = 1_000L
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-ZERO-VALUE-SALE",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری فروش اختلاف ارزش برگشت کامل",
                subtotal = 3_000L,
                finalTotal = 3_000L,
                remainingBalance = 3_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای اختلاف ارزش برگشت کامل",
                    quantity = 10.0,
                    unitPrice = 300L,
                    totalPrice = 3_000L
                )
            )
        )

        val beforeReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(10.0, beforeReturn.currentStock, 0.0001)
        assertEquals(200L, beforeReturn.purchasePrice)
        val movementsBefore = db.stockDao().getAllMovementsDirect()

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-RETURN-ZERO-VALUE-MISMATCH",
                        type = "برگشت_خرید",
                        customerId = supplierId,
                        customerName = "تأمین‌کننده اختلاف ارزش برگشت کامل",
                        subtotal = 1_000L,
                        finalTotal = 1_000L,
                        remainingBalance = 1_000L,
                        sourceInvoiceId = purchaseId,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای اختلاف ارزش برگشت کامل",
                            quantity = 10.0,
                            unitPrice = 100L,
                            totalPrice = 1_000L,
                            sourceInvoiceItemId = sourceItem.id
                        )
                    )
                )
            }
        }

        val afterRejectedReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(beforeReturn.currentStock, afterRejectedReturn.currentStock, 0.0001)
        assertEquals(beforeReturn.purchasePrice, afterRejectedReturn.purchasePrice)
        assertEquals(movementsBefore, db.stockDao().getAllMovementsDirect())
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-RETURN-ZERO-VALUE-MISMATCH"))
    }

    @Test
    fun test_purchase_return_can_zero_inventory_when_carrying_value_matches_returned_cost() : Unit = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده برگشت کامل معتبر", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای برگشت کامل معتبر",
                purchasePrice = 100L,
                salePrice = 150L,
                currentStock = 0.0
            )
        )
        val purchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-ZERO-VALID-SOURCE",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت کامل معتبر",
                subtotal = 500L,
                finalTotal = 500L,
                remainingBalance = 500L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت کامل معتبر",
                    quantity = 5.0,
                    unitPrice = 100L,
                    totalPrice = 500L
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(purchaseId)!!.items.single()

        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-ZERO-VALID",
                type = "برگشت_خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده برگشت کامل معتبر",
                subtotal = 500L,
                finalTotal = 500L,
                remainingBalance = 500L,
                sourceInvoiceId = purchaseId,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشت کامل معتبر",
                    quantity = 5.0,
                    unitPrice = 100L,
                    totalPrice = 500L,
                    sourceInvoiceItemId = sourceItem.id
                )
            )
        )

        val afterReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(0.0, afterReturn.currentStock, 0.0001)
        assertEquals(100L, afterReturn.purchasePrice)
        assertEquals(
            "برگشت_خرید",
            db.stockDao().getAllMovementsDirect()
                .single { it.referenceInvoiceNumber == "PURCHASE-RETURN-ZERO-VALID" }.type
        )
    }

    @Test
    fun test_purchase_return_rejects_negative_remaining_inventory_value_atomically_63() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون ارزش موجودی", type = "تأمین‌کننده")
        )
        val customerId = repository.saveCustomer(
            Customer(name = "مشتری آزمون ارزش موجودی", type = "مشتری")
        )
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون ارزش موجودی",
                purchasePrice = 100L,
                salePrice = 300L,
                currentStock = 100.0
            )
        )
        val sourcePurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-VALUE-SOURCE-63",
                type = "خرید",
                customerId = supplierId,
                customerName = "تأمین‌کننده آزمون ارزش موجودی",
                dateShamsi = "1405/10/28",
                subtotal = 20_000L,
                finalTotal = 20_000L,
                remainingBalance = 20_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون ارزش موجودی",
                    quantity = 100.0,
                    unitPrice = 200L,
                    totalPrice = 20_000L
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourcePurchaseId)!!.items.single()
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-BEFORE-PURCHASE-RETURN-63",
                type = "فروش",
                customerId = customerId,
                customerName = "مشتری آزمون ارزش موجودی",
                dateShamsi = "1405/10/28",
                subtotal = 29_700L,
                finalTotal = 29_700L,
                remainingBalance = 29_700L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون ارزش موجودی",
                    quantity = 99.0,
                    unitPrice = 300L,
                    totalPrice = 29_700L
                )
            )
        )

        val beforeReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(101.0, beforeReturn.currentStock, 0.001)
        assertEquals(150L, beforeReturn.purchasePrice)

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    Invoice(
                        invoiceNumber = "PURCHASE-RETURN-NEGATIVE-VALUE-63",
                        type = "برگشت_خرید",
                        customerId = supplierId,
                        customerName = "تأمین‌کننده آزمون ارزش موجودی",
                        dateShamsi = "1405/10/28",
                        subtotal = 20_000L,
                        finalTotal = 20_000L,
                        remainingBalance = 20_000L,
                        sourceInvoiceId = sourcePurchaseId,
                        status = "قطعی"
                    ),
                    listOf(
                        InvoiceItem(
                            productId = productId,
                            productName = "کالای آزمون ارزش موجودی",
                            quantity = 100.0,
                            unitPrice = 200L,
                            totalPrice = 20_000L,
                            sourceInvoiceItemId = sourceItem.id
                        )
                    )
                )
            }
        }

        val afterRejectedReturn = db.productDao().getProductByIdDirect(productId)!!
        assertEquals(beforeReturn.currentStock, afterRejectedReturn.currentStock, 0.001)
        assertEquals(beforeReturn.purchasePrice, afterRejectedReturn.purchasePrice)
        assertNull(db.invoiceDao().getInvoiceByNumberDirect("PURCHASE-RETURN-NEGATIVE-VALUE-63"))
        assertTrue(
            db.stockDao().getAllMovementsDirect().none {
                it.referenceInvoiceNumber == "PURCHASE-RETURN-NEGATIVE-VALUE-63"
            }
        )
    }


    @Test
    fun test_custom_profit_date_range_is_inclusive_and_uses_jalali_document_date() {
        val range = PersianDateRange(
            startDate = "1405/08/05",
            endDate = "1405/08/15"
        )
        val creationTimestamp = System.currentTimeMillis()

        assertTrue(
            DateFilter.CUSTOM.includes(
                dateShamsi = "۱۴۰۵/۰۸/۰۵",
                timestampMillis = creationTimestamp,
                customRange = range
            )
        )
        assertTrue(
            DateFilter.CUSTOM.includes(
                dateShamsi = "1405/08/15",
                timestampMillis = creationTimestamp,
                customRange = range
            )
        )
        assertTrue(
            DateFilter.CUSTOM.includes(
                dateShamsi = "1405/08/10",
                timestampMillis = creationTimestamp,
                customRange = range
            )
        )
        assertFalse(
            DateFilter.CUSTOM.includes(
                dateShamsi = "1405/08/04",
                timestampMillis = creationTimestamp,
                customRange = range
            )
        )
        assertFalse(
            DateFilter.CUSTOM.includes(
                dateShamsi = "1405/08/16",
                timestampMillis = creationTimestamp,
                customRange = range
            )
        )
        assertFalse(
            DateFilter.CUSTOM.includes(
                dateShamsi = "1405/08/10",
                timestampMillis = creationTimestamp,
                customRange = null
            )
        )
    }

    @Test
    fun test_profit_period_filters_use_document_date_before_creation_timestamp() {
        val now = System.currentTimeMillis()
        val oldDocumentDate = "1400/01/01"

        assertFalse(
            DateFilter.TODAY.includes(
                dateShamsi = oldDocumentDate,
                timestampMillis = now,
                nowMillis = now
            )
        )
        assertTrue(
            DateFilter.ALL.includes(
                dateShamsi = oldDocumentDate,
                timestampMillis = now,
                nowMillis = now
            )
        )
    }

    @Test
    fun test_per_invoice_gross_profit_includes_only_its_fifo_adjustments_and_return_reversal() {
        val productId = 7001L
        val saleOne = Invoice(
            id = 7101L,
            invoiceNumber = "PROFIT-SALE-ONE",
            type = "فروش",
            dateShamsi = "1405/08/05",
            subtotal = 1_000L,
            finalTotal = 1_000L,
            status = "قطعی"
        )
        val saleTwo = Invoice(
            id = 7102L,
            invoiceNumber = "PROFIT-SALE-TWO",
            type = "فروش",
            dateShamsi = "1405/08/06",
            subtotal = 700L,
            finalTotal = 700L,
            status = "قطعی"
        )
        val salesReturn = Invoice(
            id = 7103L,
            invoiceNumber = "PROFIT-SALES-RETURN",
            type = "برگشت_فروش",
            dateShamsi = "1405/08/07",
            subtotal = 200L,
            finalTotal = 200L,
            status = "قطعی"
        )
        val items = listOf(
            InvoiceItem(
                id = 7401L,
                invoiceId = saleOne.id,
                productId = productId,
                productName = "کالای سود یک",
                quantity = 5.0,
                unitPrice = 200L,
                totalPrice = 1_000L,
                purchaseUnitCost = 100L
            ),
            InvoiceItem(
                id = 7402L,
                invoiceId = saleTwo.id,
                productId = productId,
                productName = "کالای سود دو",
                quantity = 2.0,
                unitPrice = 350L,
                totalPrice = 700L,
                purchaseUnitCost = 150L
            ),
            InvoiceItem(
                id = 7403L,
                invoiceId = salesReturn.id,
                productId = productId,
                productName = "کالای برگشتی",
                quantity = 1.0,
                unitPrice = 200L,
                totalPrice = 200L,
                purchaseUnitCost = 100L
            )
        )
        val allocations = listOf(
            NegativeStockCostAllocationEntity(
                id = 7201L,
                idempotencyKey = "PROFIT-ALLOC-SALE-ONE",
                entryType = "ALLOCATION",
                shortageLayerId = 7301L,
                productId = productId,
                sourceInvoiceId = saleOne.id,
                sourceInvoiceItemId = 7401L,
                purchaseInvoiceId = 7501L,
                purchaseInvoiceItemId = 7601L,
                allocatedQuantity = "1",
                provisionalUnitCost = 50L,
                actualUnitCost = 100L,
                adjustmentAmount = 50L,
                createdAt = 1L
            ),
            NegativeStockCostAllocationEntity(
                id = 7202L,
                idempotencyKey = "PROFIT-REVERSAL-SALE-RETURN",
                entryType = "REVERSAL",
                shortageLayerId = 7301L,
                productId = productId,
                sourceInvoiceId = saleOne.id,
                sourceInvoiceItemId = 7401L,
                purchaseInvoiceId = 7501L,
                purchaseInvoiceItemId = 7601L,
                allocatedQuantity = "1",
                provisionalUnitCost = 50L,
                actualUnitCost = 100L,
                adjustmentAmount = -50L,
                createdAt = 2L,
                reversesAllocationId = 7201L,
                sourceReturnInvoiceId = salesReturn.id,
                sourceReturnInvoiceItemId = 7403L
            )
        )

        val saleOneProfit = calculateInvoiceGrossProfit(saleOne, items, emptyList(), allocations)
        val saleTwoProfit = calculateInvoiceGrossProfit(saleTwo, items, emptyList(), allocations)
        val returnProfitImpact = calculateInvoiceGrossProfit(salesReturn, items, emptyList(), allocations)

        assertEquals(450L, saleOneProfit.value)
        assertFalse(saleOneProfit.overflowed)
        assertEquals(400L, saleTwoProfit.value)
        assertFalse(saleTwoProfit.overflowed)
        assertEquals(-50L, returnProfitImpact.value)
        assertFalse(returnProfitImpact.overflowed)
        assertEquals(
            800L,
            calculateGrossProfit(
                invoices = listOf(saleOne, saleTwo, salesReturn),
                invoiceItems = items,
                products = emptyList(),
                costAllocations = allocations
            )
        )
        assertEquals(
            800L,
            saleOneProfit.value + saleTwoProfit.value + returnProfitImpact.value
        )
    }



    @Test
    fun test_month_year_and_rolling_week_filters_use_jalali_document_dates() {
        val now = System.currentTimeMillis()
        val today = PersianDateHelper.getTodayPersianString()
        val firstOfCurrentMonth = today.take(7) + "/01"
        val firstOfCurrentYear = today.take(4) + "/01/01"

        assertTrue(
            DateFilter.THIS_MONTH.includes(
                dateShamsi = firstOfCurrentMonth,
                timestampMillis = 1L,
                nowMillis = now
            )
        )
        assertTrue(
            DateFilter.THIS_YEAR.includes(
                dateShamsi = firstOfCurrentYear,
                timestampMillis = 1L,
                nowMillis = now
            )
        )

        val firstDayOfWeekMillis = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            add(java.util.Calendar.DAY_OF_YEAR, -6)
        }.timeInMillis
        val beforeWeekMillis = java.util.Calendar.getInstance().apply {
            timeInMillis = now
            add(java.util.Calendar.DAY_OF_YEAR, -7)
        }.timeInMillis
        val firstDayOfWeek = PersianDateHelper.formatTimestampToPersian(firstDayOfWeekMillis)
        val beforeWeek = PersianDateHelper.formatTimestampToPersian(beforeWeekMillis)

        assertTrue(
            DateFilter.THIS_WEEK.includes(
                dateShamsi = firstDayOfWeek,
                timestampMillis = 1L,
                nowMillis = now
            )
        )
        assertFalse(
            DateFilter.THIS_WEEK.includes(
                dateShamsi = beforeWeek,
                timestampMillis = now,
                nowMillis = now
            )
        )
    }



    @Test
    fun test_fifo_split_fractional_receipts_reconcile_rounding_before_and_after_partial_return() : Unit = runBlocking {
        val productId = repository.saveProduct(
            Product(
                name = "کالای آزمون گردکردن تجمعی FIFO",
                purchasePrice = 100L,
                salePrice = 200L,
                currentStock = 0.0
            )
        )
        val saleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-ROUNDING-SALE",
                type = "فروش",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 1_000L,
                subtotal = 1_000L,
                finalTotal = 1_000L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون گردکردن تجمعی FIFO",
                    quantity = 5.0,
                    unitPrice = 200L,
                    totalPrice = 1_000L
                )
            )
        )
        val saleItem = repository.getInvoiceWithItemsDirect(saleId)!!.items.single()

        val firstPurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-ROUNDING-PURCHASE-ONE",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 2_000L,
                subtotal = 252L,
                finalTotal = 252L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون گردکردن تجمعی FIFO",
                    quantity = 2.5,
                    unitPrice = 101L,
                    totalPrice = 252L
                )
            )
        )
        val firstPurchaseItem = repository.getInvoiceWithItemsDirect(firstPurchaseId)!!.items.single()
        val firstAllocation = db.negativeStockCostDao()
            .getEntriesForPurchaseItem(firstPurchaseItem.id).single()
        assertEquals(101L, firstAllocation.actualUnitCost)
        assertEquals("2.5", firstAllocation.allocatedQuantity)
        assertEquals(3L, firstAllocation.adjustmentAmount)

        val secondPurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-ROUNDING-PURCHASE-TWO",
                type = "خرید",
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 3_000L,
                subtotal = 252L,
                finalTotal = 252L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون گردکردن تجمعی FIFO",
                    quantity = 2.5,
                    unitPrice = 101L,
                    totalPrice = 252L
                )
            )
        )
        val secondPurchaseItem = repository.getInvoiceWithItemsDirect(secondPurchaseId)!!.items.single()
        val secondAllocation = db.negativeStockCostDao()
            .getEntriesForPurchaseItem(secondPurchaseItem.id).single()
        assertEquals(101L, secondAllocation.actualUnitCost)
        assertEquals("2.5", secondAllocation.allocatedQuantity)
        assertEquals(2L, secondAllocation.adjustmentAmount)
        assertEquals(
            5L,
            firstAllocation.adjustmentAmount + secondAllocation.adjustmentAmount
        )

        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "FIFO-ROUNDING-PARTIAL-RETURN",
                type = "برگشت_فروش",
                sourceInvoiceId = saleId,
                dateShamsi = PersianDateHelper.getTodayPersianString(),
                timestamp = 4_000L,
                subtotal = 200L,
                finalTotal = 200L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای برگشتی گردکردن تجمعی FIFO",
                    quantity = 1.0,
                    unitPrice = 200L,
                    totalPrice = 200L,
                    sourceInvoiceItemId = saleItem.id
                )
            )
        )
        val returnItem = repository.getInvoiceWithItemsDirect(returnId)!!.items.single()
        val entries = db.negativeStockCostDao().getEntriesForSourceSaleItem(saleItem.id)
        val reversal = entries.single { it.entryType == "REVERSAL" }

        // Two partial allocations have exact total adjustment 5. Returning one unit
        // leaves exact adjustment 4; the ledger must also total 4 after reversal.
        assertEquals("1", reversal.allocatedQuantity)
        assertEquals(secondAllocation.id, reversal.reversesAllocationId)
        assertEquals(-1L, reversal.adjustmentAmount)
        assertEquals(
            4L,
            entries.sumOf { it.adjustmentAmount }
        )

        val currentProduct = db.productDao().getProductByIdDirect(productId)!!
        val saleProfit = calculateInvoiceGrossProfit(
            repository.getInvoiceWithItemsDirect(saleId)!!.invoice,
            listOf(saleItem, returnItem),
            listOf(currentProduct),
            entries
        )
        val returnProfit = calculateInvoiceGrossProfit(
            repository.getInvoiceWithItemsDirect(returnId)!!.invoice,
            listOf(saleItem, returnItem),
            listOf(currentProduct),
            entries
        )
        assertEquals(495L, saleProfit.value)
        assertEquals(-99L, returnProfit.value)
        assertEquals(
            396L,
            calculateGrossProfit(
                listOf(
                    repository.getInvoiceWithItemsDirect(saleId)!!.invoice,
                    repository.getInvoiceWithItemsDirect(returnId)!!.invoice
                ),
                listOf(saleItem, returnItem),
                listOf(currentProduct),
                entries
            )
        )
        assertEquals(396L, saleProfit.value + returnProfit.value)

        // The backup validator must accept the cumulative-per-layer ledger and
        // preserve every append-only adjustment through restore.
        val backupJson = BackupHelper.createBackupJson(repository)
        val restoreDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoreRepository = BusinessRepository(restoreDb)
            var restoreFailure: String? = null
            val restoreSucceeded = BackupHelper.restoreBackupFromJsonWithDiagnostics(
                backupJson, restoreRepository
            ) { failure -> restoreFailure = "${failure.javaClass.simpleName}: ${failure.message}" }
            assertTrue("Restore failed: $restoreFailure", restoreSucceeded)
            val restoredEntries = restoreDb.negativeStockCostDao()
                .getEntriesForSourceSaleItem(saleItem.id)
            assertEquals(entries.size, restoredEntries.size)
            assertEquals(4L, restoredEntries.sumOf { it.adjustmentAmount })
            assertEquals(
                entries.map { it.idempotencyKey to it.adjustmentAmount }.toSet(),
                restoredEntries.map { it.idempotencyKey to it.adjustmentAmount }.toSet()
            )
        } finally {
            restoreDb.close()
        }

        // Emulate a valid pre-fix backup: each of the two 2.5-unit allocations
        // was rounded independently to 3, while the partial return reversed 1.
        db.openHelper.writableDatabase.execSQL(
            "UPDATE negative_stock_cost_allocations SET adjustmentAmount = ? WHERE id = ?",
            arrayOf(3L, secondAllocation.id)
        )
        val legacyBackupJson = BackupHelper.createBackupJson(repository)
        val legacyRestoreDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val legacyRestoreRepository = BusinessRepository(legacyRestoreDb)
            assertTrue(BackupHelper.restoreBackupFromJson(legacyBackupJson, legacyRestoreRepository))
            val legacyRestoredEntries = legacyRestoreDb.negativeStockCostDao()
                .getEntriesForSourceSaleItem(saleItem.id)
            assertEquals(5L, legacyRestoredEntries.sumOf { it.adjustmentAmount })
        } finally {
            legacyRestoreDb.close()
        }
    }



    @Test
    fun test_restore_rejects_unsupported_future_backup_version_before_writes(): Unit = runBlocking {
        val originalCustomerId = repository.saveCustomer(
            Customer(name = "مشتری باید حفظ شود", code = "VERSION-GUARD-01")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val unsupported = JSONObject()
             .put("version", 7)
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_991L)
                    .put("name", "نباید وارد شود")
                    .put("code", "FUTURE-BACKUP")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(unsupported.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(originalCustomerId))
    }

    @Test
    fun test_restore_rejects_malformed_backup_version_before_writes(): Unit = runBlocking {
        val originalCustomerId = repository.saveCustomer(
            Customer(name = "مشتری نسخه نامعتبر", code = "VERSION-GUARD-02")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val malformed = JSONObject()
            .put("version", "four")
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_992L)
                    .put("name", "نباید وارد شود")
                    .put("code", "MALFORMED-BACKUP")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(malformed.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(originalCustomerId))
    }



    @Test
    fun test_restore_rejects_unsupported_future_schema_version_before_writes(): Unit = runBlocking {
        val originalCustomerId = repository.saveCustomer(
            Customer(name = "مشتری نسخه ساختار آینده", code = "SCHEMA-VERSION-GUARD-01")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val unsupported = JSONObject()
            .put("version", 4)
            .put("schemaVersion", 6)
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_993L)
                    .put("name", "نباید وارد شود")
                    .put("code", "FUTURE-SCHEMA")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(unsupported.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(originalCustomerId))
    }

    @Test
    fun test_restore_rejects_malformed_schema_version_before_writes(): Unit = runBlocking {
        val originalCustomerId = repository.saveCustomer(
            Customer(name = "مشتری ساختار نامعتبر", code = "SCHEMA-VERSION-GUARD-02")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val malformed = JSONObject()
            .put("version", 4)
            .put("schemaVersion", "four")
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_994L)
                    .put("name", "نباید وارد شود")
                    .put("code", "MALFORMED-SCHEMA")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(malformed.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(originalCustomerId))
    }



    @Test
    fun test_restore_rolls_back_earlier_inserts_when_later_section_is_malformed(): Unit = runBlocking {
        val existingCustomerId = repository.saveCustomer(
            Customer(name = "مشتری پیش از بازیابی", code = "RESTORE-ATOMIC-BASELINE")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val payload = JSONObject()
            .put("version", 4)
            .put("schemaVersion", 4)
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_995L)
                    .put("code", "RESTORE-ATOMIC-SHOULD-ROLLBACK")
                    .put("name", "مشتری نباید ثبت شود")
                    .put("type", "مشتری")
            ))
            // Customers are processed before products. This wrong type forces a
            // failure after the first insert, exercising Room transaction rollback.
            .put("products", "this-section-must-be-an-array")

        assertFalse(BackupHelper.restoreBackupFromJson(payload.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(existingCustomerId))
        assertNull(db.customerDao().getCustomerByIdDirect(999_995L))
    }


    @Test
    fun test_restore_rejects_overflowing_backup_version_before_writes(): Unit = runBlocking {
        val existingCustomerId = repository.saveCustomer(
            Customer(name = "مشتری نسخه سرریز", code = "VERSION-OVERFLOW-GUARD")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val payload = JSONObject()
            .put("version", 4_294_967_297L) // Int conversion would wrap this value to 1.
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_993L)
                    .put("name", "نباید وارد شود")
                    .put("code", "OVERFLOW-VERSION")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(payload.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(existingCustomerId))
        assertNull(db.customerDao().getCustomerByIdDirect(999_993L))
    }

    @Test
    fun test_restore_rejects_overflowing_schema_version_before_writes(): Unit = runBlocking {
        val existingCustomerId = repository.saveCustomer(
            Customer(name = "مشتری ساختار سرریز", code = "SCHEMA-OVERFLOW-GUARD")
        )
        val before = db.customerDao().getAllCustomersDirect()
        val payload = JSONObject()
            .put("version", 4)
            .put("schemaVersion", 4_294_967_300L) // Int conversion would wrap this value to 4.
            .put("customers", JSONArray().put(
                JSONObject()
                    .put("id", 999_992L)
                    .put("name", "نباید وارد شود")
                    .put("code", "OVERFLOW-SCHEMA")
            ))

        assertFalse(BackupHelper.restoreBackupFromJson(payload.toString(), repository))
        assertEquals(before, db.customerDao().getAllCustomersDirect())
        assertNotNull(db.customerDao().getCustomerByIdDirect(existingCustomerId))
        assertNull(db.customerDao().getCustomerByIdDirect(999_992L))
    }


    @Test
    fun test_migration_16_17_adds_unique_reversal_link_without_losing_transactions() {
        val dbName = "migration_test_v16_v17_financial_reversals.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(16) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE financial_transactions (
                                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                type TEXT NOT NULL,
                                amount INTEGER NOT NULL,
                                customerId INTEGER,
                                customerName TEXT NOT NULL,
                                bankAccountId INTEGER,
                                bankAccountName TEXT NOT NULL,
                                category TEXT NOT NULL,
                                paymentMethod TEXT NOT NULL,
                                referenceInvoiceNumber TEXT NOT NULL,
                                trackingNumber TEXT NOT NULL,
                                description TEXT NOT NULL,
                                timestamp INTEGER NOT NULL,
                                dateShamsi TEXT NOT NULL,
                                invoicePaymentId INTEGER,
                                toBankAccountId INTEGER
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            "INSERT INTO financial_transactions " +
                                "(id, type, amount, customerName, bankAccountName, category, paymentMethod, " +
                                "referenceInvoiceNumber, trackingNumber, description, timestamp, dateShamsi) " +
                                "VALUES (101, 'پرداخت_به_تأمین_کننده', 300, 'تأمین‌کننده', 'حساب آزمون', " +
                                "'تسویه فاکتور', 'نقدی', 'MIGRATION-REVERSAL-01', '', 'تراکنش اصلی', 1000, '1405/09/01')"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqliteDb = helper.writableDatabase
            AppDatabase.MIGRATION_16_17.migrate(sqliteDb)

            val columns = mutableSetOf<String>()
            sqliteDb.query("PRAGMA table_info(financial_transactions)").use { cursor ->
                while (cursor.moveToNext()) {
                    columns.add(cursor.getString(cursor.getColumnIndex("name")))
                }
            }
            assertTrue(columns.contains("reversalOfTransactionId"))

            sqliteDb.query(
                "SELECT id, type, amount, reversalOfTransactionId FROM financial_transactions WHERE id = 101"
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(101L, cursor.getLong(0))
                assertEquals("پرداخت_به_تأمین_کننده", cursor.getString(1))
                assertEquals(300L, cursor.getLong(2))
                assertTrue(cursor.isNull(3))
            }

            sqliteDb.query("PRAGMA index_list(financial_transactions)").use { cursor ->
                var foundUniqueReversalIndex = false
                while (cursor.moveToNext()) {
                    if (cursor.getString(cursor.getColumnIndex("name")) ==
                        "index_financial_transactions_reversalOfTransactionId"
                    ) {
                        foundUniqueReversalIndex = cursor.getInt(cursor.getColumnIndex("unique")) == 1
                    }
                }
                assertTrue(foundUniqueReversalIndex)
            }

            sqliteDb.execSQL(
                "INSERT INTO financial_transactions " +
                    "(id, type, amount, customerName, bankAccountName, category, paymentMethod, " +
                    "referenceInvoiceNumber, trackingNumber, description, timestamp, dateShamsi, reversalOfTransactionId) " +
                    "VALUES (102, 'برگشت_پرداخت_به_تأمین_کننده', 300, 'تأمین‌کننده', 'حساب آزمون', " +
                    "'برگشت رویداد مالی', 'نقدی', 'MIGRATION-REVERSAL-01', '', 'برگشت تراکنش 101', 2000, '1405/09/02', 101)"
            )
            assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
                sqliteDb.execSQL(
                    "INSERT INTO financial_transactions " +
                        "(id, type, amount, customerName, bankAccountName, category, paymentMethod, " +
                        "referenceInvoiceNumber, trackingNumber, description, timestamp, dateShamsi, reversalOfTransactionId) " +
                        "VALUES (103, 'برگشت_پرداخت_به_تأمین_کننده', 300, 'تأمین‌کننده', 'حساب آزمون', " +
                        "'برگشت رویداد مالی', 'نقدی', 'MIGRATION-REVERSAL-01', '', 'برگشت تکراری', 3000, '1405/09/03', 101)"
                )
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }


    @Test
    fun test_backup_round_trip_preserves_financial_reversal_identity_and_is_idempotent() = runBlocking {
        val originalId = db.transactionDao().insertTransaction(
            FinancialTransaction(
                type = "پرداخت_به_تأمین_کننده",
                amount = 275_000L,
                customerName = "تأمین‌کننده پشتیبان برگشت مالی",
                category = "تسویه آزمون پشتیبان",
                paymentMethod = PaymentMethod.CASH,
                description = "تراکنش اصلی برای آزمون پشتیبان",
                timestamp = 1_800_000_000_000L,
                dateShamsi = "1405/10/01"
            )
        )
        val original = db.transactionDao().getTransactionByIdDirect(originalId)!!
        val reversalId = db.transactionDao().insertTransaction(
            original.copy(
                id = 0L,
                type = "برگشت_پرداخت_به_تأمین_کننده",
                category = "برگشت رویداد مالی",
                description = "برگشت تراکنش اصلی شماره $originalId",
                timestamp = 1_800_000_100_000L,
                dateShamsi = "1405/10/02",
                invoicePaymentId = null,
                reversalOfTransactionId = originalId
            )
        )

        val backupJson = BackupHelper.createBackupJson(repository)
        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val restoredRepository = BusinessRepository(restoredDb)
        try {
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))
            val restoredOriginal = restoredDb.transactionDao().getTransactionByIdDirect(originalId)!!
            val restoredReversal = restoredDb.transactionDao().getTransactionByIdDirect(reversalId)!!
            assertNull(restoredOriginal.reversalOfTransactionId)
            assertEquals(originalId, restoredReversal.reversalOfTransactionId)
            assertEquals(original.amount, restoredReversal.amount)
            assertEquals(original.type, restoredOriginal.type)
            assertEquals("برگشت_پرداخت_به_تأمین_کننده", restoredReversal.type)

            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))
            val restoredEvents = restoredDb.transactionDao().getAllTransactionsDirect()
                .filter { it.id == originalId || it.id == reversalId }
            assertEquals(2, restoredEvents.size)
            assertEquals(1, restoredEvents.count { it.reversalOfTransactionId != null })
            assertEquals(
                reversalId,
                restoredDb.transactionDao().getReversalForTransactionDirect(originalId)!!.id
            )
        } finally {
            restoredDb.close()
        }
    }


    @Test
    fun test_backup_restore_rejects_reversal_with_wrong_type_or_amount_before_any_insert() = runBlocking {
        val originalId = db.transactionDao().insertTransaction(
            FinancialTransaction(
                type = "پرداخت_به_تأمین_کننده",
                amount = 275_000L,
                customerName = "تأمین‌کننده آزمون پیوند",
                category = "تسویه آزمون",
                paymentMethod = PaymentMethod.CASH,
                referenceInvoiceNumber = "FINREV-BAD-BACKUP-01",
                description = "تراکنش اصلی",
                dateShamsi = "1405/10/01"
            )
        )
        val original = db.transactionDao().getTransactionByIdDirect(originalId)!!
        db.transactionDao().insertTransaction(
            original.copy(
                id = 0L,
                type = "برگشت_پرداخت_به_تأمین_کننده",
                category = "برگشت رویداد مالی",
                description = "برگشت تراکنش اصلی $originalId",
                timestamp = original.timestamp + 1_000L,
                dateShamsi = "1405/10/02",
                invoicePaymentId = null,
                reversalOfTransactionId = originalId
            )
        )

        val validBackup = BackupHelper.createBackupJson(repository)
        val invalidTypeBackup = JSONObject(validBackup)
        val typeEvents = invalidTypeBackup.getJSONArray("transactions")
        val typeReversal = (0 until typeEvents.length())
            .map { typeEvents.getJSONObject(it) }
            .single { it.has("reversalOfTransactionId") }
        typeReversal.put("type", "برگشت_پرداخت_به_مشتری")

        val invalidAmountBackup = JSONObject(validBackup)
        val amountEvents = invalidAmountBackup.getJSONArray("transactions")
        val amountReversal = (0 until amountEvents.length())
            .map { amountEvents.getJSONObject(it) }
            .single { it.has("reversalOfTransactionId") }
        amountReversal.put("amount", 275_001L)

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val restoredRepository = BusinessRepository(restoredDb)
        try {
            assertFalse(
                BackupHelper.restoreBackupFromJson(
                    invalidTypeBackup.toString(),
                    restoredRepository
                )
            )
            assertTrue(restoredDb.transactionDao().getAllTransactionsDirect().isEmpty())

            assertFalse(
                BackupHelper.restoreBackupFromJson(
                    invalidAmountBackup.toString(),
                    restoredRepository
                )
            )
            assertTrue(restoredDb.transactionDao().getAllTransactionsDirect().isEmpty())
        } finally {
            restoredDb.close()
        }
    }


    @Test
    fun test_backup_restore_preserves_room18_valuation_journal_and_exact_purchase_cost_snapshot() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون پشتیبان Room18", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون پشتیبان Room18", purchasePrice = 100L, currentStock = 0.0)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "ROOM18-BACKUP-ROUNDTRIP",
                type = "خرید",
                customerId = supplierId,
                subtotal = 100L,
                finalTotal = 100L,
                remainingBalance = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون پشتیبان Room18",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 100L,
                    purchaseLineNetValueExact = "100",
                    purchaseUnitCostExact = "100",
                    costSnapshotStatus = "VERIFIED"
                )
            )
        )
        val item = repository.getInvoiceWithItemsDirect(invoiceId)!!.items.single()
        val valuation = InventoryValuationEntry(
            idempotencyKey = "ROOM18-BACKUP-ROUNDTRIP-ENTRY",
            productId = productId,
            sourceInvoiceId = invoiceId,
            sourceInvoiceItemId = item.id,
            entryType = "PURCHASE_RECEIPT",
            quantityDelta = "1",
            valueDelta = "100",
            costOfGoodsSoldDelta = "0",
            otherExpenseDelta = "0",
            resultingQuantity = "1",
            resultingValue = "100",
            createdAt = 1_700_000_000_000L,
            valuationStatus = "VERIFIED"
        )
        val valuationId = db.inventoryValuationDao().insert(valuation)

        val backupJson = BackupHelper.createBackupJson(repository)
        val root = JSONObject(backupJson)
        assertEquals(6, root.getInt("version"))
        assertTrue(root.has("inventory_valuation_entries"))
        val backedUpItem = (0 until root.getJSONArray("invoice_items").length())
            .map { root.getJSONArray("invoice_items").getJSONObject(it) }
            .single { it.getLong("id") == item.id }
        assertEquals("100", backedUpItem.getString("purchaseLineNetValueExact"))
        assertEquals("100", backedUpItem.getString("purchaseUnitCostExact"))
        assertEquals("VERIFIED", backedUpItem.getString("costSnapshotStatus"))

        assertTrue(BackupHelper.restoreBackupFromJson(backupJson, repository))
        val restored = db.inventoryValuationDao().findByIdempotencyKey("ROOM18-BACKUP-ROUNDTRIP-ENTRY")
        assertNotNull(restored)
        assertEquals(valuationId, restored!!.id)
        assertEquals("100", restored.valueDelta)
        assertEquals(item.id, restored.sourceInvoiceItemId)
    }
    @Test
    fun test_backup_restore_rejects_cross_product_and_self_referencing_valuation_links() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون پیوند دفتر", type = "تأمین‌کننده")
        )
        val sourceProductId = repository.saveProduct(
            Product(name = "کالای مبدأ دفتر", code = "VAL-SOURCE-01", purchasePrice = 100L)
        )
        val otherProductId = repository.saveProduct(
            Product(name = "کالای متفاوت دفتر", code = "VAL-OTHER-01", purchasePrice = 200L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "VAL-LINK-RESTORE-01",
                type = "خرید",
                customerId = supplierId,
                subtotal = 100L,
                finalTotal = 100L,
                remainingBalance = 100L,
                status = "قطعی",
                dateShamsi = "1405/10/01"
            ),
            listOf(
                InvoiceItem(
                    productId = sourceProductId,
                    productName = "کالای مبدأ دفتر",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 100L,
                    purchaseLineNetValueExact = "100",
                    purchaseUnitCostExact = "100",
                    costSnapshotStatus = "VERIFIED"
                )
            )
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(invoiceId)!!.items.single()
        val valuationId = db.inventoryValuationDao().insert(
            InventoryValuationEntry(
                idempotencyKey = "VALUATION-LINK-RESTORE-01",
                productId = sourceProductId,
                sourceInvoiceId = invoiceId,
                sourceInvoiceItemId = sourceItem.id,
                entryType = "PURCHASE_RECEIPT",
                quantityDelta = "1",
                valueDelta = "100",
                costOfGoodsSoldDelta = "0",
                otherExpenseDelta = "0",
                resultingQuantity = "1",
                resultingValue = "100",
                createdAt = 1_800_000_000_000L,
                valuationStatus = "VERIFIED"
            )
        )

        val crossProductBackup = JSONObject(BackupHelper.createBackupJson(repository))
        val crossProductRow = crossProductBackup.getJSONArray("inventory_valuation_entries")
            .getJSONObject(0)
        crossProductRow.put("productId", otherProductId)

        val crossProductDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            assertFalse(
                BackupHelper.restoreBackupFromJson(crossProductBackup.toString(), BusinessRepository(crossProductDb))
            )
            assertTrue(crossProductDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(crossProductDb.inventoryValuationDao().getAllDirect().isEmpty())
        } finally {
            crossProductDb.close()
        }

        val selfReversalBackup = JSONObject(BackupHelper.createBackupJson(repository))
        selfReversalBackup.getJSONArray("inventory_valuation_entries")
            .getJSONObject(0)
            .put("reversesEntryId", valuationId)

        val selfReversalDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            assertFalse(
                BackupHelper.restoreBackupFromJson(selfReversalBackup.toString(), BusinessRepository(selfReversalDb))
            )
            assertTrue(selfReversalDb.productDao().getAllProductsDirect().isEmpty())
            assertTrue(selfReversalDb.inventoryValuationDao().getAllDirect().isEmpty())
        } finally {
            selfReversalDb.close()
        }
    }

    @Test
    fun test_backup_restore_rejects_changed_payload_for_existing_valuation_idempotency_key() = runBlocking {
        val supplierId = repository.saveCustomer(
            Customer(name = "تأمین‌کننده آزمون کلید دفتر", type = "تأمین‌کننده")
        )
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون کلید دفتر", code = "VAL-KEY-01", purchasePrice = 100L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "VAL-KEY-RESTORE-01",
                type = "خرید",
                customerId = supplierId,
                subtotal = 100L,
                finalTotal = 100L,
                remainingBalance = 100L,
                status = "قطعی",
                dateShamsi = "1405/10/02"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون کلید دفتر",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L,
                    purchaseUnitCost = 100L,
                    purchaseLineNetValueExact = "100",
                    purchaseUnitCostExact = "100",
                    costSnapshotStatus = "VERIFIED"
                )
            )
        )
        val item = repository.getInvoiceWithItemsDirect(invoiceId)!!.items.single()
        db.inventoryValuationDao().insert(
            InventoryValuationEntry(
                idempotencyKey = "VALUATION-KEY-CONFLICT-01",
                productId = productId,
                sourceInvoiceId = invoiceId,
                sourceInvoiceItemId = item.id,
                entryType = "PURCHASE_RECEIPT",
                quantityDelta = "1",
                valueDelta = "100",
                costOfGoodsSoldDelta = "0",
                otherExpenseDelta = "0",
                resultingQuantity = "1",
                resultingValue = "100",
                createdAt = 1_800_000_100_000L,
                valuationStatus = "VERIFIED"
            )
        )

        val alteredBackup = JSONObject(BackupHelper.createBackupJson(repository))
        val alteredEntry = alteredBackup.getJSONArray("inventory_valuation_entries").getJSONObject(0)
        alteredEntry.put("id", alteredEntry.getLong("id") + 10_000L)
        alteredEntry.put("valueDelta", "101")

        assertFalse(BackupHelper.restoreBackupFromJson(alteredBackup.toString(), repository))
        val persisted = db.inventoryValuationDao()
            .findByIdempotencyKey("VALUATION-KEY-CONFLICT-01")
        assertNotNull(persisted)
        assertEquals("100", persisted!!.valueDelta)
        assertEquals(1, db.inventoryValuationDao().getAllDirect().count {
            it.idempotencyKey == "VALUATION-KEY-CONFLICT-01"
        })
    }
    @Test
    fun test_purchase_exact_cost_snapshot_preserves_fractional_line_value() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای بهای دقیق کسری", code = "EXACT-COST-FRACTION-01", purchasePrice = 0L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "EXACT-COST-FRACTION-01",
                type = "خرید",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای بهای دقیق کسری",
                    quantity = 3.0,
                    unitPrice = 34L,
                    discount = 2L,
                    totalPrice = 100L
                )
            )
        )

        val savedItem = repository.getInvoiceWithItemsDirect(invoiceId)!!.items.single()
        // The legacy moving-average field remains rounded for compatibility,
        // while the exact snapshot preserves the full line acquisition value.
        assertEquals(33L, savedItem.purchaseUnitCost)
        assertEquals("100", savedItem.purchaseLineNetValueExact)
        assertEquals("33.333333333333", savedItem.purchaseUnitCostExact)
        assertEquals("VERIFIED", savedItem.costSnapshotStatus)
        assertEquals(33L, db.stockDao().getAllMovementsDirect()
            .single { it.referenceInvoiceNumber == "EXACT-COST-FRACTION-01" }.unitPrice)
    }

    @Test
    fun test_finalized_invoice_with_valuation_history_keeps_source_rows_immutable() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون ردیف تغییرناپذیر", code = "VAL-IMMUTABLE-ITEM-01", purchasePrice = 0L)
        )
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "VAL-IMMUTABLE-ITEM-01",
                type = "خرید",
                subtotal = 100L,
                finalTotal = 100L,
                status = "قطعی"
            ),
            listOf(
                InvoiceItem(
                    productId = productId,
                    productName = "کالای آزمون ردیف تغییرناپذیر",
                    quantity = 1.0,
                    unitPrice = 100L,
                    totalPrice = 100L
                )
            )
        )
        val originalInvoice = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val originalItem = originalInvoice.items.single()
        val valuationId = db.inventoryValuationDao().insert(
            InventoryValuationEntry(
                idempotencyKey = "IMMUTABLE-SOURCE-ITEM-01",
                productId = productId,
                sourceInvoiceId = invoiceId,
                sourceInvoiceItemId = originalItem.id,
                entryType = "PURCHASE_RECEIPT",
                quantityDelta = "1",
                valueDelta = "100",
                costOfGoodsSoldDelta = "0",
                otherExpenseDelta = "0",
                resultingQuantity = "1",
                resultingValue = "100",
                createdAt = 1_800_002_000_000L,
                valuationStatus = "VERIFIED"
            )
        )

        // A header-only edit may proceed, but must retain the exact source item row.
        assertEquals(
            invoiceId,
            repository.saveInvoiceWithItems(
                originalInvoice.invoice.copy(notes = "ویرایش توضیحات بدون تغییر انبار"),
                originalInvoice.items
            )
        )
        val afterHeaderEdit = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals("ویرایش توضیحات بدون تغییر انبار", afterHeaderEdit.invoice.notes)
        assertEquals(originalItem, afterHeaderEdit.items.single())
        assertEquals(valuationId, db.inventoryValuationDao()
            .findByIdempotencyKey("IMMUTABLE-SOURCE-ITEM-01")!!.id)

        // Changing an item under an immutable valuation event must fail before
        // deleting or replacing the row referenced by the journal.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.saveInvoiceWithItems(
                    afterHeaderEdit.invoice.copy(subtotal = 200L, finalTotal = 200L),
                    listOf(afterHeaderEdit.items.single().copy(quantity = 2.0, totalPrice = 200L))
                )
            }
        }
        val afterRejectedEdit = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(originalItem, afterRejectedEdit.items.single())
        assertEquals("ویرایش توضیحات بدون تغییر انبار", afterRejectedEdit.invoice.notes)
        assertEquals(valuationId, db.inventoryValuationDao()
            .findByIdempotencyKey("IMMUTABLE-SOURCE-ITEM-01")!!.id)
    }

    @Test
    fun test_backup_restore_accepts_multiple_partial_reversals_of_one_valuation_event() = runBlocking {
        val productId = repository.saveProduct(
            Product(name = "کالای آزمون برگشت جزئی", code = "VAL-PARTIAL-REV-01", purchasePrice = 100L)
        )
        val originalId = db.inventoryValuationDao().insert(
            InventoryValuationEntry(
                idempotencyKey = "PARTIAL-REV-ORIGINAL",
                productId = productId,
                entryType = "SALE_ISSUE",
                quantityDelta = "-1",
                valueDelta = "-100",
                costOfGoodsSoldDelta = "100",
                otherExpenseDelta = "0",
                resultingQuantity = "0",
                resultingValue = "0",
                createdAt = 1_800_001_000_000L,
                valuationStatus = "VERIFIED"
            )
        )
        db.inventoryValuationDao().insert(
            InventoryValuationEntry(
                idempotencyKey = "PARTIAL-REV-FIRST",
                productId = productId,
                entryType = "SALES_RETURN",
                quantityDelta = "0.4",
                valueDelta = "40",
                costOfGoodsSoldDelta = "-40",
                otherExpenseDelta = "0",
                resultingQuantity = "0.4",
                resultingValue = "40",
                createdAt = 1_800_001_001_000L,
                reversesEntryId = originalId,
                valuationStatus = "VERIFIED"
            )
        )
        db.inventoryValuationDao().insert(
            InventoryValuationEntry(
                idempotencyKey = "PARTIAL-REV-SECOND",
                productId = productId,
                entryType = "SALES_RETURN",
                quantityDelta = "0.6",
                valueDelta = "60",
                costOfGoodsSoldDelta = "-60",
                otherExpenseDelta = "0",
                resultingQuantity = "1",
                resultingValue = "100",
                createdAt = 1_800_001_002_000L,
                reversesEntryId = originalId,
                valuationStatus = "VERIFIED"
            )
        )

        val backupJson = BackupHelper.createBackupJson(repository)
        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            assertTrue(
                "Backup restore must preserve multiple partial reversals linked to one original event",
                BackupHelper.restoreBackupFromJson(backupJson, BusinessRepository(restoredDb))
            )
            val restoredEntries = restoredDb.inventoryValuationDao().getAllDirect()
            assertEquals(3, restoredEntries.size)
            assertEquals(
                2,
                restoredEntries.count { it.reversesEntryId == restoredEntries.single { e -> e.idempotencyKey == "PARTIAL-REV-ORIGINAL" }.id }
            )
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun test_editing_purchase_archives_valued_line_and_appends_exact_journal_reversal() = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده آزمون نسخه تاریخی", type = "تأمین‌کننده"))
        val productId = repository.saveProduct(Product(name = "کالای آزمون نسخه تاریخی", purchasePrice = 100L, currentStock = 2.0))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-HISTORY-REVISION-20",
                type = "خرید", customerId = supplierId, customerName = "تأمین‌کننده آزمون نسخه تاریخی",
                subtotal = 400L, finalTotal = 400L, remainingBalance = 400L, status = "قطعی"
            ),
            listOf(InvoiceItem(
                productId = productId, productName = "کالای آزمون نسخه تاریخی", quantity = 4.0,
                unitPrice = 100L, totalPrice = 400L, purchaseUnitCost = 100L
            ))
        )
        val original = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val originalItem = original.items.single()
        val originalValuation = db.inventoryValuationDao().getForSourceInvoiceDirect(invoiceId)
            .single { it.entryType == "PURCHASE_RECEIPT" }

        repository.saveInvoiceWithItems(
            original.invoice.copy(subtotal = 300L, finalTotal = 300L, remainingBalance = 300L, notes = "تغییر مقدار با حفظ نسخه تاریخی"),
            listOf(originalItem.copy(quantity = 3.0, totalPrice = 300L))
        )

        val edited = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val allRows = db.invoiceDao().getAllInvoiceItemsDirect().filter { it.invoiceId == invoiceId }
        val archivedRow = allRows.single { it.id == originalItem.id }
        val currentRow = edited.items.single()
        assertFalse(archivedRow.isCurrent)
        assertTrue(currentRow.isCurrent)
        assertNotEquals(originalItem.id, currentRow.id)
        assertEquals(2, allRows.size)
        assertEquals(5.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)

        val reversal = db.inventoryValuationDao().getForSourceInvoiceDirect(invoiceId).single {
            it.entryType == "INVOICE_EFFECT_REVERSAL" && it.reversesEntryId == originalValuation.id
        }
        assertEquals(originalItem.id, reversal.sourceInvoiceItemId)
        assertEquals(0, java.math.BigDecimal("5").compareTo(
            db.inventoryValuationDao().getLatestForProductDirect(productId)!!.resultingQuantity.toBigDecimal()
        ))
    }

    @Test
    fun test_editing_sale_price_keeps_valuation_line_identity_when_stock_effect_is_unchanged() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون تغییر قیمت فروش"))
        val productId = repository.saveProduct(Product(name = "کالای تغییر قیمت فروش", purchasePrice = 40L, salePrice = 100L, currentStock = 5.0))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-PRICE-ONLY-REVISION-20",
                type = "فروش", customerId = customerId, customerName = "مشتری آزمون تغییر قیمت فروش",
                subtotal = 100L, finalTotal = 100L, remainingBalance = 100L, status = "قطعی"
            ),
            listOf(InvoiceItem(
                productId = productId, productName = "کالای تغییر قیمت فروش", quantity = 1.0,
                unitPrice = 100L, totalPrice = 100L, purchaseUnitCost = 40L
            ))
        )
        val before = repository.getInvoiceWithItemsDirect(invoiceId)!!
        val originalItemId = before.items.single().id
        val valuationBefore = db.inventoryValuationDao().getForSourceInvoiceDirect(invoiceId)

        repository.saveInvoiceWithItems(
            before.invoice.copy(subtotal = 120L, finalTotal = 120L, remainingBalance = 120L),
            listOf(before.items.single().copy(unitPrice = 120L, totalPrice = 120L))
        )

        val after = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(originalItemId, after.items.single().id)
        assertEquals(120L, after.items.single().unitPrice)
        assertEquals(4.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)
        assertEquals(valuationBefore, db.inventoryValuationDao().getForSourceInvoiceDirect(invoiceId))
    }

    @Test
    fun test_backup_semantic_validation_accepts_invoice_effect_reversal_of_a_return_event() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون زنجیره برگشت"))
        val productId = repository.saveProduct(Product(name = "کالای آزمون زنجیره برگشت", purchasePrice = 40L, currentStock = 5.0))
        val sourceSaleId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-SOURCE-RETURN-REVERSAL-20",
                type = "فروش", customerId = customerId, customerName = "مشتری آزمون زنجیره برگشت",
                subtotal = 100L, finalTotal = 100L, remainingBalance = 100L, status = "قطعی"
            ),
            listOf(InvoiceItem(productId = productId, productName = "کالای آزمون زنجیره برگشت", quantity = 1.0, unitPrice = 100L, totalPrice = 100L, purchaseUnitCost = 40L))
        )
        val sourceItem = repository.getInvoiceWithItemsDirect(sourceSaleId)!!.items.single()
        val returnId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SALE-RETURN-REVERSAL-20",
                type = "برگشت_فروش", customerId = customerId, customerName = "مشتری آزمون زنجیره برگشت",
                subtotal = 100L, finalTotal = 100L, remainingBalance = 100L, sourceInvoiceId = sourceSaleId, status = "قطعی"
            ),
            listOf(InvoiceItem(productId = productId, productName = "کالای آزمون زنجیره برگشت", quantity = 1.0, unitPrice = 100L, totalPrice = 100L, sourceInvoiceItemId = sourceItem.id))
        )
        val returnInvoice = repository.getInvoiceWithItemsDirect(returnId)!!
        repository.saveInvoiceWithItems(
            returnInvoice.invoice.copy(
                subtotal = 50L,
                finalTotal = 50L,
                remainingBalance = 50L,
                notes = "تغییر مقدار برگشت با حفظ رویداد تاریخی"
            ),
            listOf(returnInvoice.items.single().copy(quantity = 0.5, totalPrice = 50L))
        )

        val backupJson = BackupHelper.createBackupJson(repository)
        val root = JSONObject(backupJson)
        val valuationRows = root.getJSONArray("inventory_valuation_entries")
        val inverseEvent = (0 until valuationRows.length())
            .map { valuationRows.getJSONObject(it) }
            .single { it.optString("entryType") == "INVOICE_EFFECT_REVERSAL" }
        val sourceReturnEvent = (0 until valuationRows.length())
            .map { valuationRows.getJSONObject(it) }
            .single { it.optLong("id") == inverseEvent.getLong("reversesEntryId") }
        assertEquals(sourceReturnEvent.getLong("id"), inverseEvent.getLong("reversesEntryId"))
        assertEquals(sourceReturnEvent.getLong("sourceInvoiceId"), inverseEvent.getLong("sourceInvoiceId"))
        assertEquals(sourceReturnEvent.getLong("sourceInvoiceItemId"), inverseEvent.getLong("sourceInvoiceItemId"))
        assertEquals(4.5, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)

        val restoredDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val restoredRepository = BusinessRepository(restoredDb)
            assertTrue(BackupHelper.restoreBackupFromJson(backupJson, restoredRepository))
            val restoredRows = restoredDb.invoiceDao().getAllInvoiceItemsDirect()
                .filter { it.invoiceId == returnId }
            assertEquals(2, restoredRows.size)
            assertEquals(1, restoredRows.count { it.isCurrent })
            assertEquals(1, restoredRows.count { !it.isCurrent })
            val restoredJournal = restoredDb.inventoryValuationDao().getForSourceInvoiceDirect(returnId)
            assertEquals(1, restoredJournal.count { it.entryType == "INVOICE_EFFECT_REVERSAL" })
        } finally {
            restoredDb.close()
        }
    }

    @Test
    fun test_finalized_purchase_return_blocks_edits_to_its_source_purchase_invoice() = runBlocking {
        val supplierId = repository.saveCustomer(Customer(name = "تأمین‌کننده آزمون قفل برگشت خرید", type = "تأمین‌کننده"))
        val productId = repository.saveProduct(Product(name = "کالای آزمون قفل برگشت خرید", purchasePrice = 80L))
        val sourcePurchaseId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-SOURCE-RETURN-GUARD-20",
                type = "خرید", customerId = supplierId, customerName = "تأمین‌کننده آزمون قفل برگشت خرید",
                subtotal = 200L, finalTotal = 200L, remainingBalance = 200L, status = "قطعی"
            ),
            listOf(InvoiceItem(productId = productId, productName = "کالای آزمون قفل برگشت خرید", quantity = 2.0, unitPrice = 100L, totalPrice = 200L))
        )
        val sourcePurchase = repository.getInvoiceWithItemsDirect(sourcePurchaseId)!!
        val sourceItem = sourcePurchase.items.single()
        repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "PURCHASE-RETURN-SOURCE-GUARD-20",
                type = "برگشت_خرید", customerId = supplierId, customerName = "تأمین‌کننده آزمون قفل برگشت خرید",
                subtotal = 100L, finalTotal = 100L, remainingBalance = 100L,
                sourceInvoiceId = sourcePurchaseId, status = "قطعی"
            ),
            listOf(InvoiceItem(
                productId = productId, productName = "کالای آزمون قفل برگشت خرید", quantity = 1.0,
                unitPrice = 100L, totalPrice = 100L, sourceInvoiceItemId = sourceItem.id
            ))
        )

        val editResult = runCatching {
            repository.saveInvoiceWithItems(
                sourcePurchase.invoice.copy(notes = "تغییر شرح پس از برگشت قطعی"),
                sourcePurchase.items
            )
        }
        assertTrue(editResult.isFailure)
        assertTrue(editResult.exceptionOrNull() is IllegalArgumentException)
        assertEquals(1.0, db.productDao().getProductByIdDirect(productId)!!.currentStock, 0.000001)
    }

    @Test
    fun test_non_inventory_service_invoice_edit_without_valuation_keeps_item_identity() = runBlocking {
        val customerId = repository.saveCustomer(Customer(name = "مشتری آزمون فاکتور خدمات"))
        val serviceId = repository.saveProduct(Product(name = "خدمت آزمون تغییر قیمت", isService = true))
        val invoiceId = repository.saveInvoiceWithItems(
            Invoice(
                invoiceNumber = "SERVICE-PRICE-ONLY-IDENTITY-20",
                type = "فروش", customerId = customerId, customerName = "مشتری آزمون فاکتور خدمات",
                subtotal = 100L, finalTotal = 100L, remainingBalance = 100L, status = "قطعی"
            ),
            listOf(InvoiceItem(productId = serviceId, productName = "خدمت آزمون تغییر قیمت", quantity = 1.0, unitPrice = 100L, totalPrice = 100L))
        )
        val before = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertTrue(db.inventoryValuationDao().getForSourceInvoiceDirect(invoiceId).isEmpty())
        val originalItemId = before.items.single().id

        repository.saveInvoiceWithItems(
            before.invoice.copy(subtotal = 120L, finalTotal = 120L, remainingBalance = 120L),
            listOf(before.items.single().copy(unitPrice = 120L, totalPrice = 120L))
        )

        val after = repository.getInvoiceWithItemsDirect(invoiceId)!!
        assertEquals(originalItemId, after.items.single().id)
        assertEquals(120L, after.items.single().unitPrice)
        assertTrue(db.inventoryValuationDao().getForSourceInvoiceDirect(invoiceId).isEmpty())
    }

}
