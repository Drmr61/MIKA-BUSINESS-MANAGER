package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.*
import com.example.util.PersianDateHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull

class BusinessRepository(private val database: AppDatabase) {

    private val customerDao = database.customerDao()
    private val productDao = database.productDao()
    private val invoiceDao = database.invoiceDao()
    private val stockDao = database.stockDao()
    private val transactionDao = database.transactionDao()
    private val accountAndSettingsDao = database.accountAndSettingsDao()
    private val chequeDao = database.chequeDao()
    private val chequeBookDao = database.chequeBookDao()
    private val noteDao = database.noteDao()
    private val loanDao = database.loanDao()
    private val auditLogDao = database.auditLogDao()

    // --- Flows for UI ---
    val allCustomers: Flow<List<Customer>> = customerDao.getAllCustomers()
    val allProducts: Flow<List<Product>> = productDao.getAllProducts()
    val lowStockProducts: Flow<List<Product>> = productDao.getLowStockProducts()
    val allInvoices: Flow<List<Invoice>> = invoiceDao.getAllInvoices()
    val recentInvoices: Flow<List<Invoice>> = invoiceDao.getRecentInvoices(10)
    val unpaidInvoices: Flow<List<Invoice>> = invoiceDao.getUnpaidInvoices()
    val allTransactions: Flow<List<FinancialTransaction>> = transactionDao.getAllTransactions()
    val recentTransactions: Flow<List<FinancialTransaction>> = transactionDao.getRecentTransactions(10)
    val allAccounts: Flow<List<BankAccount>> = accountAndSettingsDao.getAllAccounts()
    val activeAccounts: Flow<List<BankAccount>> = accountAndSettingsDao.getActiveAccounts()
    val allPayments: Flow<List<InvoicePayment>> = invoiceDao.getAllInvoicePayments()
    val businessSettings: Flow<BusinessSettings?> = accountAndSettingsDao.getSettings()
    val allStockMovements: Flow<List<StockMovement>> = stockDao.getAllMovements()
    val allCheques: Flow<List<Cheque>> = chequeDao.getAllCheques()
    val receivableCheques: Flow<List<Cheque>> = chequeDao.getChequesByType(ChequeType.RECEIVABLE)
    val payableCheques: Flow<List<Cheque>> = chequeDao.getChequesByType(ChequeType.PAYABLE)
    val pendingCheques: Flow<List<Cheque>> = chequeDao.getPendingChequesByType(ChequeType.RECEIVABLE)
    val pendingChequeCount: Flow<Int> = chequeDao.getPendingChequeCountByType(ChequeType.RECEIVABLE)
    val totalPendingAmount: Flow<Long?> = chequeDao.getTotalPendingAmountByType(ChequeType.RECEIVABLE)
    val pendingPayableCheques: Flow<List<Cheque>> = chequeDao.getPendingChequesByType(ChequeType.PAYABLE)
    val pendingPayableChequeCount: Flow<Int> = chequeDao.getPendingChequeCountByType(ChequeType.PAYABLE)
    val totalPendingPayableAmount: Flow<Long?> = chequeDao.getTotalPendingAmountByType(ChequeType.PAYABLE)
    val allChequeBooks: Flow<List<ChequeBook>> = chequeBookDao.getAllChequeBooks()
    val activeChequeBooks: Flow<List<ChequeBook>> = chequeBookDao.getActiveChequeBooks()
    val allNotes: Flow<List<Note>> = noteDao.getAllNotes()
    val pendingNotes: Flow<List<Note>> = noteDao.getPendingNotes()
    val allLoans: Flow<List<Loan>> = loanDao.getAllLoans()
    val allLoanInstallments: Flow<List<LoanInstallment>> = loanDao.getAllInstallments()
    val recentAuditLogs: Flow<List<AuditLog>> = auditLogDao.observeRecent()

    // --- Search ---
    fun searchCustomers(query: String): Flow<List<Customer>> = customerDao.searchCustomers(query)
    fun searchProducts(query: String): Flow<List<Product>> = productDao.searchProducts(query)
    fun getInvoicesByCustomer(customerId: Long): Flow<List<Invoice>> = invoiceDao.getInvoicesByCustomer(customerId)
    fun getTransactionsForCustomer(customerId: Long): Flow<List<FinancialTransaction>> =
        transactionDao.getTransactionsForCustomer(customerId)
    fun getItemsForInvoice(invoiceId: Long): Flow<List<InvoiceItem>> = invoiceDao.getItemsForInvoice(invoiceId)
    fun getMovementsForProduct(productId: Long): Flow<List<StockMovement>> = stockDao.getMovementsForProduct(productId)

    // --- Customers ---
    suspend fun saveCustomer(customer: Customer): Long {
        return if (customer.id == 0L) {
            customerDao.insertCustomer(customer)
        } else {
            customerDao.updateCustomer(customer)
            customer.id
        }
    }

    suspend fun deleteCustomer(customer: Customer) = database.withTransaction {
        val invoiceCount = invoiceDao.countInvoicesForCustomer(customer.id)
        val transactionCount = transactionDao.countTransactionsForCustomer(customer.id)
        val chequeCount = chequeDao.countChequesForCustomer(customer.id)
        require(invoiceCount == 0 && transactionCount == 0 && chequeCount == 0) {
            "این طرف حساب دارای سابقه مالی است (فاکتور: $invoiceCount، تراکنش: $transactionCount، چک: $chequeCount) و قابل حذف نیست. برای حفظ سوابق، آن را حذف نکنید."
        }
        customerDao.deleteCustomer(customer)
    }

    // --- Products ---
    suspend fun saveProduct(product: Product): Long {
        return if (product.id == 0L) {
            productDao.insertProduct(product)
        } else {
            productDao.updateProduct(product)
            product.id
        }
    }

    suspend fun deleteProduct(product: Product) = database.withTransaction {
        val invoiceItemCount = productDao.countInvoiceItemsForProduct(product.id)
        val movementCount = stockDao.countMovementsForProduct(product.id)
        require(invoiceItemCount == 0 && movementCount == 0) {
            "این کالا در سوابق فاکتور یا گردش انبار استفاده شده است (ردیف فاکتور: $invoiceItemCount، گردش انبار: $movementCount) و قابل حذف نیست."
        }
        productDao.deleteProduct(product)
    }

    // --- Accounts & Settings ---
    suspend fun saveAccount(account: BankAccount): Long {
        return if (account.id == 0L) {
            accountAndSettingsDao.insertAccount(account)
        } else {
            accountAndSettingsDao.updateAccount(account)
            account.id
        }
    }

    suspend fun deleteAccount(account: BankAccount) = database.withTransaction {
        val transactionCount = transactionDao.countTransactionsForAccount(account.id)
        val paymentCount = invoiceDao.countPaymentsForAccount(account.id)
        val chequeCount = chequeDao.countChequesForAccount(account.id)
        require(transactionCount == 0 && paymentCount == 0 && chequeCount == 0 && account.currentBalance == 0L) {
            "این حساب دارای سابقه یا مانده مالی است (تراکنش: $transactionCount، پرداخت فاکتور: $paymentCount، چک: $chequeCount، مانده: ${account.currentBalance}) و قابل حذف نیست. ابتدا آن را غیرفعال کنید."
        }
        accountAndSettingsDao.deleteAccount(account)
    }

    suspend fun updateSettings(settings: BusinessSettings) {
        accountAndSettingsDao.insertOrUpdateSettings(settings)
    }

    suspend fun getSettingsDirect(): BusinessSettings {
        return accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
    }

    // --- Invoice Number Generator ---
    suspend fun generateInvoiceNumber(type: String): String {
        var seq = invoiceDao.getInvoiceCountByType(type) + 1
        val today = PersianDateHelper.getTodayPersianDate()
        val yearShort = (today.year % 100).toString()
        val prefix = when (type) {
            "فروش" -> "ف"
            "خرید" -> "خ"
            "برگشت_فروش" -> "ب‌ف"
            "برگشت_خرید" -> "ب‌خ"
            else -> "ف"
        }
        var candidate = String.format(java.util.Locale.US, "%s-%s-%04d", prefix, yearShort, seq)
        while (invoiceDao.getInvoiceByNumberDirect(candidate) != null) {
            seq++
            candidate = String.format(java.util.Locale.US, "%s-%s-%04d", prefix, yearShort, seq)
        }
        return candidate
    }

