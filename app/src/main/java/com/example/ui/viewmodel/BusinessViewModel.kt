package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.*
import com.example.data.repository.totalCostFromUnitSnapshot
import com.example.data.repository.BusinessRepository
import com.example.data.repository.MovingAverageCosting
import com.example.util.BackupHelper
import com.example.util.BiometricAvailability
import com.example.util.PersianDateHelper
import com.example.util.CurrencyFormatter
import com.example.util.SecurityHelper
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar
import java.io.File

enum class ScreenTab(val title: String) {
    DASHBOARD("داشبورد"),
    INVOICES("فاکتورها"),
    PRODUCTS("کالا و انبار"),
    CUSTOMERS("طرف‌های حساب"),
    ACCOUNTING("حسابداری"),
    REPORTS("گزارش‌ها"),
    NOTES("یادداشت‌ها"),
    LOANS("وام‌ها"),
    HISTORY("تاریخچه"),
    SETTINGS("تنظیمات")
}

enum class DateFilter(val title: String) {
    TODAY("امروز"),
    THIS_WEEK("این هفته"),
    THIS_MONTH("این ماه"),
    THIS_YEAR("امسال"),
    ALL("همه زمان‌ها"),
    CUSTOM("بازه دلخواه")
}

internal fun sumFinancialAmounts(amounts: Iterable<Long>): Long =
    amounts.fold(0L, Math::addExact)

internal fun dashboardMetricsSafely(calculate: () -> DashboardMetrics): DashboardMetrics = try {
    calculate()
} catch (_: ArithmeticException) {
    DashboardMetrics(calculationError = "محدوده محاسبات مالی از ظرفیت عددی مجاز خارج شده است؛ اطلاعات مالی را بررسی کنید.")
} catch (_: IllegalArgumentException) {
    DashboardMetrics(calculationError = "یکی از مقادیر مالی یا موجودی نامعتبر است؛ اطلاعات ثبت‌شده را بررسی کنید.")
}

internal fun invoiceNetAmountBeforeTax(invoice: Invoice): Long {
    val hasBreakdown = invoice.subtotal != 0L ||
        invoice.discountAmount != 0L ||
        invoice.taxAmount != 0L
    return if (hasBreakdown) {
        Math.subtractExact(invoice.subtotal, invoice.discountAmount).coerceAtLeast(0L)
    } else {
        // Older/manual records may not contain the subtotal breakdown.
        invoice.finalTotal
    }
}

internal fun calculateNetSalesAndPurchases(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>
): Pair<Long, Long> {
    // A sales document with no item rows can be a legacy receipt-only record.
    // It represents settlement history, not newly earned sales revenue or inventory purchases.
    val itemizedInvoiceIds = invoiceItems.mapTo(HashSet()) { it.invoiceId }
    var netSales = 0L
    var netPurchases = 0L
    invoices.filter { it.status == "قطعی" && it.id in itemizedInvoiceIds }.forEach { invoice ->
        val netAmount = invoiceNetAmountBeforeTax(invoice)
        when (invoice.type) {
            "فروش" -> netSales = Math.addExact(netSales, netAmount)
            "برگشت_فروش" -> netSales = Math.subtractExact(netSales, netAmount)
            "خرید" -> netPurchases = Math.addExact(netPurchases, netAmount)
            "برگشت_خرید" -> netPurchases = Math.subtractExact(netPurchases, netAmount)
        }
    }
    return netSales to netPurchases
}

internal data class ProductStockShortage(
    val productName: String,
    val unit: String,
    val requestedQuantity: Double,
    val availableQuantity: Double
)

internal fun calculateStockShortages(
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    previouslySavedItems: List<InvoiceItem> = emptyList()
): List<ProductStockShortage> {
    val productsById = products.associateBy { it.id }
    val previousQuantities = previouslySavedItems.groupBy { it.productId }
        .mapValues { (_, rows) -> MovingAverageCosting.sumQuantities(rows.map { it.quantity }) }

    return invoiceItems.groupBy { it.productId }.mapNotNull { (productId, rows) ->
        val product = productsById[productId] ?: return@mapNotNull null
        if (product.isService) return@mapNotNull null
        val requested = MovingAverageCosting.sumQuantities(rows.map { it.quantity })
        val available = product.currentStock + (previousQuantities[productId] ?: 0.0)
        require(available.isFinite()) { "محاسبه موجودی قابل دسترس از محدوده عددی معتبر خارج است." }
        if (requested > available + 1e-9) {
            ProductStockShortage(product.name, product.unit, requested, available)
        } else null
    }
}

internal fun calculateNetProfit(grossProfit: Long, totalExpenses: Long, otherIncome: Long): Long =
    Math.subtractExact(Math.addExact(grossProfit, otherIncome), totalExpenses)

internal fun calculateCostOfGoodsSold(totalSales: Long, grossProfit: Long): Long =
    Math.subtractExact(totalSales, grossProfit)

internal fun matchesCustomPersianDateRange(timestamp: Long, startDate: String, endDate: String): Boolean {
    val start = runCatching { PersianDateHelper.normalizeAndValidateDate(startDate) }.getOrNull() ?: return false
    val end = runCatching { PersianDateHelper.normalizeAndValidateDate(endDate) }.getOrNull() ?: return false
    if (start > end) return false
    val date = PersianDateHelper.formatTimestampToPersian(timestamp)
    return date >= start && date <= end
}

internal data class InvoiceGrossProfit(
    val invoiceId: Long,
    val invoiceNumber: String,
    val timestamp: Long,
    val type: String,
    /** Signed revenue: sales are positive and sales returns are negative. */
    val netRevenue: Long,
    /** Signed COGS: sales are positive and sales returns reverse the cost. Null means incomplete. */
    val costOfGoodsSold: Long?,
    /** Null means at least one line has no trustworthy historical cost. */
    val grossProfit: Long?,
    val unknownCostLineCount: Int
)

internal data class GrossProfitCalculation(
    /** Sum of complete invoice margins only; not a final profit if any invoice is incomplete. */
    val knownAmount: Long,
    val isComplete: Boolean,
    val unknownCostLineCount: Int
)

internal fun calculateInvoiceGrossProfits(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>
): List<InvoiceGrossProfit> {
    val itemsByInvoice = invoiceItems.groupBy { it.invoiceId }
    return invoices.asSequence()
        .filter {
            it.status == "قطعی" &&
                it.type in listOf("فروش", "برگشت_فروش") &&
                !itemsByInvoice[it.id].isNullOrEmpty()
        }
        .map { invoice ->
            var knownCost = 0L
            var unknownCostLineCount = 0
            itemsByInvoice[invoice.id].orEmpty().forEach { item ->
                // Prefer exact finalized COGS; legacy rows may use only their stored historical unit cost.
                if (!item.quantity.isFinite() || item.quantity <= 0.0) {
                    unknownCostLineCount++
                } else if (item.recognizedCostKnown) {
                    val recognizedCost = item.recognizedCost
                    if (recognizedCost == null || recognizedCost < 0L) {
                        unknownCostLineCount++
                    } else {
                        knownCost = Math.addExact(knownCost, recognizedCost)
                    }
                } else {
                    val unitCost = item.purchaseUnitCost
                    if (unitCost == null || unitCost < 0L) {
                        unknownCostLineCount++
                    } else {
                        val extendedCost = try {
                            totalCostFromUnitSnapshot(unitCost, item.quantity)
                        } catch (_: ArithmeticException) {
                            null
                        }
                        if (extendedCost == null) {
                            unknownCostLineCount++
                        } else {
                            knownCost = Math.addExact(knownCost, extendedCost)
                        }
                    }
                }
            }
            val isReturn = invoice.type == "برگشت_فروش"
            val signedRevenue = Math.multiplyExact(invoiceNetAmountBeforeTax(invoice), if (isReturn) -1L else 1L)
            val signedCost = if (isReturn) -knownCost else knownCost
            val complete = unknownCostLineCount == 0
            InvoiceGrossProfit(
                invoiceId = invoice.id,
                invoiceNumber = invoice.invoiceNumber,
                timestamp = invoice.timestamp,
                type = invoice.type,
                netRevenue = signedRevenue,
                costOfGoodsSold = signedCost.takeIf { complete },
                grossProfit = if (complete) Math.subtractExact(signedRevenue, signedCost) else null,
                unknownCostLineCount = unknownCostLineCount
            )
        }
        .sortedWith(compareByDescending<InvoiceGrossProfit> { it.timestamp }.thenByDescending { it.invoiceId })
        .toList()
}

internal fun calculateGrossProfit(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>
): GrossProfitCalculation {
    val invoiceProfits = calculateInvoiceGrossProfits(invoices, invoiceItems)
    val unknownCostLineCount = invoiceProfits.sumOf { it.unknownCostLineCount }
    val knownProfit = invoiceProfits.fold(0L) { total, invoice ->
        invoice.grossProfit?.let { Math.addExact(total, it) } ?: total
    }
    return GrossProfitCalculation(
        knownAmount = knownProfit,
        isComplete = unknownCostLineCount == 0,
        unknownCostLineCount = unknownCostLineCount
    )
}
internal data class InventoryValuation(
    val netBookValue: Long,
    val unknownCostProductCount: Int
)

internal fun calculateInventoryValuation(
    products: List<Product>,
    balances: List<InventoryCostBalance>
): InventoryValuation {
    val balancesByProduct = balances.associateBy { it.productId }
    var netBookValue = 0L
    var unknownCostProductCount = 0
    products.filterNot { it.isService }.forEach { product ->
        val balance = balancesByProduct[product.id]
        if (balance == null) {
            if (kotlin.math.abs(product.currentStock) > 1e-8) {
                // Legacy stock without a cost ledger must remain unvalued, not priced
                // using the mutable purchase-price field on the product card.
                unknownCostProductCount++
            }
            return@forEach
        }
        netBookValue = Math.addExact(netBookValue, balance.inventoryValue)
        if (balance.unknownQuantity > 1e-8 ||
            (balance.shortageQuantity > 1e-8 && !balance.hasKnownUnitCost)
        ) {
            unknownCostProductCount++
        }
    }
    return InventoryValuation(netBookValue, unknownCostProductCount)
}

data class DashboardMetrics(
    val totalSales: Long = 0L,
    val totalPurchases: Long = 0L,
    val totalExpenses: Long = 0L,
    val totalOtherIncome: Long = 0L,
    val grossProfit: Long = 0L,
    val netProfit: Long = 0L,
    val profitIsComplete: Boolean = true,
    val unknownCostLineCount: Int = 0,
    val totalCashAndBank: Long = 0L,
    val totalReceivables: Long = 0L, // مطالبات از مشتریان
    val totalPayables: Long = 0L,    // بدهی به تأمین‌کنندگان
    val inventoryValue: Long = 0L,   // ارزش خالص دفتر بهای موجودی
    val unknownCostProductCount: Int = 0,
    val lowStockCount: Int = 0,
    val unpaidInvoiceCount: Int = 0,
    val pendingChequeCount: Int = 0,
    val pendingChequesAmount: Long = 0L,
    val calculationError: String? = null
)

class BusinessViewModel(application: Application) : AndroidViewModel(application) {

    private val database = AppDatabase.getDatabase(application)
    val repository = BusinessRepository(database)

    // Current Active Tab
    private val _currentTab = MutableStateFlow(ScreenTab.DASHBOARD)
    val currentTab: StateFlow<ScreenTab> = _currentTab.asStateFlow()

    fun selectTab(tab: ScreenTab) {
        _currentTab.value = tab
    }

    // Date Filter for Dashboard and Reports
    private val _dateFilter = MutableStateFlow(DateFilter.THIS_MONTH)
    val dateFilter: StateFlow<DateFilter> = _dateFilter.asStateFlow()

    fun setDateFilter(filter: DateFilter) {
        _dateFilter.value = filter
    }