    // --- Save Invoice with Atomic Transaction & Strict Stock Check ---
    suspend fun saveInvoiceWithItems(
        invoice: Invoice,
        items: List<InvoiceItem>,
        payments: List<InvoicePayment> = emptyList()
    ): Long = database.withTransaction {
        val settings = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()

        val preservedClearedChequeIds = mutableSetOf<Long>()
        val effectiveInvoiceNumber: String
        val invoiceId = if (invoice.id == 0L) {
            require(invoice.invoiceNumber.isNotBlank()) { "شماره فاکتور الزامی است." }
            val duplicateInvoice = invoiceDao.getInvoiceByNumberDirect(invoice.invoiceNumber)
            require(duplicateInvoice == null) { "شماره فاکتور ${invoice.invoiceNumber} قبلاً ثبت شده است." }
            effectiveInvoiceNumber = invoice.invoiceNumber
            // Strict stock check for brand new invoice
            if (invoice.type == "فروش" && invoice.status == "قطعی" && settings.preventNegativeStock) {
                for (item in items) {
                    val product = productDao.getProductByIdDirect(item.productId)
                    if (product != null && !product.isService) {
                        if (item.quantity > product.currentStock) {
                            throw IllegalArgumentException(
                                "موجودی کالای «${product.name}» کافی نیست. موجودی انبار: ${product.currentStock} ${product.unit} ولی مقدار درخواستی: ${item.quantity} ${product.unit} است."
                            )
                        }
                    }
                }
            }
            invoiceDao.insertInvoice(invoice)
        } else {
            val existingInvoice = invoiceDao.getInvoiceByIdDirect(invoice.id)
                ?: throw IllegalArgumentException("فاکتور موردنظر برای ویرایش یافت نشد.")
            require(existingInvoice.status != "باطل شده") { "فاکتور باطل‌شده قابل ویرایش مجدد نیست." }
            effectiveInvoiceNumber = existingInvoice.invoiceNumber

            if (existingInvoice.status == "قطعی") {
                val existingCheques = chequeDao.getChequesForInvoiceDirect(existingInvoice.invoiceNumber)
                val existingClearedById = existingCheques
                    .filter { it.status == ChequeStatus.CLEARED }
                    .associateBy { it.id }
                payments.forEach { p ->
                    val cid = p.chequeId
                    if (p.method == PaymentMethod.CHEQUE && cid != null) {
                        val existingCleared = existingClearedById[cid]
                        if (existingCleared != null &&
                            existingCleared.amount == p.amount &&
                            existingCleared.chequeNumber == p.trackingNumber
                        ) {
                            preservedClearedChequeIds.add(cid)
                        }
                    }
                }
                // Safely and atomically reverse prior effects of this finalized invoice before applying new changes
                reverseFinalizedInvoiceEffects(
                    invoice = existingInvoice,
                    isCancel = false,
                    preservedChequeIds = preservedClearedChequeIds
                )
            } else {
                invoiceDao.deleteItemsForInvoice(existingInvoice.id)
                invoiceDao.deletePaymentsForInvoice(existingInvoice.id)
            }

            // Perform strict stock check on new items after old items are reversed
            if (invoice.type == "فروش" && invoice.status == "قطعی" && settings.preventNegativeStock) {
                for (item in items) {
                    val product = productDao.getProductByIdDirect(item.productId)
                    if (product != null && !product.isService) {
                        if (item.quantity > product.currentStock) {
                            throw IllegalArgumentException(
                                "موجودی کالای «${product.name}» کافی نیست. موجودی انبار: ${product.currentStock} ${product.unit} ولی مقدار درخواستی: ${item.quantity} ${product.unit} است."
                            )
                        }
                    }
                }
            }

            // Keep original ID and invoiceNumber intact
            invoiceDao.updateInvoice(invoice.copy(id = existingInvoice.id, invoiceNumber = effectiveInvoiceNumber))
            existingInvoice.id
        }

        val finalInvoice = invoice.copy(id = invoiceId, invoiceNumber = effectiveInvoiceNumber)
        val mappedItems = items.map { it.copy(invoiceId = invoiceId) }
        invoiceDao.insertInvoiceItems(mappedItems)

        val mappedPayments = payments.map { it.copy(invoiceId = invoiceId, invoiceNumber = effectiveInvoiceNumber) }
        val persistedPayments: List<InvoicePayment> = if (mappedPayments.isNotEmpty()) {
            val insertedIds = invoiceDao.insertInvoicePayments(mappedPayments)
            mappedPayments.mapIndexed { index, payment -> payment.copy(id = insertedIds[index]) }
        } else emptyList()

        // If the invoice is finalized ("قطعی"), apply changes to Stock, Customer Balance, Accounts, and Cheques
        if (finalInvoice.status == "قطعی") {
            applyFinalizedInvoiceEffects(
                invoice = finalInvoice,
                items = mappedItems,
                payments = persistedPayments,
                preservedClearedChequeIds = preservedClearedChequeIds
            )
        }

        invoiceId
    }

    private suspend fun applyFinalizedInvoiceEffects(
        invoice: Invoice,
        items: List<InvoiceItem>,
        payments: List<InvoicePayment>,
        preservedClearedChequeIds: Set<Long> = emptySet()
    ) {
        val isSale = invoice.type == "فروش"
        val isPurchase = invoice.type == "خرید"
        val isReturnSale = invoice.type == "برگشت_فروش"
        val isReturnPurchase = invoice.type == "برگشت_خرید"
        val isIncomingCash = isSale || isReturnPurchase

        require(invoice.paidAmount >= 0L && invoice.paidAmount <= invoice.finalTotal) {
            "مبلغ پرداخت‌شده فاکتور نمی‌تواند منفی یا بیشتر از مبلغ نهایی فاکتور باشد."
        }
        if (payments.isNotEmpty()) {
            require(payments.all { it.amount > 0L }) { "مبلغ هر ردیف پرداخت باید بزرگتر از صفر باشد." }
            require(payments.all { it.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER, PaymentMethod.CHEQUE) }) {
                "یکی از روش‌های پرداخت فاکتور معتبر نیست."
            }
            val paymentsTotal = payments.sumOf { it.amount }
            require(paymentsTotal == invoice.paidAmount) {
                "مجموع روش‌های پرداخت ($paymentsTotal) با مبلغ پرداخت‌شده فاکتور (${invoice.paidAmount}) برابر نیست."
            }
        }

        // 1. Update Inventory for each product
        for (item in items) {
            val product = productDao.getProductByIdDirect(item.productId)
            if (product != null && !product.isService) {
                val stockDelta = when {
                    isSale -> -item.quantity
                    isPurchase -> item.quantity
                    isReturnSale -> item.quantity
                    isReturnPurchase -> -item.quantity
                    else -> 0.0
                }
                val newStock = product.currentStock + stockDelta
                productDao.updateStock(product.id, newStock)

                val movementType = when {
                    isSale -> "خروج_فروش"
                    isPurchase -> "ورود_خرید"
                    isReturnSale -> "برگشت_فروش"
                    isReturnPurchase -> "برگشت_خرید"
                    else -> "تغییر_فاکتور"
                }

                stockDao.insertMovement(
                    StockMovement(
                        productId = product.id,
                        productName = product.name,
                        type = movementType,
                        quantity = stockDelta,
                        previousStock = product.currentStock,
                        newStock = newStock,
                        unitPrice = item.unitPrice,
                        referenceInvoiceNumber = invoice.invoiceNumber,
                        reason = "ثبت در فاکتور شماره ${invoice.invoiceNumber}",
                        timestamp = invoice.timestamp,
                        dateShamsi = invoice.dateShamsi
                    )
                )
            }
        }

        // 2. Update Customer / Supplier Account Balance
        if (invoice.customerId > 0) {
            val balanceDelta = when {
                isSale -> invoice.finalTotal - invoice.paidAmount // مثبت: افزایش بدهکاری مشتری (طلب ما)
                isPurchase -> -(invoice.finalTotal - invoice.paidAmount) // منفی: بدهی ما به تأمین‌کننده
                isReturnSale -> -invoice.finalTotal + invoice.paidAmount
                isReturnPurchase -> invoice.finalTotal - invoice.paidAmount
                else -> 0L
            }
            customerDao.adjustCustomerBalance(invoice.customerId, balanceDelta)
        }