    private val _customDateStart = MutableStateFlow(PersianDateHelper.getTodayPersianString())
    val customDateStart: StateFlow<String> = _customDateStart.asStateFlow()
    private val _customDateEnd = MutableStateFlow(PersianDateHelper.getTodayPersianString())
    val customDateEnd: StateFlow<String> = _customDateEnd.asStateFlow()

    fun setCustomDateStart(value: String) { _customDateStart.value = value }
    fun setCustomDateEnd(value: String) { _customDateEnd.value = value }

    // App Security Lock
    private val _isUnlocked = MutableStateFlow(true)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _isSetupRequired = MutableStateFlow(false)
    val isSetupRequired: StateFlow<Boolean> = _isSetupRequired.asStateFlow()

    // Dialog / Modal States
    private val _previewInvoice = MutableStateFlow<InvoiceWithItems?>(null)
    val previewInvoice: StateFlow<InvoiceWithItems?> = _previewInvoice.asStateFlow()

    private val _editingInvoice = MutableStateFlow<InvoiceWithItems?>(null)
    val editingInvoice: StateFlow<InvoiceWithItems?> = _editingInvoice.asStateFlow()

    private val _editingCustomer = MutableStateFlow<Customer?>(null)
    val editingCustomer: StateFlow<Customer?> = _editingCustomer.asStateFlow()

    private val _editingProduct = MutableStateFlow<Product?>(null)
    val editingProduct: StateFlow<Product?> = _editingProduct.asStateFlow()

    private val _stockAdjustProduct = MutableStateFlow<Product?>(null)
    val stockAdjustProduct: StateFlow<Product?> = _stockAdjustProduct.asStateFlow()

    private val _showCreateInvoice = MutableStateFlow(false)
    val showCreateInvoice: StateFlow<Boolean> = _showCreateInvoice.asStateFlow()

    private val _createInvoiceType = MutableStateFlow("فروش")
    val createInvoiceType: StateFlow<String> = _createInvoiceType.asStateFlow()

    private val _showTransactionDialog = MutableStateFlow(false)
    val showTransactionDialog: StateFlow<Boolean> = _showTransactionDialog.asStateFlow()

    private val _transactionDialogType = MutableStateFlow("هزینه")
    val transactionDialogType: StateFlow<String> = _transactionDialogType.asStateFlow()

    private val _showTransferDialog = MutableStateFlow(false)
    val showTransferDialog: StateFlow<Boolean> = _showTransferDialog.asStateFlow()

    // Cheque & Bank Account Dialog States
    private val _editingCheque = MutableStateFlow<Cheque?>(null)
    val editingCheque: StateFlow<Cheque?> = _editingCheque.asStateFlow()

    private val _clearingCheque = MutableStateFlow<Cheque?>(null)
    val clearingCheque: StateFlow<Cheque?> = _clearingCheque.asStateFlow()

    private val _bouncingCheque = MutableStateFlow<Cheque?>(null)
    val bouncingCheque: StateFlow<Cheque?> = _bouncingCheque.asStateFlow()

    private val _editingAccount = MutableStateFlow<BankAccount?>(null)
    val editingAccount: StateFlow<BankAccount?> = _editingAccount.asStateFlow()