        // 3. Multi-Payment Atomic Processing (Requirement #4 & #5)
        if (payments.isNotEmpty()) {
            for (payment in payments) {
                if (payment.amount <= 0) continue
                payment.bankAccountId?.let { accountId ->
                    val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                        ?: throw IllegalArgumentException("حساب انتخاب‌شده برای پرداخت یافت نشد.")
                    require(account.isActive) { "حساب غیرفعال برای پرداخت جدید قابل استفاده نیست: ${account.title}" }
                }

                when (payment.method) {
                    "نقدی" -> {
                        val accountTitle = payment.bankAccountId?.let { accId ->
                            accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                        } ?: "صندوق نقدی"

                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = when (invoice.type) { "فروش" -> "دریافت_از_مشتری"; "برگشت_خرید" -> "دریافت_از_تأمین_کننده"; "برگشت_فروش" -> "پرداخت_به_مشتری"; else -> "پرداخت_به_تأمین_کننده" },
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                bankAccountId = payment.bankAccountId,
                                bankAccountName = accountTitle,
                                category = "تسویه نقدی فاکتور ${invoice.invoiceNumber}",
                                paymentMethod = "نقدی",
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                description = "دریافت نقدی بابت فاکتور ${invoice.invoiceNumber}",
                                timestamp = invoice.timestamp,
                                dateShamsi = invoice.dateShamsi
                            )
                        )
                        payment.bankAccountId?.let { accId ->
                            val delta = if (isIncomingCash) payment.amount else -payment.amount
                            accountAndSettingsDao.adjustAccountBalance(accId, delta)
                        }
                    }
                    "کارتخوان" -> {
                        val accountTitle = payment.bankAccountId?.let { accId ->
                            accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                        } ?: "دستگاه کارتخوان"

                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = when (invoice.type) { "فروش" -> "دریافت_از_مشتری"; "برگشت_خرید" -> "دریافت_از_تأمین_کننده"; "برگشت_فروش" -> "پرداخت_به_مشتری"; else -> "پرداخت_به_تأمین_کننده" },
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                bankAccountId = payment.bankAccountId,
                                bankAccountName = accountTitle,
                                category = "تسویه کارتخوان فاکتور ${invoice.invoiceNumber}",
                                paymentMethod = "کارتخوان",
                                trackingNumber = payment.trackingNumber,
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                description = "پرداخت کارتخوان بابت فاکتور ${invoice.invoiceNumber} (پیگیری: ${payment.trackingNumber})",
                                timestamp = invoice.timestamp,
                                dateShamsi = invoice.dateShamsi
                            )
                        )
                        payment.bankAccountId?.let { accId ->
                            val delta = if (isIncomingCash) payment.amount else -payment.amount
                            accountAndSettingsDao.adjustAccountBalance(accId, delta)
                        }
                    }
                    "حواله_بانکی" -> {
                        val accountTitle = payment.bankAccountId?.let { accId ->
                            accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                        } ?: "حساب بانکی"

                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = when (invoice.type) { "فروش" -> "دریافت_از_مشتری"; "برگشت_خرید" -> "دریافت_از_تأمین_کننده"; "برگشت_فروش" -> "پرداخت_به_مشتری"; else -> "پرداخت_به_تأمین_کننده" },
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                bankAccountId = payment.bankAccountId,
                                bankAccountName = accountTitle,
                                category = "حواله بانکی فاکتور ${invoice.invoiceNumber}",
                                paymentMethod = "حواله_بانکی",
                                trackingNumber = payment.trackingNumber,
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                description = "واریز بانکی فاکتور ${invoice.invoiceNumber} (پیگیری: ${payment.trackingNumber})",
                                timestamp = invoice.timestamp,
                                dateShamsi = invoice.dateShamsi
                            )
                        )
                        payment.bankAccountId?.let { accId ->
                            val delta = if (isIncomingCash) payment.amount else -payment.amount
                            accountAndSettingsDao.adjustAccountBalance(accId, delta)
                        }
                    }
                    "چک" -> {
                        val existingPreservedId = payment.chequeId
                        if (existingPreservedId != null && existingPreservedId in preservedClearedChequeIds) {
                            // Cleared cheque was preserved in its account and status across invoice edit.
                            continue
                        }
                        val chequeType = if (isIncomingCash) ChequeType.RECEIVABLE else ChequeType.PAYABLE
                        val initialStatus = ChequeStatus.PENDING
                        val drawerFromPayment = Regex("صادرکننده\\s*:\\s*([^|]+)")
                            .find(payment.notes)
                            ?.groupValues
                            ?.getOrNull(1)
                            ?.trim()
                            .orEmpty()
                        val defaultDrawer = if (isIncomingCash) {
                            invoice.customerName.ifBlank { "مشتری" }
                        } else {
                            // In purchase invoice, the drawer is our business / owner.
                            accountAndSettingsDao.getSettingsDirect()?.ownerName
                                ?.ifBlank { "مدیریت" } ?: "مدیریت"
                        }
                        val drawer = drawerFromPayment.ifBlank { defaultDrawer }
                        val payeeCustomerName = invoice.customerName
                        val defaultBankName = payment.bankAccountTitle.ifBlank {
                            if (isIncomingCash) "بانک صادرکننده" else "بانک جاری"
                        }
                        // The invoice payment form stores the cheque's own due date in a labeled
                        // note; prefer it over the invoice-wide due date.
                        val chequeDueDate = Regex("سررسید\\s*:\\s*([^|]+)")
                            .find(payment.notes)
                            ?.groupValues
                            ?.getOrNull(1)
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                            ?: invoice.dueDateShamsi.ifBlank { invoice.dateShamsi }

                        val chequeBookId = if (!isIncomingCash) {
                            Regex("دسته‌چک\\s*:\\s*(\\d+)")
                                .find(PersianDateHelper.toEnglishDigits(payment.notes))
                                ?.groupValues
                                ?.getOrNull(1)
                                ?.toLongOrNull()
                        } else null

                        val chequeNumber = payment.trackingNumber.ifBlank { "چک-${invoice.invoiceNumber}-${payment.id}" }
                        val newCheque = Cheque(
                            chequeNumber = chequeNumber,
                            amount = payment.amount,
                            bankName = defaultBankName,
                            drawerName = drawer,
                            dueDateShamsi = chequeDueDate,
                            status = initialStatus,
                            type = chequeType,
                            customerId = if (invoice.customerId > 0) invoice.customerId else null,
                            customerName = payeeCustomerName,
                            invoiceNumber = invoice.invoiceNumber,
                            invoiceId = invoice.id,
                            depositedBankAccountId = payment.bankAccountId,
                            chequeBookId = chequeBookId,
                            notes = payment.notes.ifBlank {
                                if (isIncomingCash) "چک دریافتی بابت فاکتور ${invoice.invoiceNumber}"
                                else "چک پرداختی بابت فاکتور ${invoice.invoiceNumber}"
                            },
                            timestamp = invoice.timestamp,
                            dateShamsi = invoice.dateShamsi
                        )
                        if (chequeBookId != null) {
                            validateAndConsumeChequeBookLeaf(newCheque)
                        }

                        // Neither receivable nor payable cheque immediately impacts bank balance when created in pending status.
                        val chequeId = chequeDao.insertCheque(newCheque)
                        if (payment.id > 0L) {
                            invoiceDao.updatePayment(payment.copy(chequeId = chequeId))
                        }
                    }
                }
            }
        } else if (invoice.paidAmount > 0) {
            // Fallback for single payment mode (backward compatibility)
            val txType = when (invoice.type) { "فروش" -> "دریافت_از_مشتری"; "برگشت_خرید" -> "دریافت_از_تأمین_کننده"; "برگشت_فروش" -> "پرداخت_به_مشتری"; else -> "پرداخت_به_تأمین_کننده" }
            val accountTitle = invoice.bankAccountId?.let { accId ->
                accountAndSettingsDao.getAccountByIdDirect(accId)?.title
            } ?: "صندوق نقدی"

            transactionDao.insertTransaction(
                FinancialTransaction(
                    type = txType,
                    amount = invoice.paidAmount,
                    customerId = if (invoice.customerId > 0) invoice.customerId else null,
                    customerName = invoice.customerName,
                    bankAccountId = invoice.bankAccountId,
                    bankAccountName = accountTitle,
                    category = "تسویه فاکتور ${invoice.invoiceNumber}",
                    paymentMethod = invoice.paymentMethod,
                    referenceInvoiceNumber = invoice.invoiceNumber,
                    description = "پرداخت همزمان با ثبت فاکتور شماره ${invoice.invoiceNumber}",
                    timestamp = invoice.timestamp,
                    dateShamsi = invoice.dateShamsi
                )
            )

            invoice.bankAccountId?.let { accId ->
                val accDelta = if (isIncomingCash) invoice.paidAmount else -invoice.paidAmount
                accountAndSettingsDao.adjustAccountBalance(accId, accDelta)
            }
        }
    }

    // --- Reverse Finalized Invoice Effects (for Editing or Cancellation) ---
    private suspend fun reverseFinalizedInvoiceEffects(
        invoice: Invoice,
        isCancel: Boolean = false,
        preservedChequeIds: Set<Long> = emptySet()
    ) {
        val cheques = chequeDao.getChequesForInvoiceDirect(invoice.invoiceNumber)
        if (cheques.any { it.status == ChequeStatus.TRANSFERRED }) {
            throw IllegalStateException(
                "این فاکتور دارای چک واگذارشده به غیر است و قابل ${if (isCancel) "ابطال" else "ویرایش"} نیست."
            )
        }

        val items = invoiceDao.getItemsForInvoiceDirect(invoice.id)
        val isSale = invoice.type == "فروش"
        val isPurchase = invoice.type == "خرید"
        val isReturnSale = invoice.type == "برگشت_فروش"
        val isReturnPurchase = invoice.type == "برگشت_خرید"
        val isIncomingCash = isSale || isReturnPurchase

        // 1. Reverse Inventory Changes
        for (item in items) {
            val product = productDao.getProductByIdDirect(item.productId)
            if (product != null && !product.isService) {
                val reverseDelta = when {
                    isSale -> item.quantity
                    isPurchase -> -item.quantity
                    isReturnSale -> -item.quantity
                    isReturnPurchase -> item.quantity
                    else -> 0.0
                }
                val newStock = product.currentStock + reverseDelta
                productDao.updateStock(product.id, newStock)

                stockDao.insertMovement(
                    StockMovement(
                        productId = product.id,
                        productName = product.name,
                        type = if (isCancel) "ابطال_فاکتور" else "اصلاح_فاکتور",
                        quantity = reverseDelta,
                        previousStock = product.currentStock,
                        newStock = newStock,
                        unitPrice = item.unitPrice,
                        referenceInvoiceNumber = invoice.invoiceNumber,
                        reason = if (isCancel) "ابطال فاکتور شماره ${invoice.invoiceNumber}" else "اصلاح قبل از ویرایش فاکتور ${invoice.invoiceNumber}",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = PersianDateHelper.getTodayPersianString()
                    )
                )
            }
        }

        // 2. Reverse Customer Balance
        if (invoice.customerId > 0) {
            val originalDelta = when {
                isSale -> invoice.finalTotal - invoice.paidAmount
                isPurchase -> -(invoice.finalTotal - invoice.paidAmount)
                isReturnSale -> -invoice.finalTotal + invoice.paidAmount
                isReturnPurchase -> invoice.finalTotal - invoice.paidAmount
                else -> 0L
            }
            customerDao.adjustCustomerBalance(invoice.customerId, -originalDelta)
        }

        // 3. Reverse bank/cash effects exactly once
        val payments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
        if (payments.isEmpty() && invoice.paidAmount > 0 && invoice.bankAccountId != null) {
            val accDelta = if (isIncomingCash) -invoice.paidAmount else invoice.paidAmount
            accountAndSettingsDao.adjustAccountBalance(invoice.bankAccountId, accDelta)
        }

        for (pay in payments) {
            if (pay.bankAccountId != null && (pay.method == "نقدی" || pay.method == "کارتخوان" || pay.method == "حواله_بانکی")) {
                val delta = if (isIncomingCash) -pay.amount else pay.amount
                accountAndSettingsDao.adjustAccountBalance(pay.bankAccountId, delta)
            }
        }

        // Handle linked cheques: preserve historical terminal cheques and preserved cleared cheques on edit
        for (ch in cheques) {
            if (ch.status in listOf(ChequeStatus.BOUNCED, ChequeStatus.REFUNDED, ChequeStatus.VOIDED)) {
                // Already reversed when transitioned; keep audit history & chequebook leaf consumption intact.
                continue
            }
            if (!isCancel && ch.status == ChequeStatus.CLEARED && ch.id in preservedChequeIds) {
                // Keep untouched cleared cheque and its bank transaction across invoice edit.
                continue
            }
            if (ch.status == ChequeStatus.CLEARED && ch.depositedBankAccountId != null) {
                val reverseDelta = if (ch.type == ChequeType.RECEIVABLE) -ch.amount else ch.amount
                accountAndSettingsDao.adjustAccountBalance(ch.depositedBankAccountId, reverseDelta)
            }
            if (ch.chequeBookId != null) {
                chequeBookDao.decrementUsedLeaves(ch.chequeBookId)
            }
            chequeDao.deleteCheque(ch)
        }

        // Remove non-cheque invoice transactions (if any cleared cheques are preserved on edit, keep their cheque transactions)
        if (preservedChequeIds.isEmpty()) {
            transactionDao.deleteTransactionsForInvoice(invoice.invoiceNumber)
        } else {
            val preservedNumbers = cheques.filter { it.id in preservedChequeIds }.map { it.chequeNumber }.toSet()
            val invoiceTxs = transactionDao.getTransactionsForInvoiceDirect(invoice.invoiceNumber)
            for (tx in invoiceTxs) {
                val isPreservedClearedChequeTx = tx.paymentMethod == PaymentMethod.CHEQUE && tx.trackingNumber in preservedNumbers
                if (!isPreservedClearedChequeTx) {
                    transactionDao.deleteTransaction(tx)
                }
            }
        }
        invoiceDao.deleteItemsForInvoice(invoice.id)
        invoiceDao.deletePaymentsForInvoice(invoice.id)

        if (isCancel) {
            invoiceDao.updateInvoice(invoice.copy(status = "باطل شده"))
        }
    }

    // --- Cancel Invoice ---
    suspend fun cancelInvoice(invoice: Invoice) = database.withTransaction {
        if (invoice.status == "باطل شده") return@withTransaction
        if (invoice.status == "قطعی") {
            reverseFinalizedInvoiceEffects(invoice, isCancel = true)
        } else {
            invoiceDao.deleteItemsForInvoice(invoice.id)
            invoiceDao.deletePaymentsForInvoice(invoice.id)
            invoiceDao.updateInvoice(invoice.copy(status = "باطل شده"))
        }
    }

    private suspend fun validateAndConsumeChequeBookLeaf(cheque: Cheque) {
        val bookId = cheque.chequeBookId ?: return
        val book = chequeBookDao.getChequeBookByIdDirect(bookId)
            ?: throw IllegalArgumentException("دسته‌چک انتخاب‌شده یافت نشد.")
        require(book.isActive) { "دسته‌چک انتخاب‌شده غیرفعال است." }
        val normalizedNumber = PersianDateHelper.toEnglishDigits(cheque.chequeNumber).trim()
        val leafNum = normalizedNumber.toLongOrNull()
        if (leafNum != null && !book.containsLeaf(leafNum)) {
            throw IllegalArgumentException(
                "شماره برگ چک ($leafNum) در بازه دسته‌چک (${book.startNumber} تا ${book.endNumber}) نیست."
            )
        }
        val duplicateByNormalized = chequeDao.getAllChequesDirect().any {
            it.chequeBookId == bookId &&
                it.id != cheque.id &&
                PersianDateHelper.toEnglishDigits(it.chequeNumber).trim() == normalizedNumber
        }
        require(!duplicateByNormalized) { "این شماره برگ قبلاً از همین دسته‌چک ثبت شده است." }
        require(book.usedLeaves < book.totalLeaves) { "تمام برگ‌های این دسته‌چک استفاده شده‌اند." }
        chequeBookDao.incrementUsedLeaves(bookId)
    }

    // --- Cheque Operations ---
    suspend fun saveCheque(cheque: Cheque): Long = database.withTransaction {
        require(cheque.amount > 0L) { "مبلغ چک باید بزرگتر از صفر باشد." }
        require(cheque.chequeNumber.isNotBlank()) { "شماره یا شناسه صیادی چک الزامی است." }
        if (cheque.id == 0L) {
            require(cheque.status == ChequeStatus.PENDING) {
                "چک جدید فقط با وضعیت «در انتظار وصول» قابل ثبت است."
            }
            if (cheque.chequeBookId != null) {
                validateAndConsumeChequeBookLeaf(cheque)
            }
            chequeDao.insertCheque(cheque)
        } else {
            val existing = chequeDao.getChequeByIdDirect(cheque.id)
                ?: throw IllegalArgumentException("چک موردنظر یافت نشد.")
            require(existing.status == cheque.status) {
                "تغییر وضعیت چک باید از مسیر عملیات مالی انجام شود."
            }
            require(
                existing.amount == cheque.amount &&
                existing.chequeNumber == cheque.chequeNumber &&
                existing.invoiceId == cheque.invoiceId &&
                existing.invoiceNumber == cheque.invoiceNumber &&
                existing.customerId == cheque.customerId &&
                existing.depositedBankAccountId == cheque.depositedBankAccountId
            ) {
                "مشخصات مالی و هویتی چک پس از ثبت قابل ویرایش نیست؛ برای اصلاح، عملیات کنترل‌شده لازم است."
            }
            chequeDao.updateCheque(cheque)
            cheque.id
        }
    }

    suspend fun transferReceivableCheque(chequeId: Long, recipientName: String, transferDateShamsi: String, notes: String = "") = database.withTransaction {
        require(recipientName.isNotBlank()) { "نام شخص دریافت‌کننده چک الزامی است." }
        val current = chequeDao.getChequeByIdDirect(chequeId)
            ?: throw IllegalArgumentException("چک موردنظر یافت نشد.")
        require(current.type == ChequeType.RECEIVABLE) { "فقط چک دریافتی از مشتری قابل واگذاری است." }
        require(current.status == ChequeStatus.PENDING) { "فقط چک در انتظار وصول و قابل انتقال است." }
        chequeDao.updateCheque(current.copy(
            status = ChequeStatus.TRANSFERRED,
            transferredToName = recipientName.trim(),
            transferredDateShamsi = transferDateShamsi.trim(),
            transferNotes = notes.trim()
        ))
    }

    suspend fun deleteCheque(cheque: Cheque) = database.withTransaction {
        val current = chequeDao.getChequeByIdDirect(cheque.id)
            ?: return@withTransaction
        require(current.status == ChequeStatus.PENDING) {
            "چک وصول‌شده، برگشتی، مستردشده یا خرج‌شده قابل حذف نیست؛ سوابق مالی باید حفظ شوند."
        }
        removeChequePaymentFromInvoice(current)
        if (current.chequeBookId != null) {
            chequeBookDao.decrementUsedLeaves(current.chequeBookId)
        }
        chequeDao.deleteCheque(current)
    }

    suspend fun clearCheque(
        chequeId: Long,
        targetBankAccountId: Long,
        clearDateShamsi: String = PersianDateHelper.getTodayPersianString()
    ) {
        updateChequeStatusWithFinancialEffect(
            chequeId = chequeId,
            newStatus = ChequeStatus.CLEARED,
            targetBankAccountId = targetBankAccountId,
            actionDateShamsi = clearDateShamsi
        )
    }

    suspend fun bounceCheque(chequeId: Long, reason: String) {
        updateChequeStatusWithFinancialEffect(
            chequeId = chequeId,
            newStatus = ChequeStatus.BOUNCED,
            reasonOrNotes = reason
        )
    }

    suspend fun voidCheque(chequeId: Long, reason: String) {
        updateChequeStatusWithFinancialEffect(
            chequeId = chequeId,
            newStatus = ChequeStatus.VOIDED,
            reasonOrNotes = reason
        )
    }

    suspend fun refundCheque(chequeId: Long, reason: String) {
        updateChequeStatusWithFinancialEffect(
            chequeId = chequeId,
            newStatus = ChequeStatus.REFUNDED,
            reasonOrNotes = reason
        )
    }

    /** Removes a cheque payment from its invoice and restores the customer's/supplier's balance. */
    private suspend fun removeChequePaymentFromInvoice(cheque: Cheque) {
        val invoice = (cheque.invoiceId?.let { invoiceDao.getInvoiceByIdDirect(it) })
            ?: cheque.invoiceNumber.takeIf { it.isNotBlank() }?.let { invoiceDao.getInvoiceByNumberDirect(it) }

        val payment = invoiceDao.getPaymentByChequeIdDirect(cheque.id)
            ?: invoice?.let { inv ->
                invoiceDao.getPaymentsForInvoiceDirect(inv.id).filter {
                    it.method == PaymentMethod.CHEQUE &&
                    it.amount == cheque.amount &&
                    (it.trackingNumber == cheque.chequeNumber || it.trackingNumber.isBlank())
                }.singleOrNull()
            }

        if (invoice != null && payment != null) {
            invoiceDao.deletePayment(payment)
            if (invoice.customerId > 0) {
                val reverseCustomerDelta = if (invoice.type == "فروش") payment.amount else -payment.amount
                customerDao.adjustCustomerBalance(invoice.customerId, reverseCustomerDelta)
            }
            val remainingPayments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
            val totalPaid = remainingPayments.sumOf { it.amount }
            invoiceDao.updateInvoiceFinancials(
                invoice.id,
                totalPaid,
                maxOf(0L, invoice.finalTotal - totalPaid)
            )
        }
    }

    private suspend fun recordChequeBankReversal(
        cheque: Cheque,
        accountId: Long,
        category: String,
        reason: String,
        actionDateShamsi: String
    ) {
        val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
        accountAndSettingsDao.adjustAccountBalance(accountId, -cheque.amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = cheque.amount,
                customerId = cheque.customerId,
                customerName = cheque.drawerName.ifBlank { cheque.customerName },
                bankAccountId = accountId,
                bankAccountName = account?.title ?: "حساب بانکی",
                category = category,
                paymentMethod = PaymentMethod.CHEQUE,
                trackingNumber = cheque.chequeNumber,
                referenceInvoiceNumber = cheque.invoiceNumber,
                description = "$category شماره ${cheque.chequeNumber}: $reason",
                timestamp = System.currentTimeMillis(),
                dateShamsi = actionDateShamsi
            )
        )
    }

    /** All status and accounting effects are committed atomically. */
    suspend fun updateChequeStatusWithFinancialEffect(
        chequeId: Long,
        newStatus: String,
        targetBankAccountId: Long? = null,
        actionDateShamsi: String = PersianDateHelper.getTodayPersianString(),
        reasonOrNotes: String = ""
    ) = database.withTransaction {
        val cheque = chequeDao.getChequeByIdDirect(chequeId)
            ?: throw IllegalArgumentException("چک با شناسه $chequeId یافت نشد.")

        if (cheque.status == newStatus) return@withTransaction
        require(cheque.amount > 0L) { "مبلغ چک نامعتبر است؛ ابتدا اطلاعات چک باید اصلاح شود." }
        require(ChequeStatus.canTransition(cheque.status, newStatus)) {
            "تغییر وضعیت چک از «${cheque.status}» به «$newStatus» مجاز نیست."
        }

        val isReceivable = cheque.type == ChequeType.RECEIVABLE

        when (newStatus) {
            ChequeStatus.CLEARED -> {
                val accountId = targetBankAccountId ?: cheque.depositedBankAccountId
                    ?: throw IllegalArgumentException(
                        if (isReceivable) "برای وصول چک دریافتی، تعیین حساب بانکی مقصد الزامی است."
                        else "برای وصول چک پرداختی، تعیین حساب بانکی پرداخت‌کننده الزامی است."
                    )
                val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                    ?: throw IllegalArgumentException("حساب بانکی موردنظر یافت نشد.")
                require(account.isActive) { "حساب بانکی انتخاب‌شده غیرفعال است." }

                if (isReceivable) {
                    // چک دریافتی: موجودی بانک افزایش می‌یابد
                    accountAndSettingsDao.adjustAccountBalance(accountId, cheque.amount)
                    transactionDao.insertTransaction(
                        FinancialTransaction(
                            type = "دریافت_از_مشتری",
                            amount = cheque.amount,
                            customerId = cheque.customerId,
                            customerName = cheque.drawerName.ifBlank { cheque.customerName },
                            bankAccountId = accountId,
                            bankAccountName = account.title,
                            category = "وصول چک دریافتی",
                            paymentMethod = PaymentMethod.CHEQUE,
                            trackingNumber = cheque.chequeNumber,
                            referenceInvoiceNumber = cheque.invoiceNumber,
                            description = "وصول چک صیادی دریافتی شماره ${cheque.chequeNumber} به حساب [${account.title}]",
                            timestamp = System.currentTimeMillis(),
                            dateShamsi = actionDateShamsi
                        )
                    )
                } else {
                    // چک پرداختی خودمان: وجه از حساب بانک ما کسر می‌شود
                    accountAndSettingsDao.adjustAccountBalance(accountId, -cheque.amount)
                    transactionDao.insertTransaction(
                        FinancialTransaction(
                            type = "پرداخت_به_تأمین_کننده",
                            amount = cheque.amount,
                            customerId = cheque.customerId,
                            customerName = cheque.customerName.ifBlank { "تأمین‌کننده" },
                            bankAccountId = accountId,
                            bankAccountName = account.title,
                            category = "وصول چک پرداختی (کسر از حساب)",
                            paymentMethod = PaymentMethod.CHEQUE,
                            trackingNumber = cheque.chequeNumber,
                            referenceInvoiceNumber = cheque.invoiceNumber,
                            description = "کسر و پاس‌شدن چک صادره شماره ${cheque.chequeNumber} از حساب [${account.title}] در وجه ${cheque.customerName}",
                            timestamp = System.currentTimeMillis(),
                            dateShamsi = actionDateShamsi
                        )
                    )
                }
                chequeDao.updateChequeStatus(chequeId, ChequeStatus.CLEARED, accountId, actionDateShamsi)
            }

            ChequeStatus.BOUNCED -> {
                if (cheque.status == ChequeStatus.CLEARED) {
                    val accountId = cheque.depositedBankAccountId
                        ?: throw IllegalStateException("حساب بانکی چک وصول‌شده مشخص نیست؛ امکان ثبت برگشت امن وجود ندارد.")
                    if (isReceivable) {
                        // چک دریافتی که قبلاً واریز شده بود: کسر مجدد از بانک
                        recordChequeBankReversal(cheque, accountId, "برگشت چک دریافتی", reasonOrNotes, actionDateShamsi)
                    } else {
                        // چک پرداختی که قبلاً کسر شده بود: بازگشت وجه به حساب بانک ما
                        accountAndSettingsDao.adjustAccountBalance(accountId, cheque.amount)
                        val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = "درآمد_متفرقه",
                                amount = cheque.amount,
                                customerId = cheque.customerId,
                                customerName = cheque.customerName,
                                bankAccountId = accountId,
                                bankAccountName = account?.title ?: "حساب بانکی",
                                category = "برگشت چک صادره (احیای موجودی)",
                                paymentMethod = PaymentMethod.CHEQUE,
                                trackingNumber = cheque.chequeNumber,
                                referenceInvoiceNumber = cheque.invoiceNumber,
                                description = "برگشت چک صادره شماره ${cheque.chequeNumber} و احیای موجودی: $reasonOrNotes",
                                timestamp = System.currentTimeMillis(),
                                dateShamsi = actionDateShamsi
                            )
                        )
                    }
                }
                removeChequePaymentFromInvoice(cheque)
                val notes = if (reasonOrNotes.isNotBlank()) "${cheque.notes} [برگشت: $reasonOrNotes]".trim() else cheque.notes
                chequeDao.updateCheque(cheque.copy(status = ChequeStatus.BOUNCED, notes = notes))
            }

            ChequeStatus.REFUNDED -> {
                if (cheque.status == ChequeStatus.CLEARED) {
                    val accountId = cheque.depositedBankAccountId
                        ?: throw IllegalStateException("حساب بانکی چک وصول‌شده مشخص نیست؛ امکان ثبت استرداد امن وجود ندارد.")
                    if (isReceivable) {
                        recordChequeBankReversal(cheque, accountId, "استرداد چک دریافتی", reasonOrNotes, actionDateShamsi)
                    } else {
                        accountAndSettingsDao.adjustAccountBalance(accountId, cheque.amount)
                    }
                }
                removeChequePaymentFromInvoice(cheque)
                val notes = if (reasonOrNotes.isNotBlank()) "${cheque.notes} [استرداد: $reasonOrNotes]".trim() else cheque.notes
                chequeDao.updateCheque(cheque.copy(status = ChequeStatus.REFUNDED, notes = notes))
            }

            ChequeStatus.VOIDED -> {
                if (cheque.status == ChequeStatus.CLEARED) {
                    val accountId = cheque.depositedBankAccountId
                        ?: throw IllegalStateException("حساب بانکی چک وصول‌شده مشخص نیست؛ امکان ابطال امن وجود ندارد.")
                    if (isReceivable) {
                        recordChequeBankReversal(cheque, accountId, "ابطال چک دریافتی", reasonOrNotes, actionDateShamsi)
                    } else {
                        accountAndSettingsDao.adjustAccountBalance(accountId, cheque.amount)
                    }
                }
                removeChequePaymentFromInvoice(cheque)
                val notes = if (reasonOrNotes.isNotBlank()) "${cheque.notes} [ابطال: $reasonOrNotes]".trim() else cheque.notes
                chequeDao.updateCheque(cheque.copy(status = ChequeStatus.VOIDED, notes = notes))
            }

            ChequeStatus.TRANSFERRED -> {
                throw IllegalStateException("خرج‌کردن چک هنوز به فاکتور خرید و حساب تأمین‌کننده متصل نشده است؛ برای جلوگیری از ثبت مالی ناقص، این عملیات فعلاً غیرفعال است.")
            }

            else -> throw IllegalArgumentException("وضعیت جدید چک معتبر نیست.")
        }
    }

    // --- Record Manual Stock Adjustment ---
    suspend fun recordManualStockAdjustment(
        productId: Long,
        quantityDelta: Double,
        type: String, // ورود_دستی, خروج_دستی, ضایعات, اصلاح_موجودی
        reason: String
    ) = database.withTransaction {
        val product = productDao.getProductByIdDirect(productId) ?: return@withTransaction
        val newStock = product.currentStock + quantityDelta
        productDao.updateStock(productId, newStock)

        stockDao.insertMovement(
            StockMovement(
                productId = productId,
                productName = product.name,
                type = type,
                quantity = quantityDelta,
                previousStock = product.currentStock,
                newStock = newStock,
                unitPrice = product.purchasePrice,
                reason = reason,
                timestamp = System.currentTimeMillis(),
                dateShamsi = PersianDateHelper.getTodayPersianString()
            )
        )
    }

    // --- Record Standalone Financial Transaction (Receipt / Payment / Expense / Income) ---
    suspend fun recordTransaction(transaction: FinancialTransaction) = database.withTransaction {
        require(transaction.amount > 0L) { "مبلغ تراکنش باید بزرگتر از صفر باشد." }
        transaction.bankAccountId?.let { accId ->
            val account = accountAndSettingsDao.getAccountByIdDirect(accId)
                ?: throw IllegalArgumentException("حساب مالی انتخاب‌شده یافت نشد.")
            require(account.isActive) { "حساب غیرفعال برای تراکنش جدید قابل استفاده نیست." }
        }
        transactionDao.insertTransaction(transaction)

        // Adjust Account Balance
        transaction.bankAccountId?.let { accId ->
            val isIncome = transaction.type in listOf("دریافت_از_مشتری", "درآمد_متفرقه", "تسویه_فاکتور")
            val delta = if (isIncome) transaction.amount else -transaction.amount
            accountAndSettingsDao.adjustAccountBalance(accId, delta)
        }

        // Adjust Customer Balance if tied to customer
        transaction.customerId?.let { custId ->
            if (transaction.type == "دریافت_از_مشتری") {
                customerDao.adjustCustomerBalance(custId, -transaction.amount) // کاهش طلب
            } else if (transaction.type == "پرداخت_به_تأمین_کننده") {
                customerDao.adjustCustomerBalance(custId, transaction.amount) // کاهش بدهی
            }
        }
    }

    suspend fun transferBetweenAccounts(
        fromAccountId: Long,
        toAccountId: Long,
        amount: Long,
        description: String
    ) = database.withTransaction {
        require(amount > 0L) { "مبلغ انتقال باید بزرگتر از صفر باشد." }
        require(fromAccountId != toAccountId) { "حساب مبدأ و مقصد نمی‌توانند یکسان باشند." }
        val fromAccount = accountAndSettingsDao.getAccountByIdDirect(fromAccountId)
            ?: throw IllegalArgumentException("حساب مبدأ یافت نشد.")
        val toAccount = accountAndSettingsDao.getAccountByIdDirect(toAccountId)
            ?: throw IllegalArgumentException("حساب مقصد یافت نشد.")
        require(fromAccount.isActive && toAccount.isActive) { "انتقال وجه فقط بین حساب‌های فعال مجاز است." }

        accountAndSettingsDao.adjustAccountBalance(fromAccountId, -amount)
        accountAndSettingsDao.adjustAccountBalance(toAccountId, amount)

        val todayShamsi = PersianDateHelper.getTodayPersianString()
        val transferTimestamp = System.currentTimeMillis()
        val transferDescription = description.trim()
        // Keep a balanced ledger entry on BOTH accounts. The shared type keeps
        // transfers out of income/expense totals; descriptions distinguish each side.
        transactionDao.insertTransactions(
            listOf(
                FinancialTransaction(
                    type = "انتقال_حساب",
                    amount = amount,
                    bankAccountId = fromAccountId,
                    bankAccountName = fromAccount.title,
                    category = "انتقال بین حساب‌ها",
                    description = buildString {
                        append("برداشت از حساب [${fromAccount.title}] به [${toAccount.title}]")
                        if (transferDescription.isNotBlank()) append(": $transferDescription")
                    },
                    timestamp = transferTimestamp,
                    dateShamsi = todayShamsi
                ),
                FinancialTransaction(
                    type = "انتقال_حساب",
                    amount = amount,
                    bankAccountId = toAccountId,
                    bankAccountName = toAccount.title,
                    category = "انتقال بین حساب‌ها",
                    description = buildString {
                        append("واریز به حساب [${toAccount.title}] از [${fromAccount.title}]")
                        if (transferDescription.isNotBlank()) append(": $transferDescription")
                    },
                    timestamp = transferTimestamp,
                    dateShamsi = todayShamsi
                )
            )
        )
    }

    // --- Financial Accounts Management (Requirement #1) ---
    suspend fun getActiveAccountsDirect(): List<BankAccount> = accountAndSettingsDao.getActiveAccountsDirect()

    fun getAccountById(id: Long): Flow<BankAccount?> = accountAndSettingsDao.getAccountById(id)

    suspend fun getAccountByIdDirect(id: Long): BankAccount? = accountAndSettingsDao.getAccountByIdDirect(id)

    suspend fun setAccountActiveStatus(id: Long, isActive: Boolean) {
        accountAndSettingsDao.setAccountActiveStatus(id, isActive)
    }

    suspend fun recordAccountDeposit(
        bankAccountId: Long,
        amount: Long,
        category: String = "واریز به حساب",
        description: String = "",
        dateShamsi: String = PersianDateHelper.getTodayPersianString()
    ): Long = database.withTransaction {
        val account = accountAndSettingsDao.getAccountByIdDirect(bankAccountId)
            ?: throw IllegalArgumentException("حساب مالی مورد نظر با شناسه $bankAccountId یافت نشد.")
        if (amount <= 0) throw IllegalArgumentException("مبلغ واریز باید بزرگتر از صفر باشد.")
        require(account.isActive) { "واریز جدید به حساب غیرفعال مجاز نیست." }

        accountAndSettingsDao.adjustAccountBalance(bankAccountId, amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "درآمد_متفرقه",
                amount = amount,
                bankAccountId = bankAccountId,
                bankAccountName = account.title,
                category = category,
                paymentMethod = if (account.type == "صندوق") "نقدی" else "حواله_بانکی",
                description = description.ifBlank { "واریز وجه به حساب ${account.title}" },
                timestamp = System.currentTimeMillis(),
                dateShamsi = dateShamsi
            )
        )
    }

    suspend fun recordAccountWithdrawal(
        bankAccountId: Long,
        amount: Long,
        category: String = "برداشت از حساب",
        description: String = "",
        dateShamsi: String = PersianDateHelper.getTodayPersianString()
    ): Long = database.withTransaction {
        val account = accountAndSettingsDao.getAccountByIdDirect(bankAccountId)
            ?: throw IllegalArgumentException("حساب مالی مورد نظر با شناسه $bankAccountId یافت نشد.")
        if (amount <= 0) throw IllegalArgumentException("مبلغ برداشت باید بزرگتر از صفر باشد.")
        require(account.isActive) { "برداشت جدید از حساب غیرفعال مجاز نیست." }

        accountAndSettingsDao.adjustAccountBalance(bankAccountId, -amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = amount,
                bankAccountId = bankAccountId,
                bankAccountName = account.title,
                category = category,
                paymentMethod = if (account.type == "صندوق") "نقدی" else "حواله_بانکی",
                description = description.ifBlank { "برداشت وجه از حساب ${account.title}" },
                timestamp = System.currentTimeMillis(),
                dateShamsi = dateShamsi
            )
        )
    }

    fun getTransactionsForAccount(bankAccountId: Long): Flow<List<FinancialTransaction>> =
        transactionDao.getTransactionsForAccount(bankAccountId)

    suspend fun getTransactionsForAccountDirect(bankAccountId: Long): List<FinancialTransaction> =
        transactionDao.getTransactionsForAccountDirect(bankAccountId)

    fun getTransactionsForInvoice(invoiceNumber: String): Flow<List<FinancialTransaction>> =
        transactionDao.getTransactionsForInvoice(invoiceNumber)

    // --- Multi-Payment Receipts for Invoices (Requirement #2 & #4) ---
    fun getPaymentsForInvoice(invoiceId: Long): Flow<List<InvoicePayment>> =
        invoiceDao.getPaymentsForInvoice(invoiceId)

    suspend fun getPaymentsForInvoiceDirect(invoiceId: Long): List<InvoicePayment> =
        invoiceDao.getPaymentsForInvoiceDirect(invoiceId)

    fun calculatePaymentBreakdown(finalTotal: Long, payments: List<InvoicePayment>): Triple<Long, Long, Long> {
        val totalPaid = payments.sumOf { it.amount }
        val remaining = maxOf(0L, finalTotal - totalPaid)
        return Triple(finalTotal, totalPaid, remaining)
    }

    suspend fun addPaymentToInvoice(
        invoiceId: Long,
        payment: InvoicePayment,
        paymentDateShamsi: String = PersianDateHelper.getTodayPersianString(),
        dueDateShamsi: String = ""
    ): Long = database.withTransaction {
        val invoice = invoiceDao.getInvoiceByIdDirect(invoiceId)
            ?: throw IllegalArgumentException("فاکتور با شناسه $invoiceId یافت نشد.")

        if (payment.amount <= 0) {
            throw IllegalArgumentException("مبلغ دریافت باید بزرگتر از صفر باشد.")
        }
        require(payment.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER, PaymentMethod.CHEQUE)) {
            "روش دریافت انتخاب‌شده معتبر نیست."
        }
        payment.bankAccountId?.let { accountId ->
            val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                ?: throw IllegalArgumentException("حساب انتخاب‌شده برای دریافت یافت نشد.")
            require(account.isActive) { "حساب غیرفعال برای دریافت جدید قابل استفاده نیست." }
        }

        // جلوگیری از ثبت دوباره دریافت تکراری (Duplicate payment prevention)
        val existingPayments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        val isDuplicate = existingPayments.any {
            it.method == payment.method &&
            it.amount == payment.amount &&
            it.trackingNumber.isNotBlank() &&
            it.trackingNumber == payment.trackingNumber
        }
        if (isDuplicate) {
            throw IllegalStateException("این دریافت قبلاً با شماره پیگیری «${payment.trackingNumber}» برای این فاکتور ثبت شده است.")
        }

        val isSale = invoice.type == "فروش"
        val isIncomingCash = isSale || invoice.type == "برگشت_خرید"
        var linkedChequeId: Long? = payment.chequeId

        // پردازش بر اساس روش دریافت
        when (payment.method) {
            PaymentMethod.CHEQUE -> {
                // دریافت چک یا صدور چک نباید به اشتباه معادل وجه نقد وصول شده بلافاصله در بانک منظور شود
                // چک با وضعیت "در انتظار وصول" ثبت می‌شود و موجودی حساب بانکی فعلاً کسر یا اضافه نمی‌شود
                val chequeNumber = payment.trackingNumber.ifBlank { "چک-${invoice.invoiceNumber}-${System.currentTimeMillis()}" }
                val chequeType = if (isIncomingCash) ChequeType.RECEIVABLE else ChequeType.PAYABLE
                val drawer = if (isIncomingCash) {
                    invoice.customerName.ifBlank { "مشتری" }
                } else {
                    val owner = accountAndSettingsDao.getSettingsDirect()?.ownerName
                    owner?.ifBlank { "مدیریت" } ?: "مدیریت"
                }

                val newCheque = Cheque(
                    chequeNumber = chequeNumber,
                    amount = payment.amount,
                    bankName = payment.bankAccountTitle.ifBlank { if (isIncomingCash) "بانک صادرکننده" else "بانک جاری" },
                    drawerName = drawer,
                    dueDateShamsi = dueDateShamsi.ifBlank { invoice.dueDateShamsi.ifBlank { paymentDateShamsi } },
                    status = ChequeStatus.PENDING,
                    type = chequeType,
                    customerId = if (invoice.customerId > 0) invoice.customerId else null,
                    customerName = invoice.customerName,
                    invoiceNumber = invoice.invoiceNumber,
                    invoiceId = invoice.id,
                    depositedBankAccountId = payment.bankAccountId,
                    notes = payment.notes.ifBlank {
                        if (isIncomingCash) "دریافت چک بابت فاکتور ${invoice.invoiceNumber}"
                        else "صدور چک بابت فاکتور ${invoice.invoiceNumber}"
                    },
                    timestamp = System.currentTimeMillis(),
                    dateShamsi = paymentDateShamsi
                )
                linkedChequeId = chequeDao.insertCheque(newCheque)
            }
            PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER -> {
                // دریافت‌های نقدی، کارتخوان یا حواله بلافاصله حساب مقصد را به‌روزرسانی می‌کنند
                payment.bankAccountId?.let { accId ->
                    val delta = if (isIncomingCash) payment.amount else -payment.amount
                    accountAndSettingsDao.adjustAccountBalance(accId, delta)
                }

                val accountTitle = payment.bankAccountId?.let { accId ->
                    accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                } ?: payment.bankAccountTitle.ifBlank { "حساب مالی" }

                transactionDao.insertTransaction(
                    FinancialTransaction(
                        type = when (invoice.type) { "فروش" -> "دریافت_از_مشتری"; "برگشت_خرید" -> "دریافت_از_تأمین_کننده"; "برگشت_فروش" -> "پرداخت_به_مشتری"; else -> "پرداخت_به_تأمین_کننده" },
                        amount = payment.amount,
                        customerId = if (invoice.customerId > 0) invoice.customerId else null,
                        customerName = invoice.customerName,
                        bankAccountId = payment.bankAccountId,
                        bankAccountName = accountTitle,
                        category = "دریافت وجه فاکتور ${invoice.invoiceNumber}",
                        paymentMethod = payment.method,
                        trackingNumber = payment.trackingNumber,
                        referenceInvoiceNumber = invoice.invoiceNumber,
                        description = "دریافت وجه (${payment.method}) بابت فاکتور ${invoice.invoiceNumber}",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = paymentDateShamsi
                    )
                )
            }
        }

        // درج رکورد دریافت فاکتور
        val paymentToInsert = payment.copy(
            invoiceId = invoiceId,
            invoiceNumber = invoice.invoiceNumber,
            chequeId = linkedChequeId
        )
        val paymentId = invoiceDao.insertInvoicePayment(paymentToInsert)

        // به‌روزرسانی مانده حساب مشتری
        if (invoice.customerId > 0) {
            val customerDelta = when (invoice.type) {
                "فروش" -> -payment.amount
                "خرید" -> payment.amount
                "برگشت_فروش" -> payment.amount
                "برگشت_خرید" -> -payment.amount
                else -> 0L
            }
            customerDao.adjustCustomerBalance(invoice.customerId, customerDelta)
        }

        // محاسبه و بازنگری مجدد مانده فاکتور به صورت صحیح
        val allCurrentPayments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        val totalPaid = allCurrentPayments.sumOf { it.amount }
        val remaining = maxOf(0L, invoice.finalTotal - totalPaid)
        invoiceDao.updateInvoiceFinancials(invoiceId, totalPaid, remaining)

        paymentId
    }

    suspend fun deleteInvoicePayment(payment: InvoicePayment) = database.withTransaction {
        val invoice = invoiceDao.getInvoiceByIdDirect(payment.invoiceId)
        if (payment.method == PaymentMethod.CHEQUE) {
            val linkedCheque = payment.chequeId?.let { chequeDao.getChequeByIdDirect(it) }
                ?: invoice?.let { inv ->
                    chequeDao.getChequesForInvoiceDirect(inv.invoiceNumber).filter {
                        it.status == ChequeStatus.PENDING &&
                        it.amount == payment.amount &&
                        (it.chequeNumber == payment.trackingNumber || payment.trackingNumber.isBlank())
                    }.singleOrNull()
                }
            if (linkedCheque != null) {
                require(linkedCheque.status == ChequeStatus.PENDING) {
                    "پرداخت متصل به چک وصول‌شده یا دارای وضعیت نهایی قابل حذف نیست."
                }
                chequeDao.deleteCheque(linkedCheque)
            }
        }
        invoiceDao.deletePayment(payment)

        // معکوس کردن اثر حساب و مشتری در صورت لزوم
        if (invoice != null) {
            val isIncomingCash = invoice.type == "فروش" || invoice.type == "برگشت_خرید"
            if (payment.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
                payment.bankAccountId?.let { accId ->
                    val reverseDelta = if (isIncomingCash) -payment.amount else payment.amount
                    accountAndSettingsDao.adjustAccountBalance(accId, reverseDelta)
                }
            }
            if (invoice.customerId > 0) {
                val reverseCustomerDelta = when (invoice.type) {
                    "فروش" -> payment.amount
                    "خرید" -> -payment.amount
                    "برگشت_فروش" -> -payment.amount
                    "برگشت_خرید" -> payment.amount
                    else -> 0L
                }
                customerDao.adjustCustomerBalance(invoice.customerId, reverseCustomerDelta)
            }

            // بازنگری مبالغ
            val allCurrentPayments = invoiceDao.getPaymentsForInvoiceDirect(payment.invoiceId)
            val totalPaid = allCurrentPayments.sumOf { it.amount }
            val remaining = maxOf(0L, invoice.finalTotal - totalPaid)
            invoiceDao.updateInvoiceFinancials(payment.invoiceId, totalPaid, remaining)
        }
    }

    // --- Data Access for PDF & Direct Operations ---
    suspend fun getInvoiceWithItemsDirect(invoiceId: Long): InvoiceWithItems? {
        val invoice = invoiceDao.getInvoiceByIdDirect(invoiceId) ?: return null
        val items = invoiceDao.getItemsForInvoiceDirect(invoiceId)
        val payments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        return InvoiceWithItems(invoice, items, payments)
    }

    suspend fun insertInvoicePayments(payments: List<InvoicePayment>) {
        invoiceDao.insertInvoicePayments(payments)
    }

    suspend fun <R> runInTransaction(block: suspend () -> R): R {
        return database.withTransaction {
            block()
        }
    }

    suspend fun insertCustomersDirect(customers: List<Customer>) {
        customerDao.insertCustomers(customers)
    }

    suspend fun insertProductsDirect(products: List<Product>) {
        productDao.insertProducts(products)
    }

    suspend fun insertAccountsDirect(accounts: List<BankAccount>) {
        accountAndSettingsDao.insertAccounts(accounts)
    }

    suspend fun insertInvoicesDirect(invoices: List<Invoice>) {
        invoiceDao.insertInvoices(invoices)
    }

    suspend fun upsertInvoicesDirect(
        invoices: List<Invoice>,
        hasItemsInBackup: Boolean = true,
        hasPaymentsInBackup: Boolean = true
    ): Map<Long, Long> {
        val idMapping = mutableMapOf<Long, Long>()

        for (inv in invoices) {
            // ۱. اولویت اول: شناسایی فاکتور بر اساس شماره فاکتور (invoiceNumber)
            val existingByNumber = if (inv.invoiceNumber.isNotBlank()) {
                invoiceDao.getInvoiceByNumberDirect(inv.invoiceNumber)
            } else null

            val targetInvoice: Invoice
            val targetId: Long

            if (existingByNumber != null) {
                // شماره فاکتور پیدا شد: همان رکورد با UPDATE به‌روزرسانی شود
                targetId = existingByNumber.id

                // بررسی تعارض هویت: اگر شناسه در فایل پشتیبان با شناسه دیتابیس متفاوت باشد،
                // اطمینان حاصل می‌کنیم که رکورد دیگری در دیتابیس با شناسه inv.id وجود نداشته باشد که شماره فاکتور دیگری داشته باشد
                if (inv.id > 0 && inv.id != existingByNumber.id) {
                    val conflictingById = invoiceDao.getInvoiceByIdDirect(inv.id)
                    if (conflictingById != null && conflictingById.invoiceNumber != inv.invoiceNumber) {
                        throw IllegalStateException(
                            "تعارض هویت فاکتور: فاکتور با شناسه ${inv.id} در پایگاه‌داده دارای شماره «${conflictingById.invoiceNumber}» است اما در فایل پشتیبان این شناسه برای فاکتور «${inv.invoiceNumber}» به کار رفته است. عملیات جهت جلوگیری از بازنویسی اشتباه متوقف شد."
                        )
                    }
                }

                targetInvoice = prepareUpdatedInvoice(
                    incoming = inv,
                    existing = existingByNumber,
                    hasItemsInBackup = hasItemsInBackup,
                    hasPaymentsInBackup = hasPaymentsInBackup
                )
                invoiceDao.updateInvoice(targetInvoice)
            } else {
                // شماره فاکتور پیدا نشد: تطبیق با ID فقط در صورتی مجاز است که هویت فاکتور و شماره آن با رکورد موجود مغایرت نداشته باشد
                val existingById = if (inv.id > 0) invoiceDao.getInvoiceByIdDirect(inv.id) else null
                if (existingById != null) {
                    if (existingById.invoiceNumber.isNotBlank() && inv.invoiceNumber.isNotBlank() && existingById.invoiceNumber != inv.invoiceNumber) {
                        throw IllegalStateException(
                            "تعارض شناسه فاکتور: فاکتور با شناسه ${inv.id} در پایگاه‌داده دارای شماره «${existingById.invoiceNumber}» است اما فاکتور پشتیبان دارای شماره «${inv.invoiceNumber}» می‌باشد. امکان بازنویسی فاکتور مغایر وجود ندارد."
                        )
                    }
                    targetId = existingById.id
                    targetInvoice = prepareUpdatedInvoice(
                        incoming = inv,
                        existing = existingById,
                        hasItemsInBackup = hasItemsInBackup,
                        hasPaymentsInBackup = hasPaymentsInBackup
                    )
                    invoiceDao.updateInvoice(targetInvoice)
                } else {
                    // فاکتور جدید است (نه با شماره و نه با ID در پایگاه‌داده وجود ندارد)
                    val newId = invoiceDao.insertInvoice(inv)
                    targetId = if (newId > 0) newId else inv.id
                }
            }

            if (inv.id > 0) {
                idMapping[inv.id] = targetId
            }
        }

        return idMapping
    }

    private fun prepareUpdatedInvoice(
        incoming: Invoice,
        existing: Invoice,
        hasItemsInBackup: Boolean,
        hasPaymentsInBackup: Boolean
    ): Invoice {
        val preserveItemFinancials = !hasItemsInBackup
        val preservePaymentFinancials = !hasPaymentsInBackup

        val finalSubtotal = if (preserveItemFinancials) existing.subtotal else incoming.subtotal
        val finalDiscount = if (preserveItemFinancials) existing.discountAmount else incoming.discountAmount
        val finalTax = if (preserveItemFinancials) existing.taxAmount else incoming.taxAmount
        val finalTotal = if (preserveItemFinancials) existing.finalTotal else incoming.finalTotal
        val finalPaid = if (preservePaymentFinancials) existing.paidAmount else incoming.paidAmount
        val finalRemaining = if (preserveItemFinancials || preservePaymentFinancials) {
            finalTotal - finalPaid
        } else {
            incoming.remainingBalance
        }

        return incoming.copy(
            id = existing.id,
            subtotal = finalSubtotal,
            discountAmount = finalDiscount,
            taxAmount = finalTax,
            finalTotal = finalTotal,
            paidAmount = finalPaid,
            remainingBalance = finalRemaining
        )
    }

    suspend fun insertInvoiceItemsDirect(items: List<InvoiceItem>) {
        invoiceDao.insertInvoiceItems(items)
    }

    suspend fun insertStockMovementsDirect(movements: List<StockMovement>) {
        stockDao.insertMovements(movements)
    }

    suspend fun insertTransactionsDirect(transactions: List<FinancialTransaction>) {
        transactionDao.insertTransactions(transactions)
    }

    suspend fun insertChequesDirect(cheques: List<Cheque>) {
        chequeDao.insertCheques(cheques)
    }

    // --- ChequeBooks Operations ---
    suspend fun saveChequeBook(book: ChequeBook): Long {
        require(book.seriesNumber.isNotBlank()) { "شناسه یا سری دسته‌چک الزامی است." }
        require(book.startNumber <= book.endNumber) { "شماره شروع دسته‌چک باید کوچکتر یا مساوی شماره پایان باشد." }
        require(book.totalLeaves > 0) { "تعداد کل برگ‌ها باید بزرگتر از صفر باشد." }
        return if (book.id == 0L) {
            chequeBookDao.insertChequeBook(book)
        } else {
            chequeBookDao.updateChequeBook(book)
            book.id
        }
    }

    suspend fun deleteChequeBook(book: ChequeBook) = database.withTransaction {
        val current = chequeBookDao.getChequeBookByIdDirect(book.id)
            ?: return@withTransaction
        val linkedCheques = chequeBookDao.countLinkedCheques(current.id)
        require(linkedCheques == 0 && current.usedLeaves == 0) {
            "این دسته‌چک دارای برگ استفاده‌شده یا چک ثبت‌شده است و قابل حذف نیست. برای حفظ سوابق، ابتدا آن را غیرفعال کنید."
        }
        chequeBookDao.deleteChequeBook(current)
    }

    suspend fun getChequeBookById(id: Long): ChequeBook? {
        return chequeBookDao.getChequeBookByIdDirect(id)
    }

    fun getChequeBooksForAccount(accountId: Long): Flow<List<ChequeBook>> {
        return chequeBookDao.getChequeBooksForAccount(accountId)
    }

    suspend fun insertChequeBooksDirect(books: List<ChequeBook>) {
        chequeBookDao.insertChequeBooks(books)
    }

    // --- Loans & installments ---
    suspend fun saveLoan(loan: Loan): Long = if (loan.id == 0L) loanDao.insertLoan(loan) else { loanDao.updateLoan(loan); loan.id }
    suspend fun deleteLoan(loan: Loan) = loanDao.deleteLoan(loan)
    suspend fun addLoanInstallment(item: LoanInstallment): Long = loanDao.insertInstallment(item)
    suspend fun updateLoanInstallment(item: LoanInstallment) = loanDao.updateInstallment(item)
    suspend fun setLoanInstallmentPaid(item: LoanInstallment, paid: Boolean) = loanDao.setInstallmentPaid(item.id, paid, if (paid) System.currentTimeMillis() else null)
    suspend fun deleteLoanInstallment(id: Long) = loanDao.deleteInstallment(id)
    fun getInstallments(loanId: Long): Flow<List<LoanInstallment>> = loanDao.getInstallments(loanId)

    // --- Operation history ---
    suspend fun recordAudit(action: String, entityType: String, entityId: Long?, description: String, dateShamsi: String) {
        auditLogDao.insert(AuditLog(action = action, entityType = entityType, entityId = entityId, description = description, dateShamsi = dateShamsi))
    }

    // --- Notes Operations ---
    suspend fun saveNote(note: Note): Long {
        require(note.title.isNotBlank()) { "عنوان یادداشت نمی‌تواند خالی باشد." }
        return if (note.id == 0L) {
            noteDao.insertNote(note)
        } else {
            noteDao.updateNote(note)
            note.id
        }
    }

    suspend fun deleteNote(note: Note) {
        noteDao.deleteNote(note)
    }

    suspend fun setNoteStatus(noteId: Long, isDone: Boolean) {
        noteDao.setNoteStatus(noteId, isDone)
    }

    suspend fun setNotePinned(noteId: Long, isPinned: Boolean) {
        noteDao.setNotePinned(noteId, isPinned)
    }

    fun searchNotes(query: String): Flow<List<Note>> = noteDao.searchNotes(query)

    fun getUpcomingReminderNotes(dueLimit: String): Flow<List<Note>> =
        noteDao.getUpcomingReminderNotes(dueLimit)

    suspend fun insertNotesDirect(notes: List<Note>) { noteDao.insertNotes(notes) }
    suspend fun insertLoansDirect(items: List<Loan>) { loanDao.insertLoans(items) }
    suspend fun insertLoanInstallmentsDirect(items: List<LoanInstallment>) { loanDao.insertInstallments(items) }
    suspend fun insertAuditLogsDirect(items: List<AuditLog>) { auditLogDao.insertAll(items) }

    suspend fun getAllDataForBackup(): Map<String, Any> {
        val settings = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
        // Strip sensitive credentials so password, salt, and raw PIN never leave the device
        val sanitizedSettings = settings.copy(
            pinCode = "",
            passwordHash = ""
        )
        return mapOf(
            "customers" to customerDao.getAllCustomersDirect(),
            "products" to productDao.getAllProductsDirect(),
            "invoices" to invoiceDao.getAllInvoicesDirect(),
            "invoice_items" to invoiceDao.getAllInvoiceItemsDirect(),
            "stock_movements" to stockDao.getAllMovementsDirect(),
            "transactions" to transactionDao.getAllTransactionsDirect(),
            "accounts" to accountAndSettingsDao.getAllAccountsDirect(),
            "settings" to sanitizedSettings,
            "cheques" to chequeDao.getAllChequesDirect(),
            "payments" to invoiceDao.getAllInvoicePaymentsDirect(),
            "cheque_books" to chequeBookDao.getAllChequeBooksDirect(),
            "notes" to noteDao.getAllNotesDirect(),
            "loans" to loanDao.getAllLoansDirect(),
            "loan_installments" to loanDao.getAllInstallmentsDirect(),
            "audit_logs" to auditLogDao.getAllDirect()
        )
    }

    companion object {
        /**
         * Filters out transactions already represented inside a customer's invoice ledger cards
         * so customer statements never duplicate invoice payments or invoice-linked cheque events.
         */
        fun filterDirectCustomerTransactions(
            invoices: List<Invoice>,
            transactions: List<FinancialTransaction>
        ): List<FinancialTransaction> {
            val invoiceNumbers = invoices.map { it.invoiceNumber }.toSet()
            return transactions.filter { tx ->
                tx.referenceInvoiceNumber.isBlank() || tx.referenceInvoiceNumber !in invoiceNumbers
            }
        }
    }
}