    private val _editingChequeBook = MutableStateFlow<ChequeBook?>(null)
    val editingChequeBook: StateFlow<ChequeBook?> = _editingChequeBook.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    // Database Flows
    val customers = repository.allCustomers.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val products = repository.allProducts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val inventoryCostBalances = repository.allInventoryCostBalances.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val lowStockProducts = repository.lowStockProducts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val invoices = repository.allInvoices.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val invoiceItems = repository.allInvoiceItems.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val recentInvoices = repository.recentInvoices.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val unpaidInvoices = repository.unpaidInvoices.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val transactions = repository.allTransactions.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val recentTransactions = repository.recentTransactions.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val accounts = repository.allAccounts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val activeAccounts = repository.activeAccounts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val settings = repository.businessSettings.stateIn(viewModelScope, SharingStarted.Lazily, BusinessSettings())
    val stockMovements = repository.allStockMovements.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val cheques = repository.allCheques.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val receivableCheques = repository.receivableCheques.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val payableCheques = repository.payableCheques.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val pendingCheques = repository.pendingCheques.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val pendingChequeCount = repository.pendingChequeCount.stateIn(viewModelScope, SharingStarted.Lazily, 0)
    val totalPendingAmount = repository.totalPendingAmount.map { it ?: 0L }.stateIn(viewModelScope, SharingStarted.Lazily, 0L)
    val pendingPayableCheques = repository.pendingPayableCheques.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val pendingPayableChequeCount = repository.pendingPayableChequeCount.stateIn(viewModelScope, SharingStarted.Lazily, 0)
    val totalPendingPayableAmount = repository.totalPendingPayableAmount.map { it ?: 0L }.stateIn(viewModelScope, SharingStarted.Lazily, 0L)
    val chequeBooks = repository.allChequeBooks.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val activeChequeBooks = repository.activeChequeBooks.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val notes = repository.allNotes.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val allNotes = notes
    val pendingNotes = repository.pendingNotes.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val loans = repository.allLoans.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val loanInstallments = repository.allLoanInstallments.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val auditLogs = repository.recentAuditLogs.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    data class EntryReminder(val title: String, val message: String, val privateMode: Boolean = false)
    val entryReminders: StateFlow<List<EntryReminder>> = combine(loans, loanInstallments, notes) { loanList, installmentList, noteList ->
        val now = System.currentTimeMillis()
        val reminderDates = (0..3).map { days ->
            val dayCalendar = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, days) }
            normalizeReminderDate(PersianDateHelper.formatTimestampToPersian(dayCalendar.timeInMillis))
        }.toSet()
        val loanById = loanList.associateBy { it.id }
        val result = mutableListOf<EntryReminder>()
        installmentList.filter { !it.isPaid && normalizeReminderDate(it.dueDateShamsi) in reminderDates }
            .forEach { item ->
                val loan = loanById[item.loanId]
                if (loan != null) {
                    val currency = settings.value?.currency ?: "تومان"
                    result.add(EntryReminder("یادآوری قسط وام", "بانک: ${loan.bankName}\nوام: ${loan.loanName}\nتاریخ قسط: ${PersianDateHelper.toPersianDigits(item.dueDateShamsi)}\nمبلغ: ${CurrencyFormatter.formatAmount(item.amount, currency)}", false))
                }
            }
        val today = normalizeReminderDate(PersianDateHelper.getTodayPersianString())
        noteList.filter { !it.isDone && normalizeReminderDate(it.dueDateShamsi) == today }
            .forEach { note ->
                result.add(if (note.isPrivateReminder) EntryReminder("یادآوری یادداشت شما", "برای مشاهده یادداشت به دفتر یادداشت مراجعه کنید.", true)
                    else EntryReminder(note.title.ifBlank { "یادآوری یادداشت" }, note.content.ifBlank { "یادآوری یادداشت شما" }, false))
            }
        result
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private fun normalizeReminderDate(value: String): String {
        val normalized = PersianDateHelper.toEnglishDigits(value.trim()).replace('-', '/').replace('.', '/')
        val parts = normalized.split('/')
        if (parts.size != 3) return normalized
        val year = parts[0].toIntOrNull() ?: return normalized
        val month = parts[1].toIntOrNull() ?: return normalized
        val day = parts[2].toIntOrNull() ?: return normalized
        return String.format(java.util.Locale.US, "%04d/%02d/%02d", year, month, day)
    }

    private fun isValidShamsiReminderDate(value: String): Boolean {
        val parts = normalizeReminderDate(value).split('/')
        if (parts.size != 3) return false
        val year = parts[0].toIntOrNull() ?: return false
        val month = parts[1].toIntOrNull() ?: return false
        val day = parts[2].toIntOrNull() ?: return false
        return year in 1300..1500 && PersianDateHelper.isValidPersianDate(year, month, day)
    }

    init {
        viewModelScope.launch {
            settings.collect { s ->
                if (s != null) {
                    val hasCredentials = s.passwordHash.isNotBlank() || s.pinCode.isNotBlank()
                    if (!s.isSecuritySetupCompleted && !hasCredentials) {
                        _isSetupRequired.value = true
                        _isUnlocked.value = false
                    } else if (s.isPinLockEnabled) {
                        _isSetupRequired.value = false
                        _isUnlocked.value = false
                    } else {
                        _isSetupRequired.value = false
                        _isUnlocked.value = true
                    }
                }
            }
        }
    }

    fun unlockApp(password: String): Pair<Boolean, String?> {
        if (SecurityHelper.isLockedOut()) {
            val sec = SecurityHelper.getRemainingLockoutSeconds()
            return false to "به دلیل تلاش‌های ناموفق مکرر، ورود مسدود است. لطفاً $sec ثانیه دیگر شکیبا باشید."
        }
        val s = settings.value ?: return false to "تنظیمات در دسترس نیست."
        val isValid = SecurityHelper.verifyPassword(password, s.passwordHash, s.pinCode)
        return if (isValid) {
            SecurityHelper.recordSuccessfulAttempt()
            if (s.passwordHash.isBlank() && s.pinCode.isNotBlank()) {
                val newHash = SecurityHelper.hashPassword(password)
                viewModelScope.launch {
                    repository.updateSettings(s.copy(passwordHash = newHash, pinCode = "", isSecuritySetupCompleted = true))
                }
            }
            _isUnlocked.value = true
            true to null
        } else {
            val lockout = SecurityHelper.recordFailedAttempt()
            if (lockout > 0) {
                false to "تعداد دفعات اشتباه بیش از حد مجاز. ورود برای ۳۰ ثانیه مسدود شد."
            } else {
                val left = 5 - SecurityHelper.getFailedAttempts()
                false to "رمز عبور اشتباه است ($left تلاش باقیمانده)."
            }
        }
    }

    fun unlockWithBiometric(): Boolean {
        SecurityHelper.recordSuccessfulAttempt()
        _isUnlocked.value = true
        return true
    }

    fun setupInitialPassword(password: String, confirm: String): Pair<Boolean, String> {
        if (password.length !in 4..6) {
            return false to "طول رمز عبور باید بین ۴ تا ۶ رقم باشد."
        }
        if (password != confirm) {
            return false to "رمز عبور با تکرار آن یکسان نیست."
        }
        val hash = SecurityHelper.hashPassword(password)
        val s = settings.value ?: BusinessSettings()
        viewModelScope.launch {
            repository.updateSettings(s.copy(
                isSecuritySetupCompleted = true,
                isPinLockEnabled = true,
                passwordHash = hash,
                pinCode = ""
            ))
            _isSetupRequired.value = false
            _isUnlocked.value = true
        }
        return true to "رمز عبور با موفقیت تنظیم شد."
    }

    fun changePassword(oldPass: String, newPass: String, confirm: String): Pair<Boolean, String> {
        val s = settings.value ?: return false to "تنظیمات در دسترس نیست."
        val isOldValid = SecurityHelper.verifyPassword(oldPass, s.passwordHash, s.pinCode)
        if (!isOldValid) {
            return false to "رمز عبور فعلی نادرست است."
        }
        if (newPass.length !in 4..6) {
            return false to "طول رمز جدید باید بین ۴ تا ۶ رقم باشد."
        }
        if (newPass != confirm) {
            return false to "رمز جدید با تکرار آن یکسان نیست."
        }
        val hash = SecurityHelper.hashPassword(newPass)
        viewModelScope.launch {
            repository.updateSettings(s.copy(passwordHash = hash, pinCode = ""))
            _statusMessage.value = "رمز عبور با موفقیت تغییر یافت."
        }
        return true to "رمز عبور با موفقیت تغییر یافت."
    }

    fun setBiometricEnabled(enabled: Boolean, authPass: String): Pair<Boolean, String> {
        val s = settings.value ?: return false to "تنظیمات در دسترس نیست."
        val isValid = SecurityHelper.verifyPassword(authPass, s.passwordHash, s.pinCode)
        if (!isValid) {
            return false to "رمز عبور فعلی نادرست است."
        }
        if (enabled) {
            val availability = SecurityHelper.checkBiometricAvailability(getApplication())
            if (availability is BiometricAvailability.Unavailable) {
                return false to availability.reasonFa
            }
        }
        viewModelScope.launch {
            repository.updateSettings(s.copy(isBiometricEnabled = enabled))
            _statusMessage.value = if (enabled) "ورود با اثر انگشت فعال شد." else "ورود با اثر انگشت غیرفعال شد."
        }
        return true to (if (enabled) "ورود با اثر انگشت فعال شد." else "ورود با اثر انگشت غیرفعال شد.")
    }

    fun togglePinLockEnabled(enabled: Boolean, authPass: String): Pair<Boolean, String> {
        val s = settings.value ?: return false to "تنظیمات در دسترس نیست."
        val isValid = SecurityHelper.verifyPassword(authPass, s.passwordHash, s.pinCode)
        if (!isValid) {
            return false to "رمز عبور فعلی نادرست است."
        }
        viewModelScope.launch {
            repository.updateSettings(s.copy(isPinLockEnabled = enabled))
            _statusMessage.value = if (enabled) "قفل برنامه فعال شد." else "قفل برنامه غیرفعال شد."
        }
        return true to (if (enabled) "قفل برنامه فعال شد." else "قفل برنامه غیرفعال شد.")
    }

    fun lockApp() {
        val s = settings.value
        if (s != null && s.isPinLockEnabled) {
            _isUnlocked.value = false
        }
    }

    // Computed Dashboard Metrics based on DateFilter
    val dashboardMetrics: StateFlow<DashboardMetrics> = combine(
        combine(invoices, transactions) { inv, tx -> Pair(inv, tx) },
        combine(customers, products, repository.allInventoryCostBalances) { cust, prod, balances -> Triple(cust, prod, balances) },
        accounts,
        cheques,
        combine(repository.allInvoiceItems, combine(dateFilter, customDateStart, customDateEnd) { filter, start, end -> Triple(filter, start, end) }) { items, filterState -> items to filterState }
    ) { (invList, txList), (custList, prodList, costBalances), accList, chList, (allItemList, filterState) ->
        dashboardMetricsSafely {
        val (filter, customStart, customEnd) = filterState
        val now = System.currentTimeMillis()
        val filteredInvoices = invList.filter { inv ->
            when (filter) {
                DateFilter.TODAY -> PersianDateHelper.isToday(inv.timestamp)
                DateFilter.THIS_WEEK -> now >= inv.timestamp && now - inv.timestamp <= 7L * 24L * 60L * 60L * 1000L
                DateFilter.THIS_MONTH -> PersianDateHelper.isThisMonth(inv.timestamp)
                DateFilter.THIS_YEAR -> PersianDateHelper.isThisYear(inv.timestamp)
                DateFilter.ALL -> true
                DateFilter.CUSTOM -> matchesCustomPersianDateRange(inv.timestamp, customStart, customEnd)
            }
        }

        val filteredTransactions = txList.filter { tx ->
            when (filter) {
                DateFilter.TODAY -> PersianDateHelper.isToday(tx.timestamp)
                DateFilter.THIS_WEEK -> now >= tx.timestamp && now - tx.timestamp <= 7L * 24L * 60L * 60L * 1000L
                DateFilter.THIS_MONTH -> PersianDateHelper.isThisMonth(tx.timestamp)
                DateFilter.THIS_YEAR -> PersianDateHelper.isThisYear(tx.timestamp)
                DateFilter.ALL -> true
                DateFilter.CUSTOM -> matchesCustomPersianDateRange(tx.timestamp, customStart, customEnd)
            }
        }

        val filteredInvoiceIds = filteredInvoices.mapTo(HashSet()) { it.id }
        val filteredItems = allItemList.filter { it.invoiceId in filteredInvoiceIds }
        val (totalSales, totalPurchases) = calculateNetSalesAndPurchases(filteredInvoices, filteredItems)
        val grossProfitCalculation = calculateGrossProfit(filteredInvoices, filteredItems)
        val totalGrossProfit = grossProfitCalculation.knownAmount

        var totalExpenses = 0L
        var totalOtherIncome = 0L
        for (tx in filteredTransactions) {
            when (tx.type) {
                "هزینه" -> totalExpenses = Math.addExact(totalExpenses, tx.amount)
                "درآمد_متفرقه" -> totalOtherIncome = Math.addExact(totalOtherIncome, tx.amount)
            }
        }

        val netProfit = calculateNetProfit(totalGrossProfit, totalExpenses, totalOtherIncome)
        val totalCashAndBank = sumFinancialAmounts(accList.map { it.currentBalance })

        // Receivables: sum of positive customer balance
        val totalReceivables = sumFinancialAmounts(custList.asSequence().map { it.currentBalance }.filter { it > 0L }.asIterable())
        // Payables: sum of negative customer balance
        val totalPayables = sumFinancialAmounts(custList.asSequence().map { it.currentBalance }.filter { it < 0L }.map { Math.negateExact(it) }.asIterable())

        val inventoryValuation = calculateInventoryValuation(prodList, costBalances)

        val lowStockCount = prodList.count { it.isLowStock }
        val unpaidCount = invList.count { it.status == "قطعی" && it.remainingBalance > 0 }

        val pendingCh = chList.filter {
            it.type == ChequeType.RECEIVABLE && it.status == ChequeStatus.PENDING
        }
        val pendingChequeCount = pendingCh.size
        val pendingChequesAmount = sumFinancialAmounts(pendingCh.map { it.amount })

        DashboardMetrics(
            totalSales = totalSales,
            totalPurchases = totalPurchases,
            totalExpenses = totalExpenses,
            totalOtherIncome = totalOtherIncome,
            grossProfit = totalGrossProfit,
            netProfit = netProfit,
            profitIsComplete = grossProfitCalculation.isComplete,
            unknownCostLineCount = grossProfitCalculation.unknownCostLineCount,
            totalCashAndBank = totalCashAndBank,
            totalReceivables = totalReceivables,
            totalPayables = totalPayables,
            inventoryValue = inventoryValuation.netBookValue,
            unknownCostProductCount = inventoryValuation.unknownCostProductCount,
            lowStockCount = lowStockCount,
            unpaidInvoiceCount = unpaidCount,
            pendingChequeCount = pendingChequeCount,
            pendingChequesAmount = pendingChequesAmount
        )
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, DashboardMetrics())

    fun recordAuditEvent(action: String, entityType: String, entityId: Long?, description: String) {
        viewModelScope.launch { repository.recordAudit(action, entityType, entityId, description, PersianDateHelper.getTodayPersianString()) }
    }

    // --- Actions ---

    fun openCreateInvoice(type: String = "فروش") {
        _editingInvoice.value = null
        _createInvoiceType.value = type
        _showCreateInvoice.value = true
    }

    fun openEditInvoice(invoiceId: Long) {
        viewModelScope.launch {
            val data = repository.getInvoiceWithItemsDirect(invoiceId)
            _editingInvoice.value = data
            _createInvoiceType.value = data?.invoice?.type ?: "فروش"
            _previewInvoice.value = null
            _showCreateInvoice.value = true
        }
    }

    fun closeCreateInvoice() {
        _editingInvoice.value = null
        _showCreateInvoice.value = false
    }

    fun openInvoicePreview(invoiceId: Long) {
        viewModelScope.launch {
            val data = repository.getInvoiceWithItemsDirect(invoiceId)
            _previewInvoice.value = data
        }
    }

    fun closeInvoicePreview() {
        _previewInvoice.value = null
    }

    fun cancelInvoice(invoice: Invoice) {
        viewModelScope.launch {
            try {
                repository.cancelInvoice(invoice)
                _statusMessage.value = "فاکتور شماره ${invoice.invoiceNumber} با موفقیت باطل شد."
                _previewInvoice.value = null
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ابطال فاکتور."
            }
        }
    }

    // Customer Dialog
    fun openCustomerDialog(customer: Customer? = null) {
        _editingCustomer.value = customer ?: Customer()
    }

    fun closeCustomerDialog() {
        _editingCustomer.value = null
    }

    fun saveCustomer(customer: Customer) {
        viewModelScope.launch {
            repository.saveCustomer(customer)
            _statusMessage.value = "اطلاعات با موفقیت ذخیره شد."
            closeCustomerDialog()
        }
    }

    fun deleteCustomer(customer: Customer) {
        viewModelScope.launch {
            try {
                repository.deleteCustomer(customer)
                _statusMessage.value = "طرف حساب حذف شد."
                closeCustomerDialog()
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "حذف طرف حساب انجام نشد."
            }
        }
    }

    // Product Dialog
    fun openProductDialog(product: Product? = null) {
        _editingProduct.value = product ?: Product()
    }

    fun closeProductDialog() {
        _editingProduct.value = null
    }

    fun saveProduct(product: Product) {
        viewModelScope.launch {
            try {
                repository.saveProduct(product)
                _statusMessage.value = "اطلاعات کالا ذخیره شد."
                closeProductDialog()
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "ذخیره اطلاعات کالا انجام نشد."
            }
        }
    }

    fun deleteProduct(product: Product) {
        viewModelScope.launch {
            try {
                repository.deleteProduct(product)
                _statusMessage.value = "کالا حذف شد."
                closeProductDialog()
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "حذف کالا انجام نشد."
            }
        }
    }

    // Stock Adjustment Dialog
    fun openStockAdjustDialog(product: Product) {
        _stockAdjustProduct.value = product
    }

    fun closeStockAdjustDialog() {
        _stockAdjustProduct.value = null
    }

    fun recordStockAdjustment(quantityDelta: Double, type: String, reason: String) {
        val prod = _stockAdjustProduct.value ?: return
        viewModelScope.launch {
            repository.recordManualStockAdjustment(prod.id, quantityDelta, type, reason)
            _statusMessage.value = "موجودی انبار به‌روزرسانی شد."
            closeStockAdjustDialog()
        }
    }

    // Transaction Dialog
    fun openTransactionDialog(type: String = "هزینه") {
        _transactionDialogType.value = type
        _showTransactionDialog.value = true
    }

    fun closeTransactionDialog() {
        _showTransactionDialog.value = false
    }

    fun saveTransaction(tx: FinancialTransaction) {
        viewModelScope.launch {
            try {
                repository.recordTransaction(tx)
                _statusMessage.value = "تراکنش مالی ثبت گردید."
                closeTransactionDialog()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ثبت تراکنش مالی."
            }
        }
    }

    // Account Transfer
    fun openTransferDialog() {
        _showTransferDialog.value = true
    }

    fun closeTransferDialog() {
        _showTransferDialog.value = false
    }

    fun transferBetweenAccounts(fromId: Long, toId: Long, amount: Long, description: String) {
        viewModelScope.launch {
            try {
                repository.transferBetweenAccounts(fromId, toId, amount, description)
                _statusMessage.value = "انتقال وجه بین حساب‌ها با موفقیت انجام شد."
                closeTransferDialog()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در انتقال وجه بین حساب‌ها."
            }
        }
    }

    // Cheque Operations
    fun openChequeDialog(cheque: Cheque? = null, defaultType: String = ChequeType.RECEIVABLE) {
        _editingCheque.value = cheque ?: Cheque(
            chequeNumber = "",
            amount = 0L,
            bankName = "",
            type = defaultType,
            dueDateShamsi = PersianDateHelper.getTodayPersianString()
        )
    }

    fun closeChequeDialog() {
        _editingCheque.value = null
    }

    fun saveCheque(cheque: Cheque) {
        viewModelScope.launch {
            try {
                repository.saveCheque(cheque)
                _statusMessage.value = if (cheque.type == ChequeType.PAYABLE) "اطلاعات چک پرداختی ذخیره شد." else "اطلاعات چک دریافتی ذخیره شد."
                closeChequeDialog()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ذخیره چک."
            }
        }
    }

    fun spendReceivableChequeForExpense(
        cheque: Cheque,
        category: String,
        dateShamsi: String,
        recipientName: String = "",
        notes: String = ""
    ) {
        viewModelScope.launch {
            try {
                repository.spendReceivableChequeForExpense(
                    cheque.id, category, dateShamsi, recipientName, notes
                )
                _statusMessage.value = "هزینه با چک دریافتی ثبت شد و چک در سوابق «خرج‌شده» قرار گرفت."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "ثبت هزینه با چک دریافتی انجام نشد."
            }
        }
    }

    fun transferReceivableCheque(cheque: Cheque, recipientName: String, dateShamsi: String, notes: String = "") {
        viewModelScope.launch {
            try {
                if (!isValidShamsiReminderDate(dateShamsi)) {
                    _statusMessage.value = "تاریخ واگذاری را به شکل شمسی سال/ماه/روز وارد کنید."
                    return@launch
                }
                repository.transferReceivableCheque(cheque.id, recipientName, dateShamsi, notes)
                _statusMessage.value = "چک با موفقیت به $recipientName واگذار شد و در سوابق حفظ گردید."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "واگذاری چک انجام نشد."
            }
        }
    }

    fun deleteCheque(cheque: Cheque) {
        viewModelScope.launch {
            try {
                repository.deleteCheque(cheque)
                _statusMessage.value = "چک حذف شد."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "امکان حذف این چک وجود ندارد."
            }
        }
    }

    fun openClearChequeDialog(cheque: Cheque) {
        _clearingCheque.value = cheque
    }

    fun closeClearChequeDialog() {
        _clearingCheque.value = null
    }

    fun clearCheque(chequeId: Long, bankAccountId: Long, clearDateShamsi: String = PersianDateHelper.getTodayPersianString()) {
        viewModelScope.launch {
            try {
                val ch = _clearingCheque.value
                val isPayable = ch?.type == ChequeType.PAYABLE
                repository.clearCheque(chequeId, bankAccountId, clearDateShamsi)
                _statusMessage.value = if (isPayable) "چک پرداختی با موفقیت وصول و از حساب کسر شد." else "چک دریافتی با موفقیت وصول و به حساب واریز شد."
                closeClearChequeDialog()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در وصول چک."
            }
        }
    }

    fun openBounceChequeDialog(cheque: Cheque) {
        _bouncingCheque.value = cheque
    }

    fun closeBounceChequeDialog() {
        _bouncingCheque.value = null
    }

    fun bounceCheque(chequeId: Long, reason: String) {
        viewModelScope.launch {
            try {
                repository.bounceCheque(chequeId, reason)
                _statusMessage.value = "وضعیت چک به برگشتی تغییر یافت."
                closeBounceChequeDialog()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ثبت برگشت چک."
            }
        }
    }

    fun voidCheque(chequeId: Long, reason: String) {
        viewModelScope.launch {
            try {
                repository.voidCheque(chequeId, reason)
                _statusMessage.value = "چک با موفقیت باطل شد."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ابطال چک."
            }
        }
    }

    fun voidChequeBookLeaf(chequeBookId: Long, leafNumber: Long) {
        viewModelScope.launch {
            try {
                repository.voidChequeBookLeaf(
                    chequeBookId = chequeBookId,
                    leafNumber = leafNumber,
                    reason = "ابطال برگ سفید از بخش گردش چک‌ها"
                )
                _statusMessage.value = "برگ شماره ${PersianDateHelper.toPersianDigits(leafNumber.toString())} باطل شد؛ موجودی حساب‌ها تغییری نکرد."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ابطال برگ دسته‌چک."
            }
        }
    }

    fun refundCheque(chequeId: Long, reason: String) {
        viewModelScope.launch {
            try {
                repository.refundCheque(chequeId, reason)
                _statusMessage.value = "چک با موفقیت مسترد شد."
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در استرداد چک."
            }
        }
    }

    // Account editing
    fun openAccountDialog(account: BankAccount? = null) {
        _editingAccount.value = account ?: BankAccount(title = "", type = "بانک")
    }

    fun closeAccountDialog() {
        _editingAccount.value = null
    }

    fun saveAccount(account: BankAccount) {
        viewModelScope.launch {
            repository.saveAccount(account)
            _statusMessage.value = "حساب بانکی / صندوق ذخیره شد."
            closeAccountDialog()
        }
    }

    fun deleteAccount(account: BankAccount) {
        viewModelScope.launch {
            try {
                repository.deleteAccount(account)
                _statusMessage.value = "حساب حذف گردید."
                closeAccountDialog()
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "حذف حساب انجام نشد."
            }
        }
    }

    fun toggleAccountActiveStatus(account: BankAccount) {
        viewModelScope.launch {
            val newStatus = !account.isActive
            repository.setAccountActiveStatus(account.id, newStatus)
            _statusMessage.value = if (newStatus) "حساب «${account.title}» فعال شد." else "حساب «${account.title}» غیرفعال شد."
        }
    }

    fun setAccountActiveStatus(accountId: Long, isActive: Boolean) {
        viewModelScope.launch {
            repository.setAccountActiveStatus(accountId, isActive)
            _statusMessage.value = if (isActive) "حساب فعال شد." else "حساب غیرفعال شد."
        }
    }

    fun updateSettings(newSettings: BusinessSettings) {
        viewModelScope.launch {
            repository.updateSettings(newSettings)
            _statusMessage.value = "تنظیمات کسب‌وکار ذخیره شد."
        }
    }

    // Backup & Restore
    fun exportBackup(onExported: (File) -> Unit) {
        viewModelScope.launch {
            val json = BackupHelper.createBackupJson(repository)
            val file = BackupHelper.exportBackupFile(getApplication(), json)
            onExported(file)
            _statusMessage.value = "فایل پشتیبان با موفقیت ایجاد شد."
        }
    }

    fun restoreBackup(jsonString: String) {
        viewModelScope.launch {
            val success = BackupHelper.restoreBackupFromJson(jsonString, repository)
            if (success) {
                repository.recordAudit("بازیابی پشتیبان", "پشتیبان", null, "اطلاعات از فایل پشتیبان بازیابی شد", PersianDateHelper.getTodayPersianString())
                _statusMessage.value = "اطلاعات نسخه پشتیبان با موفقیت بازیابی شد."
            } else {
                _statusMessage.value = "خطا در خواندن فایل پشتیبان."
            }
        }
    }

    // ChequeBook Operations
    fun openChequeBookDialog(book: ChequeBook? = null) {
        _editingChequeBook.value = book ?: ChequeBook(
            bankTitle = "",
            seriesNumber = "",
            startNumber = 1L,
            endNumber = 50L,
            totalLeaves = 50,
            issueDateShamsi = PersianDateHelper.getTodayPersianString()
        )
    }

    fun closeChequeBookDialog() {
        _editingChequeBook.value = null
    }

    fun saveChequeBook(book: ChequeBook) {
        viewModelScope.launch {
            try {
                repository.saveChequeBook(book)
                _statusMessage.value = "اطلاعات دسته‌چک با موفقیت ذخیره شد."
                closeChequeBookDialog()
            } catch (e: Exception) {
                _statusMessage.value = e.message ?: "خطا در ذخیره دسته‌چک."
            }
        }
    }

    fun deleteChequeBook(book: ChequeBook) {
        viewModelScope.launch {
            try {
                repository.deleteChequeBook(book)
                _statusMessage.value = "دسته‌چک حذف شد."
                closeChequeBookDialog()
            } catch (e: IllegalArgumentException) {
                _statusMessage.value = e.message ?: "حذف دسته‌چک امکان‌پذیر نیست."
            } catch (e: Exception) {
                _statusMessage.value = "خطا در حذف دسته‌چک؛ اطلاعات تغییری نکرد."
            }
        }
    }

    // Loan management and auditable operations
    fun saveLoan(loan: Loan) {
        viewModelScope.launch {
            runCatching {
                repository.saveLoan(loan.copy(createdDateShamsi = loan.createdDateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }))
            }.onSuccess {
                _statusMessage.value = "اطلاعات وام ذخیره شد."
            }.onFailure { error ->
                _statusMessage.value = error.message ?: "ذخیره اطلاعات وام انجام نشد."
            }
        }
    }

    fun deleteLoan(loan: Loan) {
        viewModelScope.launch {
            runCatching {
                repository.deleteLoan(loan)
            }.onSuccess {
                _statusMessage.value = "وام حذف شد."
            }.onFailure { error ->
                _statusMessage.value = error.message ?: "حذف وام انجام نشد؛ سوابق مالی حفظ شدند."
            }
        }
    }

    fun addLoanInstallment(loanId: Long, dueDateShamsi: String, amount: Long, notes: String = "") {
        viewModelScope.launch {
            if (!isValidShamsiReminderDate(dueDateShamsi) || amount <= 0L) { _statusMessage.value = "تاریخ شمسی را به شکل سال/ماه/روز و مبلغ معتبر وارد کنید."; return@launch }
            runCatching {
                repository.addLoanInstallment(LoanInstallment(loanId = loanId, dueDateShamsi = dueDateShamsi.trim(), amount = amount, notes = notes.trim()))
            }.onSuccess {
                _statusMessage.value = "قسط ثبت شد."
            }.onFailure { error ->
                _statusMessage.value = error.message ?: "ثبت قسط انجام نشد."
            }
        }
    }

    fun saveLoanInstallment(item: LoanInstallment) {
        viewModelScope.launch {
            if (!isValidShamsiReminderDate(item.dueDateShamsi) || item.amount <= 0L) { _statusMessage.value = "تاریخ شمسی و مبلغ قسط معتبر نیست."; return@launch }
            runCatching {
                repository.updateLoanInstallment(item)
            }.onSuccess {
                _statusMessage.value = "قسط ویرایش شد."
            }.onFailure { error ->
                _statusMessage.value = error.message ?: "ویرایش قسط انجام نشد؛ سابقه پرداخت حفظ شد."
            }
        }
    }

    fun setLoanInstallmentPaid(item: LoanInstallment, paid: Boolean) {
        viewModelScope.launch {
            runCatching {
                repository.setLoanInstallmentPaid(item, paid)
            }.onSuccess {
                _statusMessage.value = if (paid) "قسط به‌عنوان پرداخت‌شده ثبت شد." else "وضعیت پرداخت قسط اصلاح شد."
            }.onFailure { error ->
                _statusMessage.value = error.message ?: "تغییر وضعیت پرداخت قسط انجام نشد."
            }
        }
    }

    fun deleteLoanInstallment(item: LoanInstallment) {
        viewModelScope.launch {
            runCatching {
                repository.deleteLoanInstallment(item.id)
            }.onSuccess {
                _statusMessage.value = "قسط حذف شد."
            }.onFailure { error ->
                _statusMessage.value = error.message ?: "حذف قسط انجام نشد؛ سابقه پرداخت حفظ شد."
            }
        }
    }

    // Note Operations
    fun saveNote(note: Note) {
        viewModelScope.launch {
            if (note.dueDateShamsi.isNotBlank() && !isValidShamsiReminderDate(note.dueDateShamsi)) {
                _statusMessage.value = "تاریخ یادآوری باید به شکل شمسی سال/ماه/روز معتبر باشد."
                return@launch
            }
            repository.saveNote(note)
            _statusMessage.value = "یادداشت با موفقیت ذخیره شد."
        }
    }

    fun deleteNote(note: Note) {
        viewModelScope.launch {
            repository.deleteNote(note)
            _statusMessage.value = "یادداشت حذف شد."
        }
    }

    fun toggleNoteStatus(note: Note) {
        viewModelScope.launch {
            repository.setNoteStatus(note.id, !note.isDone)
        }
    }

    fun toggleNotePinned(note: Note) {
        viewModelScope.launch {
            repository.setNotePinned(note.id, !note.isPinned)
        }
    }
}
