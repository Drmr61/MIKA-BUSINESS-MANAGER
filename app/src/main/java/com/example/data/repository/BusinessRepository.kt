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
    private val chequeTransferDao = database.chequeTransferDao()
    private val noteDao = database.noteDao()
    private val loanDao = database.loanDao()
    private val auditLogDao = database.auditLogDao()
    private val inventoryCostDao = database.inventoryCostDao()
    private val returnedChequeCaseDao = database.returnedChequeCaseDao()

    private suspend fun recordChequeTransfer(
        cheque: Cheque,
        destinationType: String,
        recipientName: String,
        transferDateShamsi: String,
        notes: String = "",
        destinationInvoiceId: Long? = null,
        destinationInvoicePaymentId: Long? = null,
        destinationFinancialTransactionId: Long? = null
    ) {
        require(cheque.type == ChequeType.RECEIVABLE && cheque.amount > 0L) {
            "اطلاعات چک دریافتی برای ثبت گردش معتبر نیست."
        }
        require(chequeTransferDao.getActiveTransferForChequeDirect(cheque.id) == null) {
            "برای این چک قبلاً یک واگذاری فعال ثبت شده است."
        }
        // A cheque can legitimately be referenced by a source sale payment and a
        // destination purchase payment. The source link must never depend on an
        // unordered chequeId-only LIMIT 1 query.
        val sourcePayment = cheque.invoiceId?.let { sourceInvoiceId ->
            invoiceDao.getPaymentByChequeIdAndInvoiceDirect(cheque.id, sourceInvoiceId)
                ?: throw IllegalArgumentException(
                    "پرداخت مبدأ چک در فاکتور اصلی پیدا نشد؛ برای جلوگیری از ثبت گردش ناقص، عملیات متوقف شد."
                )
        }
        sourcePayment?.let { payment ->
            require(
                payment.invoiceId == cheque.invoiceId &&
                    payment.amount == cheque.amount &&
                    payment.method in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) &&
                    (payment.trackingNumber.isBlank() || payment.trackingNumber == cheque.chequeNumber)
            ) {
                "پرداخت مبدأ چک با فاکتور، مبلغ یا شماره چک تطابق ندارد؛ ثبت گردش متوقف شد."
            }
        }
        chequeTransferDao.insertTransfer(
            ChequeTransferRecord(
                chequeId = cheque.id,
                sourceInvoiceId = cheque.invoiceId,
                sourceInvoicePaymentId = sourcePayment?.id,
                destinationType = destinationType,
                destinationInvoiceId = destinationInvoiceId,
                destinationInvoicePaymentId = destinationInvoicePaymentId,
                destinationFinancialTransactionId = destinationFinancialTransactionId,
                recipientName = recipientName.trim(),
                amount = cheque.amount,
                transferredDateShamsi = transferDateShamsi,
                notes = notes.trim()
            )
        )
    }

    // --- Flows for UI ---
    val allCustomers: Flow<List<Customer>> = customerDao.getAllCustomers()
    val allProducts: Flow<List<Product>> = productDao.getAllProducts()
    val lowStockProducts: Flow<List<Product>> = productDao.getLowStockProducts()
    val allInvoices: Flow<List<Invoice>> = invoiceDao.getAllInvoices()
    val allInvoiceItems: Flow<List<InvoiceItem>> = invoiceDao.getAllInvoiceItems()
    val allInventoryCostBalances: Flow<List<InventoryCostBalance>> = inventoryCostDao.observeAllBalances()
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
    suspend fun saveCustomer(customer: Customer): Long = database.withTransaction {
        val isNew = customer.id == 0L
        val savedId = if (isNew) {
            customerDao.insertCustomer(customer)
        } else {
            val current = customerDao.getCustomerByIdDirect(customer.id)
                ?: throw IllegalArgumentException("طرف حساب موردنظر یافت نشد.")
            // Running balances are changed only by invoices and financial transactions.
            // A stale edit form must never overwrite the live accounting balance.
            customerDao.updateCustomer(customer.copy(currentBalance = current.currentBalance))
            current.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ایجاد طرف حساب" else "ویرایش طرف حساب",
            entityType = "طرف حساب",
            entityId = savedId,
            description = "اطلاعات طرف حساب ${customer.name} ذخیره شد"
        )
        savedId
    }

    suspend fun deleteCustomer(customer: Customer) = database.withTransaction {
        val current = customerDao.getCustomerByIdDirect(customer.id)
            ?: return@withTransaction
        require(current.currentBalance == 0L) {
            "این طرف حساب مانده بدهکار یا بستانکار دارد و قابل حذف نیست."
        }
        val hasInvoices = invoiceDao.getAllInvoicesDirect().any { it.customerId == current.id }
        val hasTransactions = transactionDao.getAllTransactionsDirect().any { it.customerId == current.id }
        val hasCheques = chequeDao.getAllChequesDirect().any { it.customerId == current.id }
        require(!hasInvoices && !hasTransactions && !hasCheques) {
            "این طرف حساب سابقه فاکتور، تراکنش یا چک دارد؛ برای حفظ سوابق مالی، حذف آن مجاز نیست."
        }
        insertAuditInCurrentTransaction(
            action = "حذف طرف حساب",
            entityType = "طرف حساب",
            entityId = current.id,
            description = "طرف حساب ${current.name} حذف شد"
        )
        customerDao.deleteCustomer(current)
    }

    // --- Products ---
    suspend fun saveProduct(product: Product): Long = database.withTransaction {
        require(product.currentStock.isFinite()) { "موجودی کالا باید عدد معتبر باشد." }
        val isNew = product.id == 0L
        val savedId = if (isNew) {
            val initialStock = if (product.isService) 0.0 else product.currentStock
            val normalizedProduct = product.copy(currentStock = initialStock)
            val id = productDao.insertProduct(normalizedProduct)
            if (initialStock != 0.0) {
                val movementType = if (initialStock > 0.0) "ورود_دستی" else "خروج_دستی"
                stockDao.insertMovement(
                    StockMovement(
                        productId = id,
                        productName = normalizedProduct.name,
                        type = movementType,
                        quantity = initialStock,
                        previousStock = 0.0,
                        newStock = initialStock,
                        unitPrice = normalizedProduct.purchasePrice,
                        reason = "ثبت موجودی اولیه هنگام تعریف کالا",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = PersianDateHelper.getTodayPersianString()
                    )
                )
            }
            id
        } else {
            val current = productDao.getProductByIdDirect(product.id)
                ?: throw IllegalArgumentException("کالای موردنظر یافت نشد.")
            if (!current.isService && product.isService) {
                require(current.currentStock == 0.0) {
                    "برای تبدیل کالا به خدمت، ابتدا موجودی آن را از طریق عملیات انبار تعیین تکلیف کنید."
                }
                val hasInvoiceHistory = invoiceDao.getAllInvoiceItemsDirect().any { it.productId == current.id }
                val hasStockHistory = stockDao.getAllMovementsDirect().any { it.productId == current.id }
                require(!hasInvoiceHistory && !hasStockHistory) {
                    "کالایی که سابقه فاکتور یا گردش انبار دارد، قابل تبدیل به خدمت نیست؛ برای حفظ سوابق آن را به‌صورت کالا نگه دارید."
                }
            }
            // Stock is changed only through stock-adjustment or invoice workflows.
            // Ignore stale/edited stock values submitted by the product information form.
            productDao.updateProduct(product.copy(currentStock = current.currentStock))
            current.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ایجاد کالا" else "ویرایش کالا",
            entityType = "کالا",
            entityId = savedId,
            description = "اطلاعات کالا ${product.name} ذخیره شد"
        )
        savedId
    }

    suspend fun deleteProduct(product: Product) = database.withTransaction {
        val current = productDao.getProductByIdDirect(product.id)
            ?: return@withTransaction
        require(current.currentStock == 0.0) {
            "موجودی این کالا صفر نیست؛ ابتدا موجودی آن را تعیین تکلیف کنید."
        }
        val hasInvoiceHistory = invoiceDao.getAllInvoiceItemsDirect().any { it.productId == current.id }
        val hasStockHistory = stockDao.getAllMovementsDirect().any { it.productId == current.id }
        require(!hasInvoiceHistory && !hasStockHistory) {
            "این کالا سابقه فاکتور یا گردش انبار دارد؛ برای حفظ سوابق، حذف آن مجاز نیست."
        }
        insertAuditInCurrentTransaction(
            action = "حذف کالا",
            entityType = "کالا",
            entityId = current.id,
            description = "کالا ${current.name} حذف شد"
        )
        productDao.deleteProduct(current)
    }

    // --- Accounts & Settings ---
    suspend fun saveAccount(account: BankAccount): Long = database.withTransaction {
        val isNew = account.id == 0L
        val savedId = if (isNew) {
            accountAndSettingsDao.insertAccount(account)
        } else {
            val current = accountAndSettingsDao.getAccountByIdDirect(account.id)
                ?: throw IllegalArgumentException("حساب بانکی موردنظر یافت نشد.")
            // Account balances are ledger-controlled; editing account details must not
            // silently replace the balance with a stale value from the UI.
            accountAndSettingsDao.updateAccount(account.copy(currentBalance = current.currentBalance))
            current.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ایجاد حساب" else "ویرایش حساب",
            entityType = "حساب بانکی",
            entityId = savedId,
            description = "حساب ${account.title} ذخیره شد"
        )
        savedId
    }

    suspend fun deleteAccount(account: BankAccount) = database.withTransaction {
        val current = accountAndSettingsDao.getAccountByIdDirect(account.id)
            ?: return@withTransaction

        require(current.currentBalance == 0L) {
            "حساب «${current.title}» موجودی غیرصفر دارد. ابتدا موجودی آن را تعیین تکلیف کنید یا حساب را غیرفعال کنید."
        }

        val hasTransactionHistory =
            transactionDao.getTransactionsForAccountDirect(current.id).isNotEmpty()
        val hasInvoicePaymentHistory =
            invoiceDao.getAllInvoicePaymentsDirect().any { it.bankAccountId == current.id }
        val hasInvoiceHistory =
            invoiceDao.getAllInvoicesDirect().any { it.bankAccountId == current.id }
        val hasChequeHistory =
            chequeDao.getAllChequesDirect().any { it.depositedBankAccountId == current.id }
        val hasChequeBookHistory =
            chequeBookDao.getAllChequeBooksDirect().any { it.bankAccountId == current.id }

        require(
            !hasTransactionHistory &&
                !hasInvoicePaymentHistory &&
                !hasInvoiceHistory &&
                !hasChequeHistory &&
                !hasChequeBookHistory
        ) {
            "این حساب سابقه مالی، فاکتور یا چک مرتبط دارد و حذف آن مجاز نیست. برای حفظ سوابق، حساب را غیرفعال کنید."
        }

        insertAuditInCurrentTransaction(
            action = "حذف حساب",
            entityType = "حساب بانکی",
            entityId = current.id,
            description = "حساب ${current.title} حذف شد"
        )
        accountAndSettingsDao.deleteAccount(current)
    }

    suspend fun updateSettings(settings: BusinessSettings) = database.withTransaction {
        accountAndSettingsDao.insertOrUpdateSettings(settings)
        insertAuditInCurrentTransaction(
            action = "ویرایش تنظیمات",
            entityType = "تنظیمات",
            entityId = settings.id.toLong(),
            description = "تنظیمات کسب‌وکار تغییر کرد"
        )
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
        require(items.all { it.quantity.isFinite() && it.quantity > 0.0 }) {
            "مقدار هر قلم فاکتور باید عددی معتبر و بزرگتر از صفر باشد."
        }
        val settings = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
        val normalizedInvoice = invoice.copy(
            // Invoice dates are automatic when omitted; explicit dates are always validated.
            dateShamsi = normalizeAndValidateChequeDate(
                invoice.dateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }
            ),
            dueDateShamsi = invoice.dueDateShamsi.takeIf { it.isNotBlank() }
                ?.let(::normalizeAndValidateChequeDate).orEmpty()
        )
        // Enforce tax integrity at the persistence boundary as well as in Compose.
        // Keep legacy positive tax amounts with a migrated 0% field editable.
        validateInvoiceTaxFields(normalizedInvoice.taxAmount, normalizedInvoice.taxPercent)

        require(
            normalizedInvoice.type == "خرید" || normalizedInvoice.type == "برگشت_خرید" ||
                normalizedInvoice.purchaseTaxRecoverable == null
        ) {
            "نحوه برخورد مالیات قابل استرداد فقط برای فاکتور خرید یا برگشت خرید قابل ثبت است."
        }
        if (normalizedInvoice.type == "خرید" && normalizedInvoice.taxAmount > 0L) {
            require(normalizedInvoice.purchaseTaxRecoverable != null) {
                "برای محاسبه بهای تمام‌شده، وضعیت قابل استرداد بودن مالیات فاکتور خرید را مشخص کنید."
            }
        }

        // A sales return must point to one finalized original sale and to its exact
        // source lines. Validate cumulative returned quantities before any stock,
        // customer-balance, cheque, or ledger effects are changed.
        val sourceItemsById: Map<Long, InvoiceItem> = if (normalizedInvoice.type == "برگشت_فروش") {
            val sourceInvoiceId = normalizedInvoice.sourceInvoiceId
                ?: throw IllegalArgumentException("برای برگشت فروش باید فاکتور فروش اصلی انتخاب شود.")
            val sourceInvoice = invoiceDao.getInvoiceByIdDirect(sourceInvoiceId)
                ?: throw IllegalArgumentException("فاکتور فروش اصلی یافت نشد.")
            require(sourceInvoice.type == "فروش" && sourceInvoice.status == "قطعی") {
                "فقط از فاکتور فروش قطعی می‌توان برگشت ثبت کرد."
            }
            require(normalizedInvoice.customerId == sourceInvoice.customerId) {
                "طرف حساب برگشت باید با مشتری فاکتور اصلی یکسان باشد."
            }
            if (normalizedInvoice.id > 0L) {
                val existingReturn = invoiceDao.getInvoiceByIdDirect(normalizedInvoice.id)
                    ?: throw IllegalArgumentException("فاکتور برگشت برای ویرایش یافت نشد.")
                require(existingReturn.sourceInvoiceId == sourceInvoiceId) {
                    "فاکتور اصلی برگشت پس از ثبت قابل تغییر نیست."
                }
            }

            val allInvoices = invoiceDao.getAllInvoicesDirect()
            val allItems = invoiceDao.getAllInvoiceItemsDirect()
            val sourceItems = invoiceDao.getItemsForInvoiceDirect(sourceInvoiceId).associateBy { it.id }
            val sourceProductIds = sourceItems.values.map { it.productId }.toSet()
            val legacyReturnIds = allInvoices.asSequence()
                .filter {
                    it.type == "برگشت_فروش" &&
                        it.sourceInvoiceId == null &&
                        it.customerId == sourceInvoice.customerId &&
                        it.status == "قطعی"
                }
                .map { it.id }
                .toSet()
            require(allItems.none { it.invoiceId in legacyReturnIds && it.productId in sourceProductIds }) {
                "برای این مشتری برگشت فروش قدیمیِ بدون اتصال به فاکتور اصلی وجود دارد؛ برای جلوگیری از برگشت بیش‌ازحد، ابتدا سوابق قدیمی باید تطبیق داده شوند."
            }
            val priorReturnIds = allInvoices.asSequence()
                .filter {
                    it.type == "برگشت_فروش" &&
                        it.sourceInvoiceId == sourceInvoiceId &&
                        it.id != normalizedInvoice.id &&
                        it.status == "قطعی"
                }
                .map { it.id }
                .toSet()
            val priorReturnsBySourceItem = allItems.asSequence()
                .filter { it.invoiceId in priorReturnIds && it.sourceInvoiceItemId != null }
                .groupBy { it.sourceInvoiceItemId!! }
                .mapValues { (_, rows) -> MovingAverageCosting.sumQuantities(rows.map { it.quantity }) }
            val priorReturnInvoices = allInvoices.filter { it.id in priorReturnIds }
            val priorReturnedTaxableBase = sumInvoiceAmounts(priorReturnInvoices.map {
                Math.subtractExact(it.subtotal, it.discountAmount).coerceAtLeast(0L)
            })
            val priorAllocatedReturnTax = sumInvoiceAmounts(priorReturnInvoices.map { it.taxAmount })
            require(items.isNotEmpty()) { "برای برگشت فروش حداقل یک قلم باید انتخاب شود." }
            require(items.all { it.sourceInvoiceItemId != null }) {
                "هر قلم برگشت باید به ردیف متناظر در فاکتور فروش اصلی متصل باشد."
            }
            require(items.mapNotNull { it.sourceInvoiceItemId }.distinct().size == items.size) {
                "یک ردیف از فاکتور اصلی نمی‌تواند در یک برگشت چند بار تکرار شود."
            }
            items.forEach { returnedItem ->
                val sourceItemId = returnedItem.sourceInvoiceItemId!!
                val sourceItem = sourceItems[sourceItemId]
                    ?: throw IllegalArgumentException("ردیف انتخاب‌شده متعلق به فاکتور فروش اصلی نیست.")
                require(returnedItem.productId == sourceItem.productId) {
                    "کالای برگشتی با کالای ردیف اصلی مطابقت ندارد."
                }
                require(returnedItem.unitPrice == sourceItem.unitPrice) {
                    "قیمت فروش کالای برگشتی باید مطابق فاکتور اصلی باشد."
                }
                require(sourceItem.quantity > 0.0) {
                    "مقدار ردیف اصلی برای محاسبه برگشت معتبر نیست."
                }
                val expectedLineDiscount = prorateInvoiceLineDiscount(
                    sourceDiscountAmount = sourceItem.discount,
                    returnedQuantity = returnedItem.quantity,
                    sourceQuantity = sourceItem.quantity
                )
                val rawLineGross = calculateInvoiceLineGrossAmount(returnedItem.quantity, sourceItem.unitPrice)
                val expectedLineTotal = Math.subtractExact(rawLineGross, expectedLineDiscount).coerceAtLeast(0L)
                require(returnedItem.discount == expectedLineDiscount && returnedItem.totalPrice == expectedLineTotal) {
                    "تخفیف و مبلغ ردیف برگشت باید متناسب با ردیف فاکتور اصلی باشد."
                }
                val alreadyReturned = priorReturnsBySourceItem[sourceItemId] ?: 0.0
                require(alreadyReturned + returnedItem.quantity <= sourceItem.quantity + 1e-9) {
                    "مقدار برگشتی از مقدار فروخته‌شده در فاکتور اصلی بیشتر است."
                }
            }
            val returnSubtotal = sumInvoiceAmounts(items.map { it.totalPrice })
            require(normalizedInvoice.subtotal == returnSubtotal) {
                "جمع اقلام برگشت با مبلغ ردیف‌ها برابر نیست."
            }
            val expectedInvoiceDiscount = if (sourceInvoice.subtotal > 0L) {
                prorateInvoiceReturnDiscount(
                    sourceDiscountAmount = sourceInvoice.discountAmount,
                    returnedSubtotal = returnSubtotal,
                    sourceSubtotal = sourceInvoice.subtotal
                )
            } else 0L
            require(normalizedInvoice.discountAmount == expectedInvoiceDiscount) {
                "تخفیف برگشت باید متناسب با تخفیف فاکتور اصلی باشد."
            }
            val returnAfterDiscount = (returnSubtotal - expectedInvoiceDiscount).coerceAtLeast(0L)
            val sourceNetBeforeTax = Math.subtractExact(sourceInvoice.subtotal, sourceInvoice.discountAmount).coerceAtLeast(0L)
            val expectedReturnTax = if (sourceNetBeforeTax > 0L) {
                allocateCumulativeInvoiceReturnTaxAmount(
                    sourceTaxAmount = sourceInvoice.taxAmount,
                    priorReturnedTaxableBase = priorReturnedTaxableBase,
                    currentReturnedTaxableBase = returnAfterDiscount,
                    sourceTaxableBase = sourceNetBeforeTax,
                    priorAllocatedTaxAmount = priorAllocatedReturnTax
                )
            } else 0L
            require(normalizedInvoice.taxAmount == expectedReturnTax &&
                normalizedInvoice.finalTotal == Math.addExact(returnAfterDiscount, expectedReturnTax)
            ) {
                "مالیات و مبلغ نهایی برگشت باید متناسب با فاکتور فروش اصلی باشد."
            }
            sourceItems
        } else if (normalizedInvoice.type == "برگشت_خرید") {
            val sourceInvoiceId = normalizedInvoice.sourceInvoiceId
                ?: throw IllegalArgumentException("برای برگشت خرید باید فاکتور خرید اصلی انتخاب شود.")
            val sourceInvoice = invoiceDao.getInvoiceByIdDirect(sourceInvoiceId)
                ?: throw IllegalArgumentException("فاکتور خرید اصلی یافت نشد.")
            require(sourceInvoice.type == "خرید" && sourceInvoice.status == "قطعی") {
                "فقط از فاکتور خرید قطعی می‌توان برگشت ثبت کرد."
            }
            require(normalizedInvoice.customerId == sourceInvoice.customerId) {
                "تأمین‌کننده برگشت باید با تأمین‌کننده فاکتور اصلی یکسان باشد."
            }
            require(normalizedInvoice.purchaseTaxRecoverable == sourceInvoice.purchaseTaxRecoverable) {
                "نحوه برخورد مالیات در برگشت خرید باید دقیقاً مطابق فاکتور خرید اصلی باشد."
            }
            if (normalizedInvoice.id > 0L) {
                val existingReturn = invoiceDao.getInvoiceByIdDirect(normalizedInvoice.id)
                    ?: throw IllegalArgumentException("فاکتور برگشت خرید برای ویرایش یافت نشد.")
                require(existingReturn.sourceInvoiceId == sourceInvoiceId) {
                    "فاکتور اصلی برگشت خرید پس از ثبت قابل تغییر نیست."
                }
            }

            val allInvoices = invoiceDao.getAllInvoicesDirect()
            val allItems = invoiceDao.getAllInvoiceItemsDirect()
            val sourceItems = invoiceDao.getItemsForInvoiceDirect(sourceInvoiceId).associateBy { it.id }
            val sourceProductIds = sourceItems.values.map { it.productId }.toSet()
            val legacyReturnIds = allInvoices.asSequence()
                .filter {
                    it.type == "برگشت_خرید" &&
                        it.sourceInvoiceId == null &&
                        it.customerId == sourceInvoice.customerId &&
                        it.status == "قطعی"
                }
                .map { it.id }
                .toSet()
            require(allItems.none { it.invoiceId in legacyReturnIds && it.productId in sourceProductIds }) {
                "برای این تأمین‌کننده برگشت خرید قدیمیِ بدون اتصال به فاکتور اصلی وجود دارد؛ ابتدا سوابق قدیمی باید تطبیق داده شوند."
            }
            val priorReturnIds = allInvoices.asSequence()
                .filter {
                    it.type == "برگشت_خرید" &&
                        it.sourceInvoiceId == sourceInvoiceId &&
                        it.id != normalizedInvoice.id &&
                        it.status == "قطعی"
                }
                .map { it.id }
                .toSet()
            val priorReturnsBySourceItem = allItems.asSequence()
                .filter { it.invoiceId in priorReturnIds && it.sourceInvoiceItemId != null }
                .groupBy { it.sourceInvoiceItemId!! }
                .mapValues { (_, rows) -> MovingAverageCosting.sumQuantities(rows.map { it.quantity }) }
            val priorReturnInvoices = allInvoices.filter { it.id in priorReturnIds }
            val priorReturnedTaxableBase = sumInvoiceAmounts(priorReturnInvoices.map {
                Math.subtractExact(it.subtotal, it.discountAmount).coerceAtLeast(0L)
            })
            val priorAllocatedReturnTax = sumInvoiceAmounts(priorReturnInvoices.map { it.taxAmount })
            require(items.isNotEmpty()) { "برای برگشت خرید حداقل یک قلم باید انتخاب شود." }
            require(items.all { it.sourceInvoiceItemId != null }) {
                "هر قلم برگشت خرید باید به ردیف متناظر در فاکتور خرید اصلی متصل باشد."
            }
            require(items.mapNotNull { it.sourceInvoiceItemId }.distinct().size == items.size) {
                "یک ردیف از فاکتور خرید اصلی نمی‌تواند در یک برگشت چند بار تکرار شود."
            }
            items.forEach { returnedItem ->
                val sourceItemId = returnedItem.sourceInvoiceItemId!!
                val sourceItem = sourceItems[sourceItemId]
                    ?: throw IllegalArgumentException("ردیف انتخاب‌شده متعلق به فاکتور خرید اصلی نیست.")
                require(returnedItem.productId == sourceItem.productId) {
                    "کالای برگشتی با کالای ردیف خرید اصلی مطابقت ندارد."
                }
                require(returnedItem.unitPrice == sourceItem.unitPrice) {
                    "قیمت خرید کالای برگشتی باید مطابق فاکتور اصلی باشد."
                }
                require(sourceItem.quantity > 0.0) {
                    "مقدار ردیف خرید اصلی برای محاسبه برگشت معتبر نیست."
                }
                val expectedLineDiscount = prorateInvoiceLineDiscount(
                    sourceDiscountAmount = sourceItem.discount,
                    returnedQuantity = returnedItem.quantity,
                    sourceQuantity = sourceItem.quantity
                )
                val rawLineGross = calculateInvoiceLineGrossAmount(returnedItem.quantity, sourceItem.unitPrice)
                val expectedLineTotal = Math.subtractExact(rawLineGross, expectedLineDiscount).coerceAtLeast(0L)
                require(returnedItem.discount == expectedLineDiscount && returnedItem.totalPrice == expectedLineTotal) {
                    "تخفیف و مبلغ ردیف برگشت خرید باید متناسب با ردیف فاکتور اصلی باشد."
                }
                val alreadyReturned = priorReturnsBySourceItem[sourceItemId] ?: 0.0
                require(alreadyReturned + returnedItem.quantity <= sourceItem.quantity + 1e-9) {
                    "مقدار برگشتی از مقدار خریداری‌شده در فاکتور اصلی بیشتر است."
                }
            }
            val returnSubtotal = sumInvoiceAmounts(items.map { it.totalPrice })
            require(normalizedInvoice.subtotal == returnSubtotal) {
                "جمع اقلام برگشت خرید با مبلغ ردیف‌ها برابر نیست."
            }
            val expectedInvoiceDiscount = if (sourceInvoice.subtotal > 0L) {
                prorateInvoiceReturnDiscount(
                    sourceDiscountAmount = sourceInvoice.discountAmount,
                    returnedSubtotal = returnSubtotal,
                    sourceSubtotal = sourceInvoice.subtotal
                )
            } else 0L
            require(normalizedInvoice.discountAmount == expectedInvoiceDiscount) {
                "تخفیف برگشت خرید باید متناسب با تخفیف فاکتور اصلی باشد."
            }
            val returnAfterDiscount = (returnSubtotal - expectedInvoiceDiscount).coerceAtLeast(0L)
            val sourceNetBeforeTax = Math.subtractExact(sourceInvoice.subtotal, sourceInvoice.discountAmount).coerceAtLeast(0L)
            val expectedReturnTax = if (sourceNetBeforeTax > 0L) {
                allocateCumulativeInvoiceReturnTaxAmount(
                    sourceTaxAmount = sourceInvoice.taxAmount,
                    priorReturnedTaxableBase = priorReturnedTaxableBase,
                    currentReturnedTaxableBase = returnAfterDiscount,
                    sourceTaxableBase = sourceNetBeforeTax,
                    priorAllocatedTaxAmount = priorAllocatedReturnTax
                )
            } else 0L
            require(normalizedInvoice.taxAmount == expectedReturnTax &&
                normalizedInvoice.finalTotal == Math.addExact(returnAfterDiscount, expectedReturnTax)
            ) {
                "مالیات و مبلغ نهایی برگشت خرید باید متناسب با فاکتور خرید اصلی باشد."
            }
            sourceItems
        } else {
            require(normalizedInvoice.sourceInvoiceId == null && items.all { it.sourceInvoiceItemId == null }) {
                "اتصال به فاکتور اصلی فقط برای اسناد برگشت فروش یا برگشت خرید مجاز است."
            }
            emptyMap()
        }

        // Ordinary itemized invoices must be arithmetically self-consistent at the
        // repository boundary; otherwise customer balances and reports could trust a
        // finalTotal that does not match the persisted item rows.
        if (normalizedInvoice.type in listOf("فروش", "خرید") &&
            normalizedInvoice.status == "قطعی" &&
            items.isNotEmpty()
        ) {
            validateInvoiceTotals(
                itemAmounts = items.map { it.totalPrice },
                subtotal = normalizedInvoice.subtotal,
                discountAmount = normalizedInvoice.discountAmount,
                taxAmount = normalizedInvoice.taxAmount,
                finalTotal = normalizedInvoice.finalTotal
            )
        }

        val preservedClearedChequeIds = mutableSetOf<Long>()
        // Editing must not move a historical invoice to the current time: inventory-cost
        // replay is ordered by this timestamp, so retain the persisted chronology.
        var effectiveTimestamp = normalizedInvoice.timestamp
        val effectiveInvoiceNumber: String
        var originalItemsById: Map<Long, InvoiceItem> = emptyMap()
        val invoiceId = if (invoice.id == 0L) {
            require(invoice.invoiceNumber.isNotBlank()) { "شماره فاکتور الزامی است." }
            val duplicateInvoice = invoiceDao.getInvoiceByNumberDirect(invoice.invoiceNumber)
            require(duplicateInvoice == null) { "شماره فاکتور ${invoice.invoiceNumber} قبلاً ثبت شده است." }
            effectiveInvoiceNumber = invoice.invoiceNumber
            // Negative stock is allowed by business rule. The invoice UI warns the user,
            // while inventory movements below record the resulting negative balance.
            invoiceDao.insertInvoice(normalizedInvoice)
        } else {
            val existingInvoice = invoiceDao.getInvoiceByIdDirect(invoice.id)
                ?: throw IllegalArgumentException("فاکتور موردنظر برای ویرایش یافت نشد.")
            require(existingInvoice.status != "باطل شده") { "فاکتور باطل‌شده قابل ویرایش مجدد نیست." }
            effectiveTimestamp = existingInvoice.timestamp
            if (existingInvoice.type == "فروش" && items.isEmpty()) {
                val existingItems = invoiceDao.getItemsForInvoiceDirect(existingInvoice.id)
                require(existingItems.isEmpty()) {
                    "این فاکتور فروش قبلاً دارای اقلام است؛ حذف همه اقلام مجاز نیست. برای مرجوعی کالا از فاکتور برگشت از فروش استفاده کنید."
                }
                // A receipt-only sales document may be edited, but its existing
                // receipt rows must remain intact so bank/customer history is not rewritten.
                val originalPayments = invoiceDao.getPaymentsForInvoiceDirect(existingInvoice.id)
                require(payments == originalPayments) {
                    "دریافت‌های ثبت‌شده در سند دریافت بدون قلم قابل حذف یا جایگزینی نیستند."
                }
            }
            val relatedReturnType = when (existingInvoice.type) {
                "فروش" -> "برگشت_فروش"
                "خرید" -> "برگشت_خرید"
                else -> null
            }
            if (relatedReturnType != null) {
                val hasFinalizedReturns = invoiceDao.getAllInvoicesDirect().any {
                    it.type == relatedReturnType &&
                        it.sourceInvoiceId == existingInvoice.id &&
                        it.status == "قطعی"
                }
                require(!hasFinalizedReturns) {
                    "این فاکتور اصلی دارای برگشت قطعی است؛ برای حفظ ارتباط تاریخی و محاسبات انبار و حساب طرف مقابل، ویرایش فاکتور اصلی مجاز نیست."
                }
            }
            effectiveInvoiceNumber = existingInvoice.invoiceNumber
            originalItemsById = invoiceDao.getItemsForInvoiceDirect(existingInvoice.id).associateBy { it.id }

            if (existingInvoice.status == "قطعی") {
                val existingCheques = getChequesOwnedByInvoice(existingInvoice)
                val existingClearedById = existingCheques
                    .filter { it.status == ChequeStatus.CLEARED }
                    .associateBy { it.id }
                val existingPaymentsByChequeId = invoiceDao.getPaymentsForInvoiceDirect(existingInvoice.id)
                    .filter { it.chequeId != null }
                    .associateBy { it.chequeId!! }
                payments.forEach { p ->
                    val cid = p.chequeId
                    if (p.method == PaymentMethod.CHEQUE && cid != null) {
                        val existingCleared = existingClearedById[cid]
                        val existingPayment = existingPaymentsByChequeId[cid]
                        // A cleared cheque can only survive an edit when its original
                        // payment row is retained byte-for-byte; changing or removing it
                        // would detach a completed bank settlement from the invoice.
                        if (existingCleared != null &&
                            existingPayment != null &&
                            p == existingPayment &&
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

            // Negative stock is allowed by business rule. The invoice UI warns the user,
            // and the inventory adjustment below records the resulting negative balance.

            // Keep original ID and invoiceNumber intact
            invoiceDao.updateInvoice(
                normalizedInvoice.copy(
                    id = existingInvoice.id,
                    invoiceNumber = effectiveInvoiceNumber,
                    timestamp = effectiveTimestamp
                )
            )
            existingInvoice.id
        }

        val finalInvoice = normalizedInvoice.copy(
            id = invoiceId,
            invoiceNumber = effectiveInvoiceNumber,
            timestamp = effectiveTimestamp
        )
        val mappedItems = items.map { item ->
            val previousItem = item.id.takeIf { it > 0L }?.let(originalItemsById::get)
            val sourceItem = if (normalizedInvoice.type in listOf("برگشت_فروش", "برگشت_خرید")) {
                item.sourceInvoiceItemId?.let(sourceItemsById::get)
                    ?: throw IllegalArgumentException("ردیف برگشت به فاکتور اصلی متصل نیست.")
            } else null
            val purchaseUnitCost = resolvePurchaseUnitCostSnapshot(
                isReturnLine = sourceItem != null,
                sourceLineCost = sourceItem?.purchaseUnitCost,
                isExistingLine = previousItem != null,
                previousLineCost = previousItem?.purchaseUnitCost,
                explicitlySuppliedCost = item.purchaseUnitCost
            )
            item.copy(
                invoiceId = invoiceId,
                purchaseUnitCost = purchaseUnitCost,
                productName = sourceItem?.productName ?: item.productName,
                unit = sourceItem?.unit ?: item.unit,
                unitPrice = sourceItem?.unitPrice ?: item.unitPrice,
                sourceInvoiceItemId = sourceItem?.id ?: item.sourceInvoiceItemId
            )
        }
        // Enforce line-level discount arithmetic for finalized ordinary invoices.
        // Historical rows that already violate this rule remain editable only when their
        // quantity, unit price, discount, and stored total are preserved byte-for-byte.
        if (finalInvoice.status == "قطعی" &&
            finalInvoice.type in listOf("فروش", "خرید") &&
            mappedItems.isNotEmpty()
        ) {
            mappedItems.forEach { item ->
                if (!isInvoiceLineAmountConsistent(
                        quantity = item.quantity,
                        unitPrice = item.unitPrice,
                        discount = item.discount,
                        totalPrice = item.totalPrice
                    )
                ) {
                    val previousItem = item.id.takeIf { it > 0L }?.let(originalItemsById::get)
                    val unchangedLegacyAmounts = previousItem != null &&
                        previousItem.quantity == item.quantity &&
                        previousItem.unitPrice == item.unitPrice &&
                        previousItem.discount == item.discount &&
                        previousItem.totalPrice == item.totalPrice
                    require(unchangedLegacyAmounts) {
                        "تخفیف هر ردیف باید غیرمنفی و حداکثر برابر مبلغ ناخالص همان ردیف باشد؛ مبلغ نهایی ردیف نیز باید دقیقاً پس از کسر تخفیف محاسبه شود."
                    }
                }
            }
        }

        val insertedItemIds = invoiceDao.insertInvoiceItems(mappedItems)
        require(insertedItemIds.size == mappedItems.size) {
            "شناسه ردیف‌های فاکتور پس از ذخیره‌سازی کامل دریافت نشد."
        }
        val persistedItems = mappedItems.mapIndexed { index, item -> item.copy(id = insertedItemIds[index]) }

        val mappedPayments = payments.map { it.copy(invoiceId = invoiceId, invoiceNumber = effectiveInvoiceNumber) }
        val persistedPayments: List<InvoicePayment> = if (mappedPayments.isNotEmpty()) {
            val insertedIds = invoiceDao.insertInvoicePayments(mappedPayments)
            mappedPayments.mapIndexed { index, payment -> payment.copy(id = insertedIds[index]) }
        } else emptyList()

        // If the invoice is finalized ("قطعی"), apply changes to Stock, Customer Balance, Accounts, and Cheques
        if (finalInvoice.status == "قطعی") {
            applyFinalizedInvoiceEffects(
                invoice = finalInvoice,
                items = persistedItems,
                payments = persistedPayments,
                preservedClearedChequeIds = preservedClearedChequeIds
            )
        }

        insertAuditInCurrentTransaction(
            action = if (invoice.id == 0L) "ثبت فاکتور" else "ویرایش فاکتور",
            entityType = "فاکتور",
            entityId = invoiceId,
            description = "${finalInvoice.type} شماره ${finalInvoice.invoiceNumber} ثبت شد"
        )
        invoiceId
    }

    /**
     * Replays the product's complete cost history after adding/removing source events.
     * Earlier edits can change the valuation of every later issue, so snapshots are rebuilt.
     */
    private suspend fun rebuildInventoryCostLedger(
        productId: Long,
        openingQuantityIfEmpty: Double,
        removeInvoiceId: Long? = null,
        newEvents: List<Triple<MovingAverageCosting.Event, Long, Long>> = emptyList()
    ): Map<String, MovingAverageCosting.AppliedEvent> {
        require(openingQuantityIfEmpty.isFinite()) { "موجودی افتتاحیه دفتر بهای کالا معتبر نیست." }
        val existing = inventoryCostDao.getMovementsForProduct(productId)
        require(existing.isNotEmpty() || inventoryCostDao.getBalance(productId) == null) {
            "برای این کالا مانده دفتر بهای موجودی بدون هیچ رویداد ثبت‌شده وجود دارد؛ برای جلوگیری از حذف خاموش سابقه مالی، عملیات متوقف شد."
        }
        val retained = existing.filterNot { movement ->
            removeInvoiceId != null &&
                movement.sourceKey.startsWith("invoice:") &&
                movement.sourceId == removeInvoiceId
        }
        val events = ArrayList<MovingAverageCosting.Event>(retained.size + newEvents.size + 1)
        val sources = HashMap<String, Pair<Long, Long>>(retained.size + newEvents.size + 1)
        retained.forEach { movement ->
            val event = InventoryCostMapper.toCostingEvent(movement)
            require(sources.put(event.sourceKey, movement.sourceId to movement.sourceLineId) == null) {
                "شناسه منبع تکراری در دفتر بهای کالا وجود دارد."
            }
            events += event
        }
        if (events.isEmpty()) {
            val opening = MovingAverageCosting.Event(
                sourceKey = "opening:$productId:cutover",
                occurredAt = Long.MIN_VALUE,
                sequence = Long.MIN_VALUE,
                kind = MovingAverageCosting.EventKind.OPENING,
                quantity = openingQuantityIfEmpty,
                unitCost = 0L,
                unitCostKnown = false
            )
            events += opening
            sources[opening.sourceKey] = 0L to 0L
        }
        newEvents.forEach { (event, sourceId, sourceLineId) ->
            require(sources.put(event.sourceKey, sourceId to sourceLineId) == null) {
                "این رویداد قبلاً در دفتر بهای موجودی ثبت شده است: ${event.sourceKey}"
            }
            events += event
        }

        val applied = MovingAverageCosting.replay(events)
        val product = productDao.getProductByIdDirect(productId)
            ?: throw IllegalArgumentException("کالای دفتر بهای موجودی یافت نشد.")
        val calculatedQuantity = applied.lastOrNull()?.state?.quantity ?: 0.0
        val tolerance = 1e-8 * maxOf(1.0, kotlin.math.abs(product.currentStock))
        require(kotlin.math.abs(calculatedQuantity - product.currentStock) <= tolerance) {
            "موجودی فیزیکی کالا با دفتر بهای آن تطابق ندارد؛ برای جلوگیری از ثبت بهای نادرست، عملیات متوقف شد."
        }

        val movements = applied.map { row ->
            val source = sources[row.event.sourceKey]
                ?: throw IllegalStateException("شناسه منبع رویداد بهای کالا پیدا نشد.")
            InventoryCostMapper.toMovement(
                productId = productId,
                applied = row,
                sourceId = source.first,
                sourceLineId = source.second
            )
        }
        inventoryCostDao.deleteMovementsForProduct(productId)
        inventoryCostDao.insertMovements(movements)
        inventoryCostDao.upsertBalance(InventoryCostMapper.toBalance(productId, applied.last().state))

        // Cost snapshots on invoice lines are part of the accounting record.
        // Replaying an earlier invoice can change later sales' recognized costs.
        val storedItemsById = invoiceDao.getAllInvoiceItemsDirect().associateBy { it.id }
        val refreshedSnapshots = applied.mapNotNull { row ->
            if (row.event.kind !in setOf(
                    MovingAverageCosting.EventKind.ISSUE,
                    MovingAverageCosting.EventKind.SALES_RETURN
                )
            ) return@mapNotNull null
            val source = sources[row.event.sourceKey] ?: return@mapNotNull null
            val lineId = source.second
            if (lineId <= 0L) return@mapNotNull null
            val stored = storedItemsById[lineId] ?: return@mapNotNull null
            if (stored.invoiceId != source.first) return@mapNotNull null
            stored.copy(
                recognizedCost = row.recognizedCost.takeIf { row.recognizedCostKnown },
                recognizedCostKnown = row.recognizedCostKnown
            )
        }
        if (refreshedSnapshots.isNotEmpty()) {
            invoiceDao.updateInvoiceItems(refreshedSnapshots)
        }
        return applied.associateBy { it.event.sourceKey }
    }

    private fun unitCostFromExactTotal(totalCost: Long, quantity: Double): Long {
        require(totalCost >= 0L && quantity.isFinite() && quantity > 0.0) {
            "مبلغ کل یا مقدار برای محاسبه بهای واحد معتبر نیست."
        }
        return java.math.BigDecimal.valueOf(totalCost)
            .divide(java.math.BigDecimal.valueOf(quantity), 0, java.math.RoundingMode.HALF_UP)
            .longValueExact()
    }

    /** Build the invoice's stock-cost events using exact line totals. */
    private suspend fun applyInventoryCosting(invoice: Invoice, items: List<InvoiceItem>) {
        val purchaseAllocation = if (invoice.type == "خرید" && items.isNotEmpty()) {
            allocatePurchaseInvoiceCosts(
                lineAmountsAfterLineDiscount = items.map { it.totalPrice },
                invoiceDiscountAmount = invoice.discountAmount,
                taxAmount = invoice.taxAmount,
                purchaseTaxRecoverable = invoice.purchaseTaxRecoverable
            )
        } else null

        val allInvoices = if (invoice.type == "برگشت_فروش") invoiceDao.getAllInvoicesDirect() else emptyList()
        val allItems = if (invoice.type == "برگشت_فروش") invoiceDao.getAllInvoiceItemsDirect() else emptyList()
        val sourceSaleItems = if (invoice.type == "برگشت_فروش") {
            val sourceId = invoice.sourceInvoiceId
                ?: throw IllegalArgumentException("فاکتور اصلی برگشت فروش مشخص نیست.")
            invoiceDao.getItemsForInvoiceDirect(sourceId).associateBy { it.id }
        } else emptyMap()
        val priorReturnIds = if (invoice.type == "برگشت_فروش") {
            allInvoices.asSequence()
                .filter {
                    it.type == "برگشت_فروش" && it.sourceInvoiceId == invoice.sourceInvoiceId &&
                        it.id != invoice.id && it.status == "قطعی"
                }
                .map { it.id }
                .toSet()
        } else emptySet()
        val previouslyReturned = if (invoice.type == "برگشت_فروش") {
            allItems.asSequence()
                .filter { it.invoiceId in priorReturnIds && it.sourceInvoiceItemId != null }
                .groupBy { it.sourceInvoiceItemId!! }
                .mapValues { (_, rows) -> MovingAverageCosting.sumQuantities(rows.map { it.quantity }) }
        } else emptyMap()

        val groupedEvents = LinkedHashMap<Long, MutableList<Triple<MovingAverageCosting.Event, Long, Long>>>()
        items.forEachIndexed { index, item ->
            val product = productDao.getProductByIdDirect(item.productId)
            if (product == null || product.isService) return@forEachIndexed
            val sourceKey = "invoice:${invoice.id}:line:${item.id}"
            val event = when (invoice.type) {
                "خرید" -> {
                    val totalCost = purchaseAllocation!!.lineCosts[index]
                    MovingAverageCosting.Event(
                        sourceKey = sourceKey,
                        occurredAt = invoice.timestamp,
                        sequence = item.id,
                        kind = MovingAverageCosting.EventKind.RECEIPT,
                        quantity = item.quantity,
                        unitCost = unitCostFromExactTotal(totalCost, item.quantity),
                        unitCostKnown = true,
                        totalCost = totalCost
                    )
                }
                "فروش" -> MovingAverageCosting.Event(
                    sourceKey = sourceKey,
                    occurredAt = invoice.timestamp,
                    sequence = item.id,
                    kind = MovingAverageCosting.EventKind.ISSUE,
                    quantity = item.quantity,
                    unitCost = 0L,
                    unitCostKnown = false
                )
                "برگشت_فروش" -> {
                    val sourceLineId = item.sourceInvoiceItemId
                        ?: throw IllegalArgumentException("ردیف برگشت فروش به ردیف اصلی متصل نیست.")
                    val sourceLine = sourceSaleItems[sourceLineId]
                        ?: throw IllegalArgumentException("ردیف اصلی برگشت فروش پیدا نشد.")
                    val originalTotalCost = when {
                        sourceLine.recognizedCostKnown -> sourceLine.recognizedCost
                            ?: throw IllegalStateException("پرچم بهای تاریخی معلوم است اما مبلغ بهای آن خالی است.")
                        sourceLine.purchaseUnitCost != null ->
                            totalCostFromUnitSnapshot(sourceLine.purchaseUnitCost, sourceLine.quantity)
                        else -> null
                    }
                    val totalCost = originalTotalCost?.let {
                        allocateCumulativeReturnCost(
                            originalTotalCost = it,
                            originalQuantity = sourceLine.quantity,
                            previouslyReturnedQuantity = previouslyReturned[sourceLineId] ?: 0.0,
                            thisReturnQuantity = item.quantity
                        )
                    }
                    MovingAverageCosting.Event(
                        sourceKey = sourceKey,
                        occurredAt = invoice.timestamp,
                        sequence = item.id,
                        kind = MovingAverageCosting.EventKind.SALES_RETURN,
                        quantity = item.quantity,
                        unitCost = totalCost?.let { unitCostFromExactTotal(it, item.quantity) } ?: 0L,
                        unitCostKnown = totalCost != null,
                        totalCost = totalCost
                    )
                }
                "برگشت_خرید" -> MovingAverageCosting.Event(
                    sourceKey = sourceKey,
                    occurredAt = invoice.timestamp,
                    sequence = item.id,
                    kind = MovingAverageCosting.EventKind.PURCHASE_RETURN,
                    quantity = item.quantity,
                    unitCost = 0L,
                    unitCostKnown = false
                )
                else -> return@forEachIndexed
            }
            groupedEvents.getOrPut(item.productId) { mutableListOf() }
                .add(Triple(event, invoice.id, item.id))
        }

        groupedEvents.forEach { (productId, events) ->
            val product = productDao.getProductByIdDirect(productId)
                ?: throw IllegalArgumentException("کالای فاکتور در زمان ثبت بهای موجودی یافت نشد.")
            val netDelta = MovingAverageCosting.sumQuantities(events.map { (event, _, _) ->
                when (event.kind) {
                    MovingAverageCosting.EventKind.OPENING,
                    MovingAverageCosting.EventKind.RECEIPT,
                    MovingAverageCosting.EventKind.SALES_RETURN -> event.quantity
                    MovingAverageCosting.EventKind.ISSUE,
                    MovingAverageCosting.EventKind.PURCHASE_RETURN -> -event.quantity
                }
            })
            val applied = rebuildInventoryCostLedger(
                productId = productId,
                openingQuantityIfEmpty = product.currentStock - netDelta,
                newEvents = events
            )
            if (invoice.type == "فروش" || invoice.type == "برگشت_فروش") {
                val updatedItems = items.filter { it.productId == productId }.map { item ->
                    val result = applied["invoice:${invoice.id}:line:${item.id}"]
                        ?: throw IllegalStateException("نتیجه محاسبه بهای ردیف فاکتور پیدا نشد.")
                    item.copy(
                        recognizedCost = result.recognizedCost.takeIf { result.recognizedCostKnown },
                        recognizedCostKnown = result.recognizedCostKnown
                    )
                }
                invoiceDao.updateInvoiceItems(updatedItems)
            }
        }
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
        // Return invoices reverse settlement direction: sales returns pay customers;
        // purchase returns receive funds or cheques back from suppliers.
        val isIncomingSettlement = isSale || isReturnPurchase
        val isReceiptOnlySale = isSale && invoice.id > 0L && items.isEmpty() && payments.isNotEmpty()
        val settlementTransactionType = when {
            isSale -> "دریافت_از_مشتری"
            isReturnPurchase -> "دریافت_از_تأمین_کننده"
            isPurchase -> "پرداخت_به_تأمین_کننده"
            isReturnSale -> "پرداخت_به_مشتری"
            else -> "تسویه_فاکتور"
        }

        require(invoice.paidAmount >= 0L && (invoice.paidAmount <= invoice.finalTotal || isReceiptOnlySale)) {
            "مبلغ پرداخت‌شده فاکتور نمی‌تواند منفی یا بیشتر از مبلغ نهایی فاکتور باشد؛ استثنا فقط برای سند دریافت بدون قلمِ حاصل از ویرایش فاکتور فروش است."
        }
        if (payments.isNotEmpty()) {
            require(payments.all { it.amount > 0L }) { "مبلغ هر ردیف پرداخت باید بزرگتر از صفر باشد." }
            require(payments.all { it.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER, PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) }) {
                "یکی از روش‌های پرداخت فاکتور معتبر نیست."
            }
            val paymentsTotal = sumInvoicePaymentAmounts(payments.map { it.amount })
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
                require(newStock.isFinite()) { "موجودی جدید کالا از محدوده عددی معتبر خارج است." }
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

        // Costing is persisted in the same Room transaction as physical stock.
        applyInventoryCosting(invoice, items)

        // 2. Update Customer / Supplier Account Balance
        if (invoice.customerId > 0) {
            val balanceDelta = when {
                isSale -> invoice.finalTotal - invoice.paidAmount // مثبت: افزایش بدهکاری مشتری (طلب ما)
                isPurchase -> -(invoice.finalTotal - invoice.paidAmount) // منفی: بدهی ما به تأمین‌کننده
                // A paid portion has already been settled in cash/bank; only the
                // unpaid remainder changes the customer's/supplier's running balance.
                isReturnSale -> -(invoice.finalTotal - invoice.paidAmount)
                isReturnPurchase -> invoice.finalTotal - invoice.paidAmount
                else -> 0L
            }
            adjustCustomerBalanceSafely(invoice.customerId, balanceDelta)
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
                                type = settlementTransactionType,
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                bankAccountId = payment.bankAccountId,
                                bankAccountName = accountTitle,
                                category = "تسویه نقدی فاکتور ${invoice.invoiceNumber}",
                                paymentMethod = "نقدی",
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                invoicePaymentId = payment.id,
                                description = "دریافت نقدی بابت فاکتور ${invoice.invoiceNumber}",
                                timestamp = invoice.timestamp,
                                dateShamsi = invoice.dateShamsi
                            )
                        )
                        payment.bankAccountId?.let { accId ->
                            val delta = if (isIncomingSettlement) payment.amount else -payment.amount
                            adjustAccountBalanceSafely(accId, delta)
                        }
                    }
                    "کارتخوان" -> {
                        val accountTitle = payment.bankAccountId?.let { accId ->
                            accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                        } ?: "دستگاه کارتخوان"

                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = settlementTransactionType,
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                bankAccountId = payment.bankAccountId,
                                bankAccountName = accountTitle,
                                category = "تسویه کارتخوان فاکتور ${invoice.invoiceNumber}",
                                paymentMethod = "کارتخوان",
                                trackingNumber = payment.trackingNumber,
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                invoicePaymentId = payment.id,
                                description = "پرداخت کارتخوان بابت فاکتور ${invoice.invoiceNumber} (پیگیری: ${payment.trackingNumber})",
                                timestamp = invoice.timestamp,
                                dateShamsi = invoice.dateShamsi
                            )
                        )
                        payment.bankAccountId?.let { accId ->
                            val delta = if (isIncomingSettlement) payment.amount else -payment.amount
                            adjustAccountBalanceSafely(accId, delta)
                        }
                    }
                    "حواله_بانکی" -> {
                        val accountTitle = payment.bankAccountId?.let { accId ->
                            accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                        } ?: "حساب بانکی"

                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = settlementTransactionType,
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                bankAccountId = payment.bankAccountId,
                                bankAccountName = accountTitle,
                                category = "حواله بانکی فاکتور ${invoice.invoiceNumber}",
                                paymentMethod = "حواله_بانکی",
                                trackingNumber = payment.trackingNumber,
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                invoicePaymentId = payment.id,
                                description = "واریز بانکی فاکتور ${invoice.invoiceNumber} (پیگیری: ${payment.trackingNumber})",
                                timestamp = invoice.timestamp,
                                dateShamsi = invoice.dateShamsi
                            )
                        )
                        payment.bankAccountId?.let { accId ->
                            val delta = if (isIncomingSettlement) payment.amount else -payment.amount
                            adjustAccountBalanceSafely(accId, delta)
                        }
                    }
                    "چک" -> {
                        val existingPreservedId = payment.chequeId
                        if (existingPreservedId != null && existingPreservedId in preservedClearedChequeIds) {
                            // Cleared cheque was preserved in its account and status across invoice edit.
                            continue
                        }
                        val chequeType = if (isIncomingSettlement) ChequeType.RECEIVABLE else ChequeType.PAYABLE
                        val initialStatus = ChequeStatus.PENDING
                        val drawerFromPayment = Regex("صادرکننده\\s*:\\s*([^|]+)")
                            .find(payment.notes)
                            ?.groupValues
                            ?.getOrNull(1)
                            ?.trim()
                            .orEmpty()
                        val defaultDrawer = if (isIncomingSettlement) {
                            invoice.customerName.ifBlank { "مشتری" }
                        } else {
                            // In purchase invoice, the drawer is our business / owner.
                            accountAndSettingsDao.getSettingsDirect()?.ownerName
                                ?.ifBlank { "مدیریت" } ?: "مدیریت"
                        }
                        val drawer = drawerFromPayment.ifBlank { defaultDrawer }
                        val payeeCustomerName = invoice.customerName
                        val defaultBankName = payment.bankAccountTitle.ifBlank {
                            if (isIncomingSettlement) "بانک صادرکننده" else "بانک جاری"
                        }
                        // The invoice payment form stores the cheque's own due date in a labeled
                        // note; prefer it over the invoice-wide due date.
                        val rawChequeDueDate = Regex("سررسید\\s*:\\s*([^|]+)")
                            .find(payment.notes)
                            ?.groupValues
                            ?.getOrNull(1)
                            ?.trim()
                            ?.takeIf { it.isNotBlank() }
                            ?: invoice.dueDateShamsi.ifBlank { invoice.dateShamsi }
                        // Validate invoice-created cheques through the same strict Jalali date
                        // path as standalone cheques; otherwise invoice payments could bypass it.
                        val chequeDueDate = normalizeAndValidateChequeDate(rawChequeDueDate)

                        val chequeBookId = if (!isIncomingSettlement) {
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
                                if (isIncomingSettlement) "چک دریافتی بابت فاکتور ${invoice.invoiceNumber}"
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
                    PaymentMethod.RECEIVED_CHEQUE -> {
                        require(isPurchase) {
                            "چک دریافتی از مشتری فقط برای تسویه فاکتور خرید قابل استفاده است."
                        }
                        val receivedChequeId = payment.chequeId
                            ?: throw IllegalArgumentException("چک دریافتی انتخاب‌شده مشخص نیست.")
                        val receivedCheque = chequeDao.getChequeByIdDirect(receivedChequeId)
                            ?: throw IllegalArgumentException("چک دریافتی انتخاب‌شده یافت نشد.")
                        require(receivedCheque.type == ChequeType.RECEIVABLE &&
                            receivedCheque.status == ChequeStatus.PENDING) {
                            "فقط چک دریافتیِ در انتظار وصول و خرج‌نشده قابل استفاده است."
                        }
                        require(receivedCheque.amount == payment.amount) {
                            "مبلغ پرداخت باید دقیقاً برابر مبلغ چک انتخاب‌شده باشد."
                        }
                        require(receivedCheque.invoiceId != invoice.id) {
                            "چک دریافتی نمی‌تواند برای تسویه همان فاکتوری که بابت آن دریافت شده استفاده شود."
                        }
                        val transferDate = normalizeAndValidateChequeDate(invoice.dateShamsi)
                        chequeDao.updateCheque(receivedCheque.copy(
                            status = ChequeStatus.TRANSFERRED,
                            transferredToName = invoice.customerName,
                            transferredDateShamsi = transferDate,
                            transferNotes = "خرج بابت فاکتور خرید ${invoice.invoiceNumber}",
                            notes = listOf(receivedCheque.notes, "خرج بابت فاکتور خرید ${invoice.invoiceNumber}")
                                .filter { it.isNotBlank() }.joinToString(" | ")
                        ))
                        val destinationTransactionId = transactionDao.insertTransaction(
                            FinancialTransaction(
                                type = settlementTransactionType,
                                amount = payment.amount,
                                customerId = if (invoice.customerId > 0) invoice.customerId else null,
                                customerName = invoice.customerName,
                                category = "تسویه فاکتور خرید ${invoice.invoiceNumber} با چک دریافتی",
                                paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
                                trackingNumber = receivedCheque.chequeNumber,
                                referenceInvoiceNumber = invoice.invoiceNumber,
                                invoicePaymentId = payment.id,
                                description = "واگذاری چک دریافتی شماره ${receivedCheque.chequeNumber} به ${invoice.customerName} بابت فاکتور خرید ${invoice.invoiceNumber}",
                                timestamp = invoice.timestamp,
                                dateShamsi = transferDate
                            )
                        )
                        recordChequeTransfer(
                            cheque = receivedCheque,
                            destinationType = ChequeTransferDestination.PURCHASE_INVOICE,
                            recipientName = invoice.customerName,
                            transferDateShamsi = transferDate,
                            notes = "تسویه فاکتور خرید ${invoice.invoiceNumber}",
                            destinationInvoiceId = invoice.id,
                            destinationInvoicePaymentId = payment.id.takeIf { it > 0L },
                            destinationFinancialTransactionId = destinationTransactionId
                        )
                    }
                }
            }
        } else if (invoice.paidAmount > 0) {
            // Fallback for single payment mode (backward compatibility)
            val txType = settlementTransactionType
            val affectsBankImmediately =
                invoice.paymentMethod in setOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)
            val accountTitle = if (affectsBankImmediately) {
                invoice.bankAccountId?.let { accId ->
                    accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                } ?: "صندوق نقدی"
            } else ""

            transactionDao.insertTransaction(
                FinancialTransaction(
                    type = txType,
                    amount = invoice.paidAmount,
                    customerId = if (invoice.customerId > 0) invoice.customerId else null,
                    customerName = invoice.customerName,
                    bankAccountId = invoice.bankAccountId.takeIf { affectsBankImmediately },
                    bankAccountName = accountTitle,
                    category = "تسویه فاکتور ${invoice.invoiceNumber}",
                    paymentMethod = invoice.paymentMethod,
                    referenceInvoiceNumber = invoice.invoiceNumber,
                    description = "پرداخت همزمان با ثبت فاکتور شماره ${invoice.invoiceNumber}",
                    timestamp = invoice.timestamp,
                    dateShamsi = invoice.dateShamsi
                )
            )

            // Legacy single-payment invoices have no payment rows. Only immediate
            // settlement methods affect the account here; a cheque remains pending
            // until clearCheque records its actual bank settlement.
            if (affectsBankImmediately) {
                invoice.bankAccountId?.let { accId ->
                    val accDelta = if (isIncomingSettlement) invoice.paidAmount else -invoice.paidAmount
                    adjustAccountBalanceSafely(accId, accDelta)
                }
            }
        }
    }

    // --- Reverse Finalized Invoice Effects (for Editing or Cancellation) ---
    /**
     * Resolve cheque ownership without rebinding a legacy dangling invoice ID by number.
     * A non-null invoiceId is authoritative; invoiceNumber fallback is only for old rows
     * that never stored an invoiceId.
     */
    private suspend fun getChequesOwnedByInvoice(invoice: Invoice): List<Cheque> {
        val allCheques = chequeDao.getAllChequesDirect()
        val idLinkedCheques = allCheques.filter { it.invoiceId == invoice.id }
        require(idLinkedCheques.all {
            it.invoiceNumber.isBlank() || it.invoiceNumber == invoice.invoiceNumber
        }) {
            "شناسه و شماره فاکتور یکی از چک‌های مرتبط با یکدیگر تطابق ندارند؛ عملیات متوقف شد."
        }
        val legacyNumberLinkedCheques = allCheques.filter {
            it.invoiceId == null && it.invoiceNumber == invoice.invoiceNumber
        }
        return (idLinkedCheques + legacyNumberLinkedCheques).distinctBy { it.id }
    }

    private suspend fun reverseFinalizedInvoiceEffects(
        invoice: Invoice,
        isCancel: Boolean = false,
        preservedChequeIds: Set<Long> = emptySet()
    ) {
        val linkedPayments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
        if (linkedPayments.any { it.method == PaymentMethod.RECEIVED_CHEQUE }) {
            throw IllegalStateException(
                "این فاکتور با چک دریافتیِ خرج‌شده تسویه شده است؛ برای حفظ زنجیره سوابق مالی، ویرایش یا ابطال آن مجاز نیست."
            )
        }
        val cheques = getChequesOwnedByInvoice(invoice)
        if (isCancel && cheques.any { it.status == ChequeStatus.CLEARED }) {
            throw IllegalStateException(
                "این فاکتور دارای چک وصول‌شده است؛ برای حفظ سابقه وصول و گردش بانکی، ابتدا وضعیت چک را از مسیر عملیات مالی تعیین تکلیف کنید. ابطال فاکتور انجام نشد."
            )
        }
        if (!isCancel && cheques.any {
                it.status == ChequeStatus.CLEARED && it.id !in preservedChequeIds
            }
        ) {
            throw IllegalStateException(
                "فاکتور دارای چک وصول‌شده است؛ حذف یا تغییر پرداخت این چک هنگام ویرایش مجاز نیست. اطلاعات پرداخت را بدون تغییر نگه دارید."
            )
        }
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
        val isIncomingSettlement = isSale || isReturnPurchase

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
                require(newStock.isFinite()) { "موجودی جدید کالا هنگام اصلاح فاکتور از محدوده عددی معتبر خارج است." }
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

        // Remove the old invoice valuation events and replay all later events.
        // This is required for edits/cancellations because weighted-average issues
        // after the changed invoice may have different recognized costs.
        items.map { it.productId }.distinct().forEach { productId ->
            val product = productDao.getProductByIdDirect(productId)
            if (product != null && !product.isService) {
                rebuildInventoryCostLedger(
                    productId = productId,
                    openingQuantityIfEmpty = product.currentStock,
                    removeInvoiceId = invoice.id
                )
            }
        }

        // 2. Reverse Customer Balance
        if (invoice.customerId > 0) {
            val originalDelta = when {
                isSale -> invoice.finalTotal - invoice.paidAmount
                isPurchase -> -(invoice.finalTotal - invoice.paidAmount)
                // A paid portion has already been settled in cash/bank; only the
                // unpaid remainder changes the customer's/supplier's running balance.
                isReturnSale -> -(invoice.finalTotal - invoice.paidAmount)
                isReturnPurchase -> invoice.finalTotal - invoice.paidAmount
                else -> 0L
            }
            adjustCustomerBalanceSafely(invoice.customerId, Math.negateExact(originalDelta))
        }

        // 3. Reverse bank/cash effects exactly once
        val payments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
        if (payments.isEmpty() &&
            invoice.paidAmount > 0 &&
            invoice.bankAccountId != null &&
            invoice.paymentMethod in setOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)
        ) {
            val accDelta = if (isIncomingSettlement) -invoice.paidAmount else invoice.paidAmount
            adjustAccountBalanceSafely(invoice.bankAccountId, accDelta)
        }

        for (pay in payments) {
            if (pay.bankAccountId != null && pay.method in setOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
                val delta = if (isIncomingSettlement) -pay.amount else pay.amount
                adjustAccountBalanceSafely(pay.bankAccountId, delta)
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
            if (isCancel && ch.status == ChequeStatus.PENDING) {
                // Keep a pending cheque linked to the retained invoice-payment row.
                // A void cheque remains part of the cheque history and its leaf stays consumed.
                val updatedNotes = listOf(ch.notes, "ابطال به‌دلیل ابطال فاکتور ${invoice.invoiceNumber}")
                    .filter { it.isNotBlank() }
                    .joinToString(" | ")
                chequeDao.updateCheque(ch.copy(status = ChequeStatus.VOIDED, notes = updatedNotes))
                insertAuditInCurrentTransaction(
                    action = "ابطال چک",
                    entityType = "چک",
                    entityId = ch.id,
                    description = "چک شماره ${ch.chequeNumber} به‌دلیل ابطال فاکتور ${invoice.invoiceNumber} باطل شد"
                )
                continue
            }
            // A cheque-book leaf may be released only after its full ledger and
            // exact issued number have been verified. This path handles invoice
            // edit/cancellation and must be as strict as direct cheque deletion.
            val chequeBook = ch.chequeBookId?.let { bookId ->
                chequeBookDao.getChequeBookByIdDirect(bookId)
                    ?: throw IllegalStateException(
                        "دسته‌چک متصل به چک فاکتور یافت نشد؛ عملیات متوقف شد."
                    )
            }
            if (chequeBook != null) {
                val issuedLeafNumbers = validateChequeBookUsage(chequeBook)
                val leafNumber = PersianDateHelper.toEnglishDigits(ch.chequeNumber)
                    .trim().toLongOrNull()
                    ?: throw IllegalStateException(
                        "شماره برگ چک فاکتور نامعتبر است؛ عملیات متوقف شد."
                    )
                require(leafNumber in issuedLeafNumbers) {
                    "برگ چک فاکتور در سوابق دسته‌چک پیدا نشد؛ عملیات متوقف شد."
                }
            }
            if (ch.status == ChequeStatus.CLEARED && ch.depositedBankAccountId != null) {
                val reverseDelta = if (ch.type == ChequeType.RECEIVABLE) -ch.amount else ch.amount
                adjustAccountBalanceSafely(ch.depositedBankAccountId, reverseDelta)
            }
            chequeDao.deleteCheque(ch)
            if (chequeBook != null) {
                chequeBookDao.decrementUsedLeaves(chequeBook.id)
            }
        }

        // Rebuild ordinary invoice transactions, but never erase the audit trail of a
        // cheque that has already reached a terminal state (bounced/refunded/voided),
        // nor the transactions of a cleared cheque explicitly preserved during edit.
        val chequeNumbersToKeep = cheques
            .filter {
                it.status in listOf(ChequeStatus.BOUNCED, ChequeStatus.REFUNDED, ChequeStatus.VOIDED) ||
                    (isCancel && it.status == ChequeStatus.PENDING) ||
                    (!isCancel && it.status == ChequeStatus.CLEARED && it.id in preservedChequeIds)
            }
            .map { it.chequeNumber }
            .toSet()
        val invoiceTransactions = transactionDao.getTransactionsForInvoiceDirect(invoice.invoiceNumber)
        for (tx in invoiceTransactions) {
            val isHistoricalChequeTransaction =
                tx.paymentMethod == PaymentMethod.CHEQUE && tx.trackingNumber in chequeNumbersToKeep
            if (!isHistoricalChequeTransaction) {
                transactionDao.deleteTransaction(tx)
            }
        }
        // Editing replaces the old detail rows with the user's revised rows.
        // Cancellation is different: keep invoice items and payment rows as an immutable
        // historical record for customer statements and invoice review.
        if (!isCancel) {
            invoiceDao.deleteItemsForInvoice(invoice.id)
            invoiceDao.deletePaymentsForInvoice(invoice.id)
        }

        if (isCancel) {
            invoiceDao.updateInvoice(invoice.copy(status = "باطل شده"))
        }
    }

    // --- Cancel Invoice ---
    suspend fun cancelInvoice(invoice: Invoice) = database.withTransaction {
        val current = invoiceDao.getInvoiceByIdDirect(invoice.id) ?: return@withTransaction
        if (current.status == "باطل شده") return@withTransaction
        require(current.type !in listOf("فروش", "برگشت_فروش")) {
            if (current.type == "فروش") {
                "فاکتور فروش قابل ابطال نیست؛ برای بازگرداندن کالا از فاکتور برگشت از فروش استفاده کنید."
            } else {
                "فاکتور برگشت از فروش قابل ابطال نیست؛ در صورت نیاز آن را ویرایش کنید."
            }
        }
        val relatedReturnType = when (current.type) {
            "فروش" -> "برگشت_فروش"
            "خرید" -> "برگشت_خرید"
            else -> null
        }
        if (relatedReturnType != null) {
            val hasFinalizedReturns = invoiceDao.getAllInvoicesDirect().any {
                it.type == relatedReturnType &&
                    it.sourceInvoiceId == current.id &&
                    it.status == "قطعی"
            }
            require(!hasFinalizedReturns) {
                "این فاکتور اصلی دارای برگشت قطعی است؛ ابتدا باید برگشت‌های مرتبط تعیین تکلیف شوند. ابطال فاکتور اصلی انجام نشد."
            }
        }
        if (current.status == "قطعی") {
            reverseFinalizedInvoiceEffects(current, isCancel = true)
        } else {
            // Drafts have no applied financial effects to reverse, but their original
            // line items and entered payments are still part of the cancelled document history.
            invoiceDao.updateInvoice(current.copy(status = "باطل شده"))
        }
        insertAuditInCurrentTransaction(
            action = "ابطال",
            entityType = "فاکتور",
            entityId = current.id,
            description = "فاکتور شماره ${current.invoiceNumber} باطل شد"
        )
    }

    private fun parseVoidedChequeBookLeaves(value: String): Set<Long> {
        if (value.isBlank()) return emptySet()
        val numbers = value.split(',').map { token ->
            token.trim().toLongOrNull()
                ?: throw IllegalStateException("فهرست برگ‌های باطل‌شده دسته‌چک دارای شماره نامعتبر است.")
        }
        require(numbers.size == numbers.toSet().size) {
            "فهرست برگ‌های باطل‌شده دسته‌چک دارای شماره تکراری است."
        }
        return numbers.toSet()
    }

    /**
     * Verifies the persisted leaf ledger before any operation changes its count.
     * Every consumed leaf must be represented exactly once by an issued cheque or
     * a voided leaf; a count alone is never sufficient to identify leaf positions.
     */
    private suspend fun validateChequeBookUsage(book: ChequeBook): Set<Long> {
        val voidedLeaves = parseVoidedChequeBookLeaves(book.voidedLeafNumbers)
        require(voidedLeaves.all { it in book.startNumber..book.endNumber }) {
            "سوابق برگ‌های باطل‌شده خارج از محدوده دسته‌چک است؛ عملیات متوقف شد."
        }
        val linkedCheques = chequeDao.getAllChequesDirect().filter { it.chequeBookId == book.id }
        val issuedLeafNumbers = linkedCheques.mapNotNull { cheque ->
            PersianDateHelper.toEnglishDigits(cheque.chequeNumber).trim().toLongOrNull()
        }
        require(
            linkedCheques.size == issuedLeafNumbers.size &&
                issuedLeafNumbers.toSet().size == issuedLeafNumbers.size &&
                issuedLeafNumbers.all { it in book.startNumber..book.endNumber } &&
                issuedLeafNumbers.none { it in voidedLeaves } &&
                book.usedLeaves == linkedCheques.size + voidedLeaves.size &&
                book.usedLeaves <= book.totalLeaves
        ) {
            "سوابق مصرف برگ‌های این دسته‌چک با شماره‌های ثبت‌شده مطابقت ندارد؛ برای جلوگیری از تغییر اشتباه سوابق، عملیات متوقف شد."
        }
        return issuedLeafNumbers.toSet()
    }

    private suspend fun validateAndConsumeChequeBookLeaf(cheque: Cheque) {
        val bookId = cheque.chequeBookId ?: return
        val book = chequeBookDao.getChequeBookByIdDirect(bookId)
            ?: throw IllegalArgumentException("دسته‌چک انتخاب‌شده یافت نشد.")
        require(book.isActive) { "دسته‌چک انتخاب‌شده غیرفعال است." }
        require(cheque.type == ChequeType.PAYABLE) {
            "فقط چک‌های پرداختی خودمان می‌توانند از برگ‌های دسته‌چک استفاده کنند."
        }
        val normalizedNumber = PersianDateHelper.toEnglishDigits(cheque.chequeNumber).trim()
        val leafNum = normalizedNumber.toLongOrNull()
            ?: throw IllegalArgumentException("شماره برگ دسته‌چک باید فقط شامل ارقام معتبر باشد.")
        require(book.containsLeaf(leafNum)) {
            "شماره برگ چک ($leafNum) در بازه دسته‌چک (${book.startNumber} تا ${book.endNumber}) نیست."
        }
        val issuedLeafNumbers = validateChequeBookUsage(book)
        val voidedLeaves = parseVoidedChequeBookLeaves(book.voidedLeafNumbers)
        require(leafNum !in voidedLeaves) { "این برگ از دسته‌چک قبلاً باطل شده و قابل صدور نیست." }
        require(leafNum !in issuedLeafNumbers) { "این شماره برگ قبلاً از همین دسته‌چک ثبت شده است." }
        require(book.usedLeaves < book.totalLeaves) { "تمام برگ‌های این دسته‌چک استفاده شده‌اند." }
        chequeBookDao.incrementUsedLeaves(bookId)
    }

    // --- Cheque Operations ---
    private fun normalizeAndValidateChequeDate(value: String): String {
        val digits = PersianDateHelper.toEnglishDigits(value.trim())
        val normalized = digits.replace('-', '/').replace('.', '/')
        val parts = when {
            normalized.contains('/') -> normalized.split('/')
            normalized.length == 8 && normalized.all { it.isDigit() } ->
                listOf(normalized.substring(0, 4), normalized.substring(4, 6), normalized.substring(6, 8))
            else -> emptyList()
        }
        require(parts.size == 3) { "تاریخ سررسید چک را به شکل سال/ماه/روز وارد کنید." }
        val year = parts[0].toIntOrNull()
            ?: throw IllegalArgumentException("سال تاریخ سررسید معتبر نیست.")
        val month = parts[1].toIntOrNull()
            ?: throw IllegalArgumentException("ماه تاریخ سررسید معتبر نیست.")
        val day = parts[2].toIntOrNull()
            ?: throw IllegalArgumentException("روز تاریخ سررسید معتبر نیست.")
        require(year in 1300..1500 && PersianDateHelper.isValidPersianDate(year, month, day)) {
            "تاریخ سررسید چک معتبر نیست؛ لطفاً تاریخ شمسی صحیح وارد کنید."
        }
        return String.format(java.util.Locale.US, "%04d/%02d/%02d", year, month, day)
    }

    suspend fun saveCheque(cheque: Cheque): Long = database.withTransaction {
        require(cheque.amount > 0L) { "مبلغ چک باید بزرگتر از صفر باشد." }
        require(cheque.chequeNumber.isNotBlank()) { "شماره یا شناسه صیادی چک الزامی است." }
        val validatedCheque = cheque.copy(
            dueDateShamsi = normalizeAndValidateChequeDate(cheque.dueDateShamsi)
        )
        val savedId = if (validatedCheque.id == 0L) {
            require(validatedCheque.status == ChequeStatus.PENDING) {
                "چک جدید فقط با وضعیت «در انتظار وصول» قابل ثبت است."
            }
            if (validatedCheque.chequeBookId != null) {
                validateAndConsumeChequeBookLeaf(validatedCheque)
            }
            chequeDao.insertCheque(validatedCheque)
        } else {
            val existing = chequeDao.getChequeByIdDirect(validatedCheque.id)
                ?: throw IllegalArgumentException("چک موردنظر یافت نشد.")
            require(existing.status == validatedCheque.status) {
                "تغییر وضعیت چک باید از مسیر عملیات مالی انجام شود."
            }
            require(existing.type == validatedCheque.type) {
                "نوع چک پس از ثبت قابل تغییر نیست؛ برای تغییر نوع، چک را از مسیر مجاز اصلاح و دوباره ثبت کنید."
            }
            require(existing.chequeBookId == validatedCheque.chequeBookId) {
                "دسته‌چک متصل به برگ صادرشده پس از ثبت قابل تغییر نیست."
            }
            require(
                existing.amount == validatedCheque.amount &&
                existing.chequeNumber == validatedCheque.chequeNumber &&
                existing.invoiceId == validatedCheque.invoiceId &&
                existing.invoiceNumber == validatedCheque.invoiceNumber &&
                existing.customerId == validatedCheque.customerId &&
                existing.depositedBankAccountId == validatedCheque.depositedBankAccountId
            ) {
                "مشخصات مالی و هویتی چک پس از ثبت قابل ویرایش نیست؛ برای اصلاح، عملیات کنترل‌شده لازم است."
            }
            chequeDao.updateCheque(validatedCheque)
            validatedCheque.id
        }
        insertAuditInCurrentTransaction(
            action = if (validatedCheque.id == 0L) "ثبت چک" else "ویرایش چک",
            entityType = "چک",
            entityId = savedId,
            description = "چک شماره ${validatedCheque.chequeNumber} ذخیره شد"
        )
        savedId
    }

    suspend fun spendReceivableChequeForExpense(
        chequeId: Long,
        expenseCategory: String,
        transferDateShamsi: String,
        recipientName: String = "",
        notes: String = ""
    ) = database.withTransaction {
        require(expenseCategory.isNotBlank()) { "دسته‌بندی هزینه الزامی است." }
        val validatedDate = normalizeAndValidateChequeDate(transferDateShamsi)
        val cheque = chequeDao.getChequeByIdDirect(chequeId)
            ?: throw IllegalArgumentException("چک دریافتی موردنظر یافت نشد.")
        require(cheque.type == ChequeType.RECEIVABLE && cheque.status == ChequeStatus.PENDING) {
            "فقط چک دریافتیِ در انتظار وصول و خرج‌نشده قابل ثبت به‌عنوان هزینه است."
        }
        val payee = recipientName.trim().ifBlank { expenseCategory }
        val detail = notes.trim()
        chequeDao.updateCheque(cheque.copy(
            status = ChequeStatus.TRANSFERRED,
            transferredToName = payee,
            transferredDateShamsi = validatedDate,
            transferNotes = listOf("هزینه: $expenseCategory", detail).filter { it.isNotBlank() }.joinToString(" | "),
            notes = listOf(cheque.notes, "خرج بابت هزینه: $expenseCategory").filter { it.isNotBlank() }.joinToString(" | ")
        ))
        val expenseTransactionId = transactionDao.insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = cheque.amount,
                category = expenseCategory,
                customerName = payee,
                paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
                trackingNumber = cheque.chequeNumber,
                description = "پرداخت هزینه $expenseCategory با چک دریافتی شماره ${cheque.chequeNumber}" +
                    if (detail.isNotBlank()) " | $detail" else "",
                timestamp = System.currentTimeMillis(),
                dateShamsi = validatedDate
            )
        )
        recordChequeTransfer(
            cheque = cheque,
            destinationType = ChequeTransferDestination.EXPENSE,
            recipientName = payee,
            transferDateShamsi = validatedDate,
            notes = "دسته هزینه: ${expenseCategory} | ${detail}",
            destinationFinancialTransactionId = expenseTransactionId
        )
        insertAuditInCurrentTransaction(
            action = "خرج چک دریافتی بابت هزینه",
            entityType = "چک",
            entityId = cheque.id,
            description = "چک شماره ${cheque.chequeNumber} بابت هزینه $expenseCategory خرج شد",
            dateShamsi = validatedDate
        )
    }

    suspend fun transferReceivableCheque(chequeId: Long, recipientName: String, transferDateShamsi: String, notes: String = "") = database.withTransaction {
        require(recipientName.isNotBlank()) { "نام شخص دریافت‌کننده چک الزامی است." }
        val validatedTransferDate = normalizeAndValidateChequeDate(transferDateShamsi)
        val current = chequeDao.getChequeByIdDirect(chequeId)
            ?: throw IllegalArgumentException("چک موردنظر یافت نشد.")
        require(current.type == ChequeType.RECEIVABLE) { "فقط چک دریافتی از مشتری قابل واگذاری است." }
        require(current.status == ChequeStatus.PENDING) { "فقط چک در انتظار وصول و قابل انتقال است." }
        chequeDao.updateCheque(current.copy(
            status = ChequeStatus.TRANSFERRED,
            transferredToName = recipientName.trim(),
            transferredDateShamsi = validatedTransferDate,
            transferNotes = notes.trim()
        ))
        recordChequeTransfer(
            cheque = current,
            destinationType = ChequeTransferDestination.MANUAL,
            recipientName = recipientName,
            transferDateShamsi = validatedTransferDate,
            notes = notes
        )
        insertAuditInCurrentTransaction(
            action = "واگذاری چک مشتری",
            entityType = "چک",
            entityId = current.id,
            description = "چک شماره ${current.chequeNumber} به ${recipientName.trim()} واگذار شد",
            dateShamsi = validatedTransferDate
        )
    }

    suspend fun deleteCheque(cheque: Cheque) = database.withTransaction {
        val current = chequeDao.getChequeByIdDirect(cheque.id)
            ?: return@withTransaction
        require(current.status == ChequeStatus.PENDING) {
            "چک وصول‌شده، برگشتی، مستردشده یا خرج‌شده قابل حذف نیست؛ سوابق مالی باید حفظ شوند."
        }
        val chequeBook = current.chequeBookId?.let { bookId ->
            chequeBookDao.getChequeBookByIdDirect(bookId)
                ?: throw IllegalStateException("دسته‌چک متصل به این برگ یافت نشد؛ حذف چک متوقف شد.")
        }
        if (chequeBook != null) {
            val issuedLeafNumbers = validateChequeBookUsage(chequeBook)
            val leafNumber = PersianDateHelper.toEnglishDigits(current.chequeNumber).trim().toLongOrNull()
                ?: throw IllegalStateException("شماره برگ چک باطل یا نامعتبر است؛ حذف چک متوقف شد.")
            require(leafNumber in issuedLeafNumbers) {
                "برگ چک در سوابق دسته‌چک پیدا نشد؛ حذف چک متوقف شد."
            }
        }
        removeChequePaymentFromInvoice(current)
        if (chequeBook != null) {
            chequeBookDao.decrementUsedLeaves(chequeBook.id)
        }
        insertAuditInCurrentTransaction(
            action = "حذف چک",
            entityType = "چک",
            entityId = current.id,
            description = "چک شماره ${current.chequeNumber} حذف شد"
        )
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
        val invoiceById = cheque.invoiceId?.let { invoiceDao.getInvoiceByIdDirect(it) }
        val invoiceByNumber = cheque.invoiceNumber.takeIf { it.isNotBlank() }
            ?.let { invoiceDao.getInvoiceByNumberDirect(it) }

        // If both legacy identifiers exist, they must identify the same invoice.
        // Never fall back from a broken non-null ID to a different invoice by number.
        // A non-null but unresolved legacy invoice ID is treated as detached.
        // Do not fall back to invoiceNumber, which could now belong to another invoice.
        if (invoiceById != null && invoiceByNumber != null) {
            require(invoiceById.id == invoiceByNumber.id) {
                "شناسه و شماره فاکتور چک با یکدیگر تطابق ندارند؛ عملیات متوقف شد."
            }
        }
        val invoice = invoiceById ?: if (cheque.invoiceId == null) invoiceByNumber else null

        if (invoice != null) {
            require(cheque.invoiceNumber.isBlank() || cheque.invoiceNumber == invoice.invoiceNumber) {
                "شماره فاکتور چک با فاکتور مالک مطابقت ندارد؛ عملیات متوقف شد."
            }
            val expectedChequeType = when (invoice.type) {
                "فروش", "برگشت_خرید" -> ChequeType.RECEIVABLE
                "خرید", "برگشت_فروش" -> ChequeType.PAYABLE
                else -> null
            }
            if (expectedChequeType != null) {
                require(cheque.type == expectedChequeType) {
                    "نوع چک با نوع فاکتور مالک مطابقت ندارد؛ عملیات متوقف شد."
                }
            }
        }

        // A cheque ID is a strong link, but it is not sufficient by itself:
        // legacy/imported data can contain a payment from another invoice.
        val paymentsLinkedByChequeId = invoiceDao.getAllInvoicePaymentsDirect()
            .filter { it.chequeId == cheque.id }
        require(paymentsLinkedByChequeId.size <= 1) {
            "چند پرداخت به این چک متصل هستند؛ برای حفظ سوابق مالی عملیات متوقف شد."
        }
        val directlyLinkedPayment = paymentsLinkedByChequeId.singleOrNull()
        if (directlyLinkedPayment != null) {
            require(invoice != null &&
                directlyLinkedPayment.invoiceId == invoice.id &&
                (directlyLinkedPayment.invoiceNumber.isBlank() ||
                    directlyLinkedPayment.invoiceNumber == invoice.invoiceNumber) &&
                directlyLinkedPayment.method in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) &&
                directlyLinkedPayment.amount == cheque.amount &&
                (directlyLinkedPayment.trackingNumber.isBlank() ||
                    directlyLinkedPayment.trackingNumber == cheque.chequeNumber)
            ) {
                "پرداخت متصل به این چک متعلق به فاکتور یا مبلغ دیگری است؛ برای جلوگیری از حذف سابقه اشتباه، عملیات متوقف شد."
            }
        }

        val matchingPayments = invoice?.let { inv ->
            invoiceDao.getPaymentsForInvoiceDirect(inv.id).filter {
                it.method in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) &&
                    it.amount == cheque.amount &&
                    (it.invoiceNumber.isBlank() || it.invoiceNumber == inv.invoiceNumber) &&
                    (it.chequeId == cheque.id ||
                        it.trackingNumber == cheque.chequeNumber ||
                        (it.chequeId == null && it.trackingNumber.isBlank()))
            }
        }.orEmpty()
        val payment = directlyLinkedPayment ?: run {
            require(matchingPayments.size <= 1) {
                "چند پرداخت با این چک مطابقت دارند؛ حذف چک برای جلوگیری از آسیب به سوابق متوقف شد."
            }
            matchingPayments.singleOrNull()
        }

        if (invoice != null && payment != null) {
            // A cheque has no cash-ledger entry while pending. Its bank transaction
            // is created only when it is cleared, and that settlement must remain as
            // immutable history when the cheque later bounces or is refunded. In
            // particular, do not match it by legacy invoice/amount/tracking fields:
            // those fields are identical to the clearing event and would erase it.
            if (payment.method != PaymentMethod.CHEQUE) {
                val linkedTransaction = transactionDao.getTransactionByInvoicePaymentIdDirect(payment.id)
                val transactionToDelete = linkedTransaction ?: run {
                    val transactionType = when (invoice.type) {
                        "فروش" -> "دریافت_از_مشتری"
                        "برگشت_خرید" -> "دریافت_از_تأمین_کننده"
                        "خرید" -> "پرداخت_به_تأمین_کننده"
                        "برگشت_فروش" -> "پرداخت_به_مشتری"
                        else -> "تسویه_فاکتور"
                    }
                    val legacyCandidates = transactionDao.getLegacyInvoicePaymentTransactionsDirect(
                        invoiceNumber = invoice.invoiceNumber,
                        transactionType = transactionType,
                        amount = payment.amount,
                        paymentMethod = payment.method,
                        trackingNumber = payment.trackingNumber
                    )
                    require(legacyCandidates.size <= 1) {
                        "چند تراکنش قدیمی با این پرداخت مطابقت دارند؛ حذف چک متوقف شد تا سوابق مالی حفظ شوند."
                    }
                    legacyCandidates.singleOrNull()
                }
                transactionToDelete?.let { transactionDao.deleteTransaction(it) }
            }
            invoiceDao.deletePayment(payment)
            insertAuditInCurrentTransaction(
                action = "حذف پرداخت فاکتور",
                entityType = "پرداخت فاکتور",
                entityId = payment.id.takeIf { it > 0L },
                description = "حذف پرداخت چک شماره " + cheque.chequeNumber + " به مبلغ " + payment.amount + " همراه با حذف چک",
                dateShamsi = invoice.dateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }
            )
            if (invoice.customerId > 0) {
                val reverseCustomerDelta = when (invoice.type) {
                    "فروش" -> payment.amount
                    "برگشت_فروش" -> -payment.amount
                    "خرید" -> -payment.amount
                    "برگشت_خرید" -> payment.amount
                    else -> 0L
                }
                adjustCustomerBalanceSafely(invoice.customerId, reverseCustomerDelta)
            }
            val remainingPayments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
            val totalPaid = sumInvoicePaymentAmounts(remainingPayments.map { it.amount })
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
        adjustAccountBalanceSafely(accountId, Math.negateExact(cheque.amount))
        transactionDao.insertTransaction(
            FinancialTransaction(
                // A bounced/refunded incoming cheque reverses a receipt; it is
                // a cash outflow, not an operating expense in the profit report.
                type = "برگشت_وصول_چک",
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

    private suspend fun recordOwnChequeBankReversal(
        cheque: Cheque,
        accountId: Long,
        category: String,
        reason: String,
        actionDateShamsi: String
    ) {
        val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
        adjustAccountBalanceSafely(accountId, cheque.amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "برگشت_پرداخت_چک",
                amount = cheque.amount,
                customerId = cheque.customerId,
                customerName = cheque.customerName,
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

        // Validate both invoice references before any bank or ledger effect is applied.
        val linkedInvoiceById = cheque.invoiceId?.let { invoiceDao.getInvoiceByIdDirect(it) }
        val linkedInvoiceByNumber = cheque.invoiceNumber.takeIf { it.isNotBlank() }
            ?.let { invoiceDao.getInvoiceByNumberDirect(it) }
        // An unresolved legacy invoice ID must not be rebound by invoice number.
        // The cheque may still be settled as a standalone cheque without invoice edits.
        if (linkedInvoiceById != null && linkedInvoiceByNumber != null) {
            require(linkedInvoiceById.id == linkedInvoiceByNumber.id) {
                "شناسه و شماره فاکتور چک با یکدیگر تطابق ندارند؛ عملیات مالی متوقف شد."
            }
        }
        val linkedInvoice = linkedInvoiceById ?: if (cheque.invoiceId == null) linkedInvoiceByNumber else null
        if (linkedInvoice != null) {
            require(cheque.invoiceNumber.isBlank() || cheque.invoiceNumber == linkedInvoice.invoiceNumber) {
                "شماره فاکتور چک با فاکتور مالک مطابقت ندارد؛ عملیات مالی متوقف شد."
            }
            val expectedChequeType = when (linkedInvoice.type) {
                "فروش", "برگشت_خرید" -> ChequeType.RECEIVABLE
                "خرید", "برگشت_فروش" -> ChequeType.PAYABLE
                else -> null
            }
            if (expectedChequeType != null) {
                require(cheque.type == expectedChequeType) {
                    "نوع چک با نوع فاکتور مالک مطابقت ندارد؛ عملیات مالی متوقف شد."
                }
            }
        }

        // Also validate payment ownership before CLEARED can alter a bank balance.
        val directlyLinkedPayments = invoiceDao.getAllInvoicePaymentsDirect()
            .filter { it.chequeId == cheque.id }
        require(directlyLinkedPayments.size <= 1) {
            "چند پرداخت به این چک متصل هستند؛ عملیات مالی متوقف شد."
        }
        directlyLinkedPayments.singleOrNull()?.let { linkedPayment ->
            require(linkedInvoice != null &&
                linkedPayment.invoiceId == linkedInvoice.id &&
                (linkedPayment.invoiceNumber.isBlank() ||
                    linkedPayment.invoiceNumber == linkedInvoice.invoiceNumber) &&
                linkedPayment.method in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) &&
                linkedPayment.amount == cheque.amount &&
                (linkedPayment.trackingNumber.isBlank() ||
                    linkedPayment.trackingNumber == cheque.chequeNumber)
            ) {
                "پرداخت متصل به این چک متعلق به فاکتور یا مبلغ دیگری است؛ عملیات مالی متوقف شد."
            }
        }

        val validatedActionDateShamsi = normalizeAndValidateChequeDate(actionDateShamsi)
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

                val linkedInvoiceType = linkedInvoice?.type
                val clearedTransactionType = when {
                    isReceivable && linkedInvoiceType == "برگشت_خرید" -> "دریافت_از_تأمین_کننده"
                    !isReceivable && linkedInvoiceType == "برگشت_فروش" -> "پرداخت_به_مشتری"
                    isReceivable -> "دریافت_از_مشتری"
                    else -> "پرداخت_به_تأمین_کننده"
                }

                if (isReceivable) {
                    // چک دریافتی: موجودی بانک افزایش می‌یابد
                    adjustAccountBalanceSafely(accountId, cheque.amount)
                    transactionDao.insertTransaction(
                        FinancialTransaction(
                            type = clearedTransactionType,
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
                            dateShamsi = validatedActionDateShamsi
                        )
                    )
                } else {
                    // چک پرداختی خودمان: وجه از حساب بانک ما کسر می‌شود
                    adjustAccountBalanceSafely(accountId, -cheque.amount)
                    transactionDao.insertTransaction(
                        FinancialTransaction(
                            type = clearedTransactionType,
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
                            dateShamsi = validatedActionDateShamsi
                        )
                    )
                }
                chequeDao.updateChequeStatus(chequeId, ChequeStatus.CLEARED, accountId, validatedActionDateShamsi)
            }

            ChequeStatus.BOUNCED -> {
                if (cheque.status == ChequeStatus.CLEARED) {
                    val accountId = cheque.depositedBankAccountId
                        ?: throw IllegalStateException("حساب بانکی چک وصول‌شده مشخص نیست؛ امکان ثبت برگشت امن وجود ندارد.")
                    if (isReceivable) {
                        // چک دریافتی که قبلاً واریز شده بود: کسر مجدد از بانک
                        recordChequeBankReversal(cheque, accountId, "برگشت چک دریافتی", reasonOrNotes, validatedActionDateShamsi)
                    } else {
                        // چک پرداختی که قبلاً کسر شده بود: بازگشت وجه به حساب بانک ما
                        adjustAccountBalanceSafely(accountId, cheque.amount)
                        val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                        transactionDao.insertTransaction(
                            FinancialTransaction(
                                // Reversal of our own cheque is a cash inflow, not revenue.
                                type = "برگشت_پرداخت_چک",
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
                                dateShamsi = validatedActionDateShamsi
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
                        recordChequeBankReversal(cheque, accountId, "استرداد چک دریافتی", reasonOrNotes, validatedActionDateShamsi)
                    } else {
                        recordOwnChequeBankReversal(
                            cheque, accountId,
                            if (newStatus == ChequeStatus.REFUNDED) "استرداد چک پرداختی" else "ابطال چک پرداختی",
                            reasonOrNotes,
                            validatedActionDateShamsi
                        )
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
                        recordChequeBankReversal(cheque, accountId, "ابطال چک دریافتی", reasonOrNotes, validatedActionDateShamsi)
                    } else {
                        recordOwnChequeBankReversal(
                            cheque, accountId,
                            if (newStatus == ChequeStatus.REFUNDED) "استرداد چک پرداختی" else "ابطال چک پرداختی",
                            reasonOrNotes,
                            validatedActionDateShamsi
                        )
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
        val auditAction = when (newStatus) {
            ChequeStatus.CLEARED -> "وصول چک"
            ChequeStatus.BOUNCED -> "برگشت چک"
            ChequeStatus.VOIDED -> "ابطال چک"
            ChequeStatus.REFUNDED -> "استرداد چک"
            else -> "تغییر وضعیت چک"
        }
        val auditDetail = when (newStatus) {
            ChequeStatus.CLEARED -> "چک شماره ${cheque.chequeNumber} به حساب بانکی منتقل شد"
            ChequeStatus.BOUNCED -> "چک شماره ${cheque.chequeNumber} برگشت خورد: $reasonOrNotes"
            ChequeStatus.VOIDED -> "چک شماره ${cheque.chequeNumber} باطل شد: $reasonOrNotes"
            ChequeStatus.REFUNDED -> "چک شماره ${cheque.chequeNumber} مسترد شد: $reasonOrNotes"
            else -> "وضعیت چک شماره ${cheque.chequeNumber} تغییر کرد"
        }
        insertAuditInCurrentTransaction(
            action = auditAction,
            entityType = "چک",
            entityId = chequeId,
            description = auditDetail,
            dateShamsi = validatedActionDateShamsi
        )
    }

    // --- Record Manual Stock Adjustment ---
    suspend fun recordManualStockAdjustment(
        productId: Long,
        quantityDelta: Double,
        type: String, // ورود_دستی, خروج_دستی, ضایعات, اصلاح_موجودی
        reason: String
    ) = database.withTransaction {
        require(quantityDelta.isFinite() && quantityDelta != 0.0) {
            "مقدار اصلاح موجودی باید عددی معتبر و غیرصفر باشد."
        }
        require(type in setOf("ورود_دستی", "خروج_دستی", "ضایعات")) {
            "نوع عملیات انبار معتبر نیست."
        }
        val product = productDao.getProductByIdDirect(productId) ?: return@withTransaction
        require(product.currentStock.isFinite()) { "موجودی فعلی کالا معتبر نیست." }
        val newStock = product.currentStock + quantityDelta
        require(newStock.isFinite()) { "موجودی جدید کالا از محدوده عددی معتبر خارج است." }
        productDao.updateStock(productId, newStock)

        val movementTimestamp = System.currentTimeMillis()
        val movementDate = PersianDateHelper.getTodayPersianString()
        val stockMovementId = stockDao.insertMovement(
            StockMovement(
                productId = productId,
                productName = product.name,
                type = type,
                quantity = quantityDelta,
                previousStock = product.currentStock,
                newStock = newStock,
                unitPrice = product.purchasePrice,
                reason = reason,
                timestamp = movementTimestamp,
                dateShamsi = movementDate
            )
        )
        val manualEvent = MovingAverageCosting.Event(
            sourceKey = "manual-stock:$stockMovementId",
            occurredAt = movementTimestamp,
            sequence = stockMovementId,
            kind = if (quantityDelta > 0.0) MovingAverageCosting.EventKind.RECEIPT
                else MovingAverageCosting.EventKind.ISSUE,
            quantity = kotlin.math.abs(quantityDelta),
            unitCost = 0L,
            unitCostKnown = false
        )
        rebuildInventoryCostLedger(
            productId = productId,
            openingQuantityIfEmpty = product.currentStock,
            newEvents = listOf(Triple(manualEvent, stockMovementId, 0L))
        )
        insertAuditInCurrentTransaction(
            action = "اصلاح موجودی",
            entityType = "انبار",
            entityId = productId,
            description = "اصلاح موجودی ${product.name}: $reason"
        )
    }

    // --- Record Standalone Financial Transaction (Receipt / Payment / Expense / Income) ---
    suspend fun recordTransaction(transaction: FinancialTransaction) = database.withTransaction {
        require(transaction.amount > 0L) { "مبلغ تراکنش باید بزرگتر از صفر باشد." }
        if (transaction.type in listOf("دریافت_از_مشتری", "پرداخت_به_تأمین_کننده")) {
            val isSupplierPayment = transaction.type == "پرداخت_به_تأمین_کننده"
            val customerId = transaction.customerId
                ?: throw IllegalArgumentException(
                    if (isSupplierPayment) "برای ثبت پرداخت، انتخاب تأمین‌کننده الزامی است."
                    else "برای ثبت دریافت از مشتری، انتخاب طرف حساب الزامی است."
                )
            val party = customerDao.getCustomerByIdDirect(customerId)
                ?: throw IllegalArgumentException(
                    if (isSupplierPayment) "تأمین‌کننده انتخاب‌شده یافت نشد."
                    else "مشتری انتخاب‌شده برای ثبت دریافت یافت نشد."
                )
            val allowedPartyTypes = if (isSupplierPayment) {
                setOf("تأمین‌کننده", "هر دو")
            } else {
                setOf("مشتری", "هر دو")
            }
            require(party.type in allowedPartyTypes) {
                if (isSupplierPayment) "برای ثبت پرداخت، طرف حساب باید از نوع تأمین‌کننده یا هر دو باشد."
                else "برای ثبت دریافت از مشتری، طرف حساب باید از نوع مشتری یا هر دو باشد."
            }
            require(transaction.bankAccountId != null) {
                if (isSupplierPayment) "برای ثبت پرداخت، انتخاب صندوق یا حساب بانکی مبدأ الزامی است."
                else "برای ثبت دریافت، انتخاب صندوق یا حساب بانکی مقصد الزامی است."
            }
        }
        transaction.bankAccountId?.let { accId ->
            val account = accountAndSettingsDao.getAccountByIdDirect(accId)
                ?: throw IllegalArgumentException("حساب مالی انتخاب‌شده یافت نشد.")
            require(account.isActive) { "حساب غیرفعال برای تراکنش جدید قابل استفاده نیست." }
        }
        transactionDao.insertTransaction(transaction)

        // Adjust Account Balance
        transaction.bankAccountId?.let { accId ->
            val isIncome = transaction.type in listOf("دریافت_از_مشتری", "دریافت_از_تأمین_کننده", "درآمد_متفرقه", "تسویه_فاکتور")
            val delta = if (isIncome) transaction.amount else -transaction.amount
            adjustAccountBalanceSafely(accId, delta)
        }

        // Adjust Customer Balance if tied to customer
        transaction.customerId?.let { custId ->
            if (transaction.type == "دریافت_از_مشتری") {
                adjustCustomerBalanceSafely(custId, Math.negateExact(transaction.amount)) // کاهش طلب
            } else if (transaction.type == "پرداخت_به_تأمین_کننده") {
                adjustCustomerBalanceSafely(custId, transaction.amount) // کاهش بدهی
            }
        }
        insertAuditInCurrentTransaction(
            action = "ثبت تراکنش",
            entityType = "تراکنش مالی",
            entityId = null,
            description = "${transaction.type} به مبلغ ${transaction.amount} ثبت شد"
        )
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

        adjustAccountBalanceSafely(fromAccountId, Math.negateExact(amount))
        adjustAccountBalanceSafely(toAccountId, amount)

        val todayShamsi = PersianDateHelper.getTodayPersianString()
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "انتقال_حساب",
                amount = amount,
                bankAccountId = fromAccountId,
                bankAccountName = fromAccount.title,
                toBankAccountId = toAccountId,
                category = "انتقال بین حساب‌ها",
                description = "انتقال وجه از [${fromAccount.title}] به [${toAccount.title}]: $description",
                timestamp = System.currentTimeMillis(),
                dateShamsi = todayShamsi
            )
        )
        insertAuditInCurrentTransaction(
            action = "انتقال وجه",
            entityType = "حساب بانکی",
            entityId = fromAccountId,
            description = "انتقال مبلغ $amount از ${fromAccount.title} به ${toAccount.title}: $description"
        )
    }

    // --- Financial Accounts Management (Requirement #1) ---
    suspend fun getActiveAccountsDirect(): List<BankAccount> = accountAndSettingsDao.getActiveAccountsDirect()

    fun getAccountById(id: Long): Flow<BankAccount?> = accountAndSettingsDao.getAccountById(id)

    suspend fun getAccountByIdDirect(id: Long): BankAccount? = accountAndSettingsDao.getAccountByIdDirect(id)

    suspend fun setAccountActiveStatus(id: Long, isActive: Boolean) = database.withTransaction {
        val current = accountAndSettingsDao.getAccountByIdDirect(id)
            ?: throw IllegalArgumentException("حساب بانکی موردنظر یافت نشد.")
        if (current.isActive == isActive) return@withTransaction
        accountAndSettingsDao.setAccountActiveStatus(id, isActive)
        insertAuditInCurrentTransaction(
            action = if (isActive) "فعال‌سازی حساب" else "غیرفعال‌سازی حساب",
            entityType = "حساب بانکی",
            entityId = id,
            description = "حساب ${current.title} ${if (isActive) "فعال" else "غیرفعال"} شد"
        )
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

        adjustAccountBalanceSafely(bankAccountId, amount)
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

        adjustAccountBalanceSafely(bankAccountId, Math.negateExact(amount))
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

    suspend fun hasRecordedInvoicePaymentsDirect(invoiceId: Long): Boolean {
        val invoice = invoiceDao.getInvoiceByIdDirect(invoiceId) ?: return false
        if (invoice.paidAmount > 0L) return true
        if (invoiceDao.getPaymentsForInvoiceDirect(invoiceId).isNotEmpty()) return true
        if (getChequesOwnedByInvoice(invoice).isNotEmpty()) return true
        return transactionDao.getTransactionsForInvoiceDirect(invoice.invoiceNumber).any { transaction ->
            transaction.invoicePaymentId != null ||
                transaction.type in setOf("دریافت_از_مشتری", "برگشت_وصول_چک")
        }
    }

    fun calculatePaymentBreakdown(finalTotal: Long, payments: List<InvoicePayment>): Triple<Long, Long, Long> {
        val totalPaid = sumInvoicePaymentAmounts(payments.map { it.amount })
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
        require(invoice.status == "قطعی") {
            "ثبت پرداخت مرحله‌ای فقط برای فاکتور قطعی مجاز است."
        }

        if (payment.amount <= 0) {
            throw IllegalArgumentException("مبلغ دریافت باید بزرگتر از صفر باشد.")
        }
        val validatedPaymentDate = normalizeAndValidateChequeDate(paymentDateShamsi)
        val validatedChequeDueDate = if (payment.method == PaymentMethod.CHEQUE) {
            normalizeAndValidateChequeDate(
                dueDateShamsi.ifBlank { invoice.dueDateShamsi.ifBlank { validatedPaymentDate } }
            )
        } else null
        require(payment.method in listOf(
            PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER,
            PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE
        )) {
            "روش دریافت انتخاب‌شده معتبر نیست."
        }
        require(payment.method != PaymentMethod.RECEIVED_CHEQUE || invoice.type == "خرید") {
            "چک دریافتی از مشتری فقط برای تسویه فاکتور خرید قابل استفاده است."
        }
        payment.bankAccountId?.let { accountId ->
            val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                ?: throw IllegalArgumentException("حساب انتخاب‌شده برای دریافت یافت نشد.")
            require(account.isActive) { "حساب غیرفعال برای دریافت جدید قابل استفاده نیست." }
        }

        // جلوگیری از ثبت دوباره دریافت تکراری (Duplicate payment prevention)
        val existingPayments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        val alreadyPaid = sumInvoicePaymentAmounts(existingPayments.map { it.amount })
        val remainingBeforePayment = (invoice.finalTotal - alreadyPaid).coerceAtLeast(0L)
        require(payment.amount <= remainingBeforePayment) {
            "مبلغ دریافت از مانده فاکتور بیشتر است. مانده قابل دریافت: $remainingBeforePayment"
        }
        val isDuplicate = existingPayments.any {
            it.method == payment.method &&
            it.amount == payment.amount &&
            it.trackingNumber.isNotBlank() &&
            it.trackingNumber == payment.trackingNumber
        }
        if (isDuplicate) {
            throw IllegalStateException("این دریافت قبلاً با شماره پیگیری «${payment.trackingNumber}» برای این فاکتور ثبت شده است.")
        }

        val isIncomingSettlement = invoice.type in listOf("فروش", "برگشت_خرید")
        var linkedChequeId: Long? = payment.chequeId

        // Persist payment identity before creating linked ledger transactions.
        // The enclosing Room transaction rolls this row back if a later step fails.
        val paymentToInsert = payment.copy(
            invoiceId = invoiceId,
            invoiceNumber = invoice.invoiceNumber,
            chequeId = linkedChequeId
        )
        val paymentId = invoiceDao.insertInvoicePayment(paymentToInsert)

        // پردازش بر اساس روش دریافت
        when (payment.method) {
            PaymentMethod.CHEQUE -> {
                // دریافت چک یا صدور چک نباید به اشتباه معادل وجه نقد وصول شده بلافاصله در بانک منظور شود
                // چک با وضعیت "در انتظار وصول" ثبت می‌شود و موجودی حساب بانکی فعلاً کسر یا اضافه نمی‌شود
                val chequeNumber = payment.trackingNumber.ifBlank { "چک-${invoice.invoiceNumber}-${System.currentTimeMillis()}" }
                val chequeType = if (isIncomingSettlement) ChequeType.RECEIVABLE else ChequeType.PAYABLE
                val drawer = if (isIncomingSettlement) {
                    invoice.customerName.ifBlank { "مشتری" }
                } else {
                    val owner = accountAndSettingsDao.getSettingsDirect()?.ownerName
                    owner?.ifBlank { "مدیریت" } ?: "مدیریت"
                }

                val newCheque = Cheque(
                    chequeNumber = chequeNumber,
                    amount = payment.amount,
                    bankName = payment.bankAccountTitle.ifBlank { if (isIncomingSettlement) "بانک صادرکننده" else "بانک جاری" },
                    drawerName = drawer,
                    dueDateShamsi = requireNotNull(validatedChequeDueDate),
                    status = ChequeStatus.PENDING,
                    type = chequeType,
                    customerId = if (invoice.customerId > 0) invoice.customerId else null,
                    customerName = invoice.customerName,
                    invoiceNumber = invoice.invoiceNumber,
                    invoiceId = invoice.id,
                    depositedBankAccountId = payment.bankAccountId,
                    notes = payment.notes.ifBlank {
                        if (isIncomingSettlement) "دریافت چک بابت فاکتور ${invoice.invoiceNumber}"
                        else "صدور چک به تأمین‌کننده بابت فاکتور خرید ${invoice.invoiceNumber}"
                    },
                    timestamp = System.currentTimeMillis(),
                    dateShamsi = validatedPaymentDate
                )
                linkedChequeId = chequeDao.insertCheque(newCheque)
                invoiceDao.updatePayment(paymentToInsert.copy(id = paymentId, chequeId = linkedChequeId))
            }
            PaymentMethod.RECEIVED_CHEQUE -> {
                val receivedChequeId = payment.chequeId
                    ?: throw IllegalArgumentException("چک دریافتی انتخاب‌شده مشخص نیست.")
                val receivedCheque = chequeDao.getChequeByIdDirect(receivedChequeId)
                    ?: throw IllegalArgumentException("چک دریافتی انتخاب‌شده یافت نشد.")
                require(receivedCheque.type == ChequeType.RECEIVABLE &&
                    receivedCheque.status == ChequeStatus.PENDING) {
                    "فقط چک دریافتیِ در انتظار وصول و خرج‌نشده قابل استفاده است."
                }
                require(receivedCheque.amount == payment.amount) {
                    "مبلغ پرداخت باید دقیقاً برابر مبلغ چک انتخاب‌شده باشد."
                }
                require(receivedCheque.invoiceId != invoice.id) {
                    "چک دریافتی نمی‌تواند برای تسویه همان فاکتوری که بابت آن دریافت شده استفاده شود."
                }
                chequeDao.updateCheque(receivedCheque.copy(
                    status = ChequeStatus.TRANSFERRED,
                    transferredToName = invoice.customerName,
                    transferredDateShamsi = validatedPaymentDate,
                    transferNotes = "خرج بابت فاکتور خرید ${invoice.invoiceNumber}",
                    notes = listOf(receivedCheque.notes, "خرج بابت فاکتور خرید ${invoice.invoiceNumber}")
                        .filter { it.isNotBlank() }.joinToString(" | ")
                ))
                val destinationTransactionId = transactionDao.insertTransaction(
                    FinancialTransaction(
                        type = "پرداخت_به_تأمین_کننده",
                        amount = payment.amount,
                        customerId = if (invoice.customerId > 0) invoice.customerId else null,
                        customerName = invoice.customerName,
                        category = "تسویه فاکتور خرید ${invoice.invoiceNumber} با چک دریافتی",
                        paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
                        invoicePaymentId = paymentId,
                        trackingNumber = receivedCheque.chequeNumber,
                        referenceInvoiceNumber = invoice.invoiceNumber,
                        description = "واگذاری چک دریافتی شماره ${receivedCheque.chequeNumber} بابت فاکتور خرید ${invoice.invoiceNumber}",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = validatedPaymentDate
                    )
                )
                recordChequeTransfer(
                    cheque = receivedCheque,
                    destinationType = ChequeTransferDestination.PURCHASE_INVOICE,
                    recipientName = invoice.customerName,
                    transferDateShamsi = validatedPaymentDate,
                    notes = "تسویه فاکتور خرید ${invoice.invoiceNumber}",
                    destinationInvoiceId = invoice.id,
                    destinationInvoicePaymentId = paymentId,
                    destinationFinancialTransactionId = destinationTransactionId
                )
            }
            PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER -> {
                // دریافت‌های نقدی، کارتخوان یا حواله بلافاصله حساب مقصد را به‌روزرسانی می‌کنند
                payment.bankAccountId?.let { accId ->
                    val delta = if (isIncomingSettlement) payment.amount else -payment.amount
                    adjustAccountBalanceSafely(accId, delta)
                }

                val accountTitle = payment.bankAccountId?.let { accId ->
                    accountAndSettingsDao.getAccountByIdDirect(accId)?.title
                } ?: payment.bankAccountTitle.ifBlank { "حساب مالی" }

                transactionDao.insertTransaction(
                    FinancialTransaction(
                        type = when (invoice.type) {
                            "فروش" -> "دریافت_از_مشتری"
                            "برگشت_خرید" -> "دریافت_از_تأمین_کننده"
                            "خرید" -> "پرداخت_به_تأمین_کننده"
                            "برگشت_فروش" -> "پرداخت_به_مشتری"
                            else -> "تسویه_فاکتور"
                        },
                        amount = payment.amount,
                        customerId = if (invoice.customerId > 0) invoice.customerId else null,
                        customerName = invoice.customerName,
                        bankAccountId = payment.bankAccountId,
                        bankAccountName = accountTitle,
                        category = "تسویه فاکتور ${invoice.invoiceNumber}",
                        paymentMethod = payment.method,
                        invoicePaymentId = paymentId,
                        trackingNumber = payment.trackingNumber,
                        referenceInvoiceNumber = invoice.invoiceNumber,
                        description = "ثبت تسویه (${payment.method}) بابت فاکتور ${invoice.invoiceNumber}",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = validatedPaymentDate
                    )
                )
            }
        }

        // به‌روزرسانی مانده حساب مشتری
        if (invoice.customerId > 0) {
            val customerDelta = if (isIncomingSettlement) -payment.amount else payment.amount
            adjustCustomerBalanceSafely(invoice.customerId, customerDelta)
        }

        // محاسبه و بازنگری مجدد مانده فاکتور به صورت صحیح
        val allCurrentPayments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        val totalPaid = sumInvoicePaymentAmounts(allCurrentPayments.map { it.amount })
        val remaining = maxOf(0L, invoice.finalTotal - totalPaid)
        invoiceDao.updateInvoiceFinancials(invoiceId, totalPaid, remaining)

        paymentId
    }

    suspend fun deleteInvoicePayment(payment: InvoicePayment) = database.withTransaction {
        require(payment.id > 0L) {
            "شناسه پرداخت معتبر نیست؛ برای جلوگیری از تغییر اشتباه سوابق مالی، حذف انجام نشد."
        }
        // Never trust a possibly stale UI object for amounts, method, bank or cheque links.
        // Resolve the authoritative row by its identity inside the same database transaction.
        val paymentToDelete = invoiceDao.getPaymentsForInvoiceDirect(payment.invoiceId)
            .singleOrNull { it.id == payment.id }
            ?: throw IllegalStateException("پرداخت موردنظر دیگر در این فاکتور وجود ندارد؛ اطلاعات را تازه‌سازی کنید.")
        // A received cheque has already been transferred out to settle a purchase invoice.
        // It is not an ordinary removable payment: deleting its row would orphan the
        // original receivable cheque and its transfer history, especially in legacy
        // backups where chequeId may be missing. Invoice edit/cancel already follows
        // the same fail-closed rule in reverseFinalizedInvoiceEffects.
        require(paymentToDelete.method != PaymentMethod.RECEIVED_CHEQUE) {
            "پرداخت با چک دریافتیِ واگذارشده قابل حذف مستقیم نیست؛ برای حفظ سابقه واگذاری و تسویه، این عملیات متوقف شد."
        }
        val invoice = invoiceDao.getInvoiceByIdDirect(paymentToDelete.invoiceId)
        if (paymentToDelete.method in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE)) {
            val linkedCheque = paymentToDelete.chequeId?.let { chequeDao.getChequeByIdDirect(it) }
                ?: invoice?.let { inv ->
                    val matchingCheques = getChequesOwnedByInvoice(inv).filter {
                        // Match every status before validating it below. Filtering to PENDING
                        // here would hide a cleared/transferred legacy cheque when chequeId is null,
                        // allowing its invoice payment row to be deleted and orphaning history.
                        it.amount == paymentToDelete.amount &&
                        (it.chequeNumber == paymentToDelete.trackingNumber || paymentToDelete.trackingNumber.isBlank())
                    }
                    require(matchingCheques.size <= 1) {
                        "چند چک با مشخصات این پرداخت مطابقت دارند؛ برای جلوگیری از حذف سابقه اشتباه، ابتدا ارتباط چک را مشخص کنید."
                    }
                    matchingCheques.singleOrNull()
                }
            if (linkedCheque != null) {
                val linkedInvoice = invoice
                    ?: throw IllegalStateException("فاکتور مرتبط با پرداخت چک یافت نشد؛ حذف متوقف شد.")
                val chequeBelongsToInvoice =
                    linkedCheque.invoiceId == linkedInvoice.id ||
                        (linkedCheque.invoiceId == null &&
                            linkedCheque.invoiceNumber == linkedInvoice.invoiceNumber)
                require(chequeBelongsToInvoice) {
                    "چک متصل به این پرداخت متعلق به فاکتور دیگری است؛ برای جلوگیری از حذف سابقه اشتباه، عملیات متوقف شد."
                }
                val expectedChequeType = if (
                    linkedInvoice.type in listOf("فروش", "برگشت_خرید")
                ) ChequeType.RECEIVABLE else ChequeType.PAYABLE
                require(
                    linkedCheque.type == expectedChequeType &&
                        linkedCheque.amount == paymentToDelete.amount &&
                        (paymentToDelete.trackingNumber.isBlank() ||
                            linkedCheque.chequeNumber == paymentToDelete.trackingNumber)
                ) {
                    "مشخصات چک با ردیف پرداخت مطابقت ندارد؛ حذف امن انجام نشد."
                }
                require(linkedCheque.status == ChequeStatus.PENDING) {
                    "پرداخت متصل به چک وصول‌شده یا دارای وضعیت نهایی قابل حذف نیست."
                }
                // Validate the complete leaf ledger before releasing an issued leaf.
                // This mirrors deleteCheque so deleting a payment cannot silently
                // decrement a corrupt/missing cheque-book record.
                val chequeBook = linkedCheque.chequeBookId?.let { bookId ->
                    chequeBookDao.getChequeBookByIdDirect(bookId)
                        ?: throw IllegalStateException(
                            "دسته‌چک متصل به این برگ یافت نشد؛ حذف پرداخت متوقف شد."
                        )
                }
                if (chequeBook != null) {
                    val issuedLeafNumbers = validateChequeBookUsage(chequeBook)
                    val leafNumber = PersianDateHelper.toEnglishDigits(
                        linkedCheque.chequeNumber
                    ).trim().toLongOrNull()
                        ?: throw IllegalStateException(
                            "شماره برگ چک نامعتبر است؛ حذف پرداخت متوقف شد."
                        )
                    require(leafNumber in issuedLeafNumbers) {
                        "برگ چک در سوابق دسته‌چک پیدا نشد؛ حذف پرداخت متوقف شد."
                    }
                }
                chequeDao.deleteCheque(linkedCheque)
                if (chequeBook != null) {
                    chequeBookDao.decrementUsedLeaves(chequeBook.id)
                }
            }
        }
        // Remove only the ledger row belonging to this paymentToDelete. Deleting all invoice
        // transactions here would erase unrelated settlements on the same invoice.
        if (invoice != null && paymentToDelete.method in listOf(
                PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER, PaymentMethod.RECEIVED_CHEQUE
            )
        ) {
            val transactionType = when (invoice.type) {
                "فروش" -> "دریافت_از_مشتری"
                "برگشت_خرید" -> "دریافت_از_تأمین_کننده"
                "خرید" -> "پرداخت_به_تأمین_کننده"
                "برگشت_فروش" -> "پرداخت_به_مشتری"
                else -> "تسویه_فاکتور"
            }
            val exactLinkedTransaction = if (paymentToDelete.id > 0L) {
                transactionDao.getTransactionByInvoicePaymentIdDirect(paymentToDelete.id)
            } else null
            if (exactLinkedTransaction != null) {
                // The payment ID is the primary link, but validate the row before
                // deleting it so a corrupt/stale cross-invoice link cannot erase
                // an unrelated ledger transaction.
                check(
                    exactLinkedTransaction.referenceInvoiceNumber == invoice.invoiceNumber &&
                        exactLinkedTransaction.type == transactionType &&
                        exactLinkedTransaction.amount == paymentToDelete.amount &&
                        exactLinkedTransaction.paymentMethod == paymentToDelete.method &&
                        exactLinkedTransaction.trackingNumber == paymentToDelete.trackingNumber
                ) {
                    "تراکنش متصل به این پرداخت با فاکتور یا مشخصات پرداخت تطابق ندارد؛ حذف برای حفظ سوابق مالی متوقف شد."
                }
            }
            val transactionToDelete = exactLinkedTransaction ?: run {
                // Legacy records have no identity. If more than one candidate matches,
                // fail the whole transaction; deleting the payment while leaving ambiguous
                // ledger rows would corrupt the invoice statement and account history.
                val legacyCandidates = transactionDao.getLegacyInvoicePaymentTransactionsDirect(
                    invoiceNumber = invoice.invoiceNumber,
                    transactionType = transactionType,
                    amount = paymentToDelete.amount,
                    paymentMethod = paymentToDelete.method,
                    trackingNumber = paymentToDelete.trackingNumber
                )
                check(legacyCandidates.size <= 1) {
                    "چند تراکنش قدیمی با این پرداخت مطابقت دارند؛ حذف پرداخت متوقف شد تا سوابق مالی ناهماهنگ نشوند."
                }
                legacyCandidates.singleOrNull()
            }
            transactionToDelete?.let { transactionDao.deleteTransaction(it) }
        }

        invoiceDao.deletePayment(paymentToDelete)

        // معکوس کردن اثر حساب و مشتری در صورت لزوم
        if (invoice != null) {
            val isIncomingSettlement = invoice.type in listOf("فروش", "برگشت_خرید")
            if (paymentToDelete.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
                paymentToDelete.bankAccountId?.let { accId ->
                    val reverseDelta = if (isIncomingSettlement) -paymentToDelete.amount else paymentToDelete.amount
                    adjustAccountBalanceSafely(accId, reverseDelta)
                }
            }
            if (invoice.customerId > 0) {
                val reverseCustomerDelta = when (invoice.type) {
                    "فروش" -> paymentToDelete.amount
                    "برگشت_فروش" -> -paymentToDelete.amount
                    "خرید" -> -paymentToDelete.amount
                    "برگشت_خرید" -> paymentToDelete.amount
                    else -> 0L
                }
                adjustCustomerBalanceSafely(invoice.customerId, reverseCustomerDelta)
            }

            // بازنگری مبالغ
            val allCurrentPayments = invoiceDao.getPaymentsForInvoiceDirect(paymentToDelete.invoiceId)
            val totalPaid = sumInvoicePaymentAmounts(allCurrentPayments.map { it.amount })
            val remaining = maxOf(0L, invoice.finalTotal - totalPaid)
            invoiceDao.updateInvoiceFinancials(paymentToDelete.invoiceId, totalPaid, remaining)
        }

        insertAuditInCurrentTransaction(
            action = "حذف پرداخت فاکتور",
            entityType = "پرداخت فاکتور",
            entityId = paymentToDelete.id.takeIf { it > 0L },
            description = "ردیف پرداخت به مبلغ ${paymentToDelete.amount} از فاکتور ${invoice?.invoiceNumber ?: paymentToDelete.invoiceNumber} حذف شد",
            dateShamsi = invoice?.dateShamsi?.takeIf { it.isNotBlank() }
                ?: PersianDateHelper.getTodayPersianString()
        )
    }

    // --- Data Access for PDF & Direct Operations ---
    suspend fun getInvoiceWithItemsDirect(invoiceId: Long): InvoiceWithItems? {
        val invoice = invoiceDao.getInvoiceByIdDirect(invoiceId) ?: return null
        val items = invoiceDao.getItemsForInvoiceDirect(invoiceId)
        val payments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        return InvoiceWithItems(invoice, items, payments)
    }

    suspend fun insertInvoicePayments(payments: List<InvoicePayment>): List<Long> {
        return invoiceDao.insertInvoicePayments(payments)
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
        @Suppress("UNUSED_PARAMETER") hasItemsInBackup: Boolean = true,
        @Suppress("UNUSED_PARAMETER") hasPaymentsInBackup: Boolean = true
    ): Map<Long, Long> {
        val idMapping = mutableMapOf<Long, Long>()

        // Restore source invoices before returns so every modern return reference can
        // be resolved through an invoice that was actually present in this backup.
        // Never fall back to a raw device-local ID: it may collide with an unrelated
        // invoice on the receiving device.
        for (rawIncoming in invoices.sortedBy {
            if (it.type == "برگشت_فروش" || it.type == "برگشت_خرید") 1 else 0
        }) {
            val mappedSourceInvoiceId = when (rawIncoming.type) {
                "برگشت_فروش", "برگشت_خرید" -> rawIncoming.sourceInvoiceId?.let { sourceId ->
                    val mappedId = idMapping[sourceId]
                        ?: throw IllegalArgumentException(
                            "فاکتور اصلی برگشت در فایل پشتیبان وجود ندارد یا قابل نگاشت نیست؛ بازیابی متوقف شد."
                        )
                    val sourceInvoice = invoiceDao.getInvoiceByIdDirect(mappedId)
                        ?: throw IllegalArgumentException(
                            "فاکتور اصلی برگشت پس از نگاشت در دستگاه مقصد یافت نشد؛ بازیابی متوقف شد."
                        )
                    val expectedSourceType = if (rawIncoming.type == "برگشت_فروش") "فروش" else "خرید"
                    require(sourceInvoice.type == expectedSourceType && sourceInvoice.status == "قطعی") {
                        "فاکتور اصلی برگشت باید از نوع $expectedSourceType و قطعی باشد؛ بازیابی متوقف شد."
                    }
                    require(
                        rawIncoming.customerId <= 0L || sourceInvoice.customerId <= 0L ||
                            rawIncoming.customerId == sourceInvoice.customerId
                    ) {
                        "طرف‌حساب فاکتور برگشت با فاکتور اصلی آن یکسان نیست؛ بازیابی متوقف شد."
                    }
                    mappedId
                }
                else -> rawIncoming.sourceInvoiceId?.let { idMapping[it] ?: it }
            }
            val incoming = rawIncoming.copy(sourceInvoiceId = mappedSourceInvoiceId)
            val existingByNumber = incoming.invoiceNumber.takeIf { it.isNotBlank() }
                ?.let { invoiceDao.getInvoiceByNumberDirect(it) }
            val existingById = incoming.id.takeIf { it > 0L }
                ?.let { invoiceDao.getInvoiceByIdDirect(it) }

            if (existingById != null &&
                incoming.invoiceNumber.isNotBlank() &&
                existingById.invoiceNumber != incoming.invoiceNumber
            ) {
                throw IllegalStateException(
                    "تعارض شناسه فاکتور: شناسه ${incoming.id} در دستگاه متعلق به فاکتور «${existingById.invoiceNumber}» است، نه «${incoming.invoiceNumber}»."
                )
            }

            if (existingByNumber != null && existingById != null &&
                existingByNumber.id != existingById.id
            ) {
                throw IllegalStateException(
                    "تعارض هویت فاکتور: شماره «${incoming.invoiceNumber}» و شناسه ${incoming.id} به دو فاکتور متفاوت اشاره می‌کنند."
                )
            }

            // A matching invoice number is not sufficient to merge financial history:
            // the invoice must also belong to the same party when both records carry
            // a live customer link. Cross-device customer-ID remapping is handled
            // before this method is called; until a safe mapping exists, fail closed.
            if (existingByNumber != null &&
                incoming.customerId > 0L &&
                existingByNumber.customerId > 0L &&
                incoming.customerId != existingByNumber.customerId
            ) {
                throw IllegalStateException(
                    "تعارض طرف‌حساب فاکتور: شماره «${incoming.invoiceNumber}» در دستگاه مقصد به طرف‌حساب دیگری متصل است. برای جلوگیری از جابه‌جایی سوابق مالی، بازیابی متوقف شد."
                )
            }

            // Existing invoices are intentionally never updated from a backup.
            // The incoming ID is mapped to the current invoice ID so new child rows
            // can be attached without replacing current financial values or history.
            val targetId = when {
                existingByNumber != null -> existingByNumber.id
                existingById != null -> existingById.id
                else -> {
                    val insertedId = invoiceDao.insertInvoice(incoming)
                    if (insertedId > 0L) insertedId else incoming.id
                }
            }

            if (incoming.id > 0L) idMapping[incoming.id] = targetId
        }

        return idMapping
    }

    suspend fun clearInvoiceItemsForRestore(invoiceIds: Collection<Long>) {
        invoiceIds.distinct().forEach { invoiceDao.deleteItemsForInvoice(it) }
    }

    suspend fun clearInvoicePaymentsForRestore(invoiceIds: Collection<Long>) {
        invoiceIds.distinct().forEach { invoiceDao.deletePaymentsForInvoice(it) }
    }

    suspend fun insertInvoiceItemsDirect(items: List<InvoiceItem>) {
        invoiceDao.insertInvoiceItems(items)
    }

    suspend fun insertStockMovementsDirect(movements: List<StockMovement>) {
        stockDao.insertMovements(movements)
    }

    suspend fun insertTransactionsDirect(transactions: List<FinancialTransaction>): List<Long> {
        return transactionDao.insertTransactions(transactions)
    }

    suspend fun insertChequesDirect(cheques: List<Cheque>) {
        chequeDao.insertCheques(cheques)
    }

    suspend fun insertChequeTransfersDirect(records: List<ChequeTransferRecord>) {
        chequeTransferDao.insertTransfers(records)
    }

    suspend fun insertReturnedChequeCasesDirect(cases: List<ReturnedChequeCase>): List<Long> {
        return returnedChequeCaseDao.insertCases(cases)
    }

    suspend fun appendReturnedChequeCaseEventsDirect(events: List<ReturnedChequeCaseEvent>): List<Long> {
        return returnedChequeCaseDao.appendEvents(events)
    }

    /** Inserts one event so its generated local ID can be mapped before a reversal is replayed. */
    suspend fun appendReturnedChequeCaseEventDirect(event: ReturnedChequeCaseEvent): Long {
        return returnedChequeCaseDao.appendEvent(event)
    }

    // --- ChequeBooks Operations ---
    suspend fun saveChequeBook(book: ChequeBook): Long = database.withTransaction {
        require(book.seriesNumber.isNotBlank()) { "شناسه یا سری دسته‌چک الزامی است." }
        val normalizedSeriesNumber = PersianDateHelper.toEnglishDigits(book.seriesNumber.trim())
            .uppercase(java.util.Locale.ROOT)
        val duplicateSeries = chequeBookDao.getAllChequeBooksDirect().any { existing ->
            existing.id != book.id &&
                existing.bankAccountId == book.bankAccountId &&
                PersianDateHelper.toEnglishDigits(existing.seriesNumber.trim())
                    .uppercase(java.util.Locale.ROOT) == normalizedSeriesNumber
        }
        require(!duplicateSeries) {
            "این شناسه سری قبلاً برای همین حساب بانکی ثبت شده است."
        }
        require(book.startNumber > 0L && book.startNumber <= book.endNumber) {
            "شماره شروع و پایان برگ‌های دسته‌چک باید معتبر و مثبت باشند."
        }
        require(book.totalLeaves > 0) { "تعداد کل برگ‌ها باید بزرگتر از صفر باشد." }
        val numberRangeLeaves = book.endNumber - book.startNumber + 1L
        if (book.id == 0L) {
            require(numberRangeLeaves == book.totalLeaves.toLong()) {
                "تعداد کل برگ‌ها باید دقیقاً با بازه شماره شروع تا پایان دسته‌چک برابر باشد."
            }
        } else {
            val existingForValidation = chequeBookDao.getChequeBookByIdDirect(book.id)
                ?: throw IllegalArgumentException("دسته‌چک موردنظر یافت نشد.")
            val rangeChanged = book.startNumber != existingForValidation.startNumber ||
                book.endNumber != existingForValidation.endNumber ||
                book.totalLeaves != existingForValidation.totalLeaves
            if (rangeChanged) {
                require(numberRangeLeaves == book.totalLeaves.toLong()) {
                    "تعداد کل برگ‌ها باید دقیقاً با بازه شماره شروع تا پایان دسته‌چک برابر باشد."
                }
            }
        }
        val voidedLeafTokens = book.voidedLeafNumbers.split(',').filter { it.isNotBlank() }
        val voidedLeaves = parseVoidedChequeBookLeaves(book.voidedLeafNumbers)
        require(voidedLeaves.size == voidedLeafTokens.size) { "شماره برگ باطل‌شده تکراری است." }
        require(voidedLeaves.all { it in book.startNumber..book.endNumber }) {
            "شماره یکی از برگ‌های باطل‌شده خارج از محدوده دسته‌چک است."
        }
        require(book.usedLeaves >= voidedLeaves.size) {
            "تعداد برگ‌های مصرف‌شده با برگ‌های باطل‌شده سازگار نیست."
        }
        book.bankAccountId?.let { accountId ->
            require(accountAndSettingsDao.getAccountByIdDirect(accountId) != null) {
                "حساب بانکی متصل به دسته‌چک وجود ندارد."
            }
        }
        val validatedBook = book.copy(
            issueDateShamsi = book.issueDateShamsi.takeIf { it.isNotBlank() }
                ?.let(::normalizeAndValidateChequeDate).orEmpty()
        )
        val isNew = validatedBook.id == 0L
        if (isNew) {
            require(validatedBook.usedLeaves == 0 && validatedBook.voidedLeafNumbers.isBlank()) {
                "دسته‌چک جدید باید بدون برگ مصرف‌شده یا باطل‌شده ثبت شود."
            }
        }
        val savedId = if (isNew) {
            chequeBookDao.insertChequeBook(validatedBook)
        } else {
            val current = chequeBookDao.getChequeBookByIdDirect(validatedBook.id)
                ?: throw IllegalArgumentException("دسته‌چک موردنظر یافت نشد.")
            require(validatedBook.usedLeaves == current.usedLeaves) {
                "تعداد برگ‌های مصرف‌شده فقط از طریق ثبت یا حذف امن چک قابل تغییر است."
            }
            require(validatedBook.voidedLeafNumbers == current.voidedLeafNumbers) {
                "سوابق برگ‌های باطل‌شده قابل ویرایش یا حذف دستی نیستند."
            }
            val linkedCheques = chequeBookDao.countLinkedCheques(current.id)
            if (linkedCheques > 0 || current.usedLeaves > 0 || current.voidedLeafNumbers.isNotBlank()) {
                require(
                    validatedBook.bankAccountId == current.bankAccountId &&
                        validatedBook.seriesNumber == current.seriesNumber &&
                        validatedBook.startNumber == current.startNumber &&
                        validatedBook.endNumber == current.endNumber &&
                        validatedBook.totalLeaves == current.totalLeaves
                ) {
                    "حساب، سری و محدوده شماره برگ‌های دسته‌چک پس از ثبت چک قابل تغییر نیست؛ برای حفظ سوابق، فقط توضیحات و وضعیت دسته‌چک را ویرایش کنید."
                }
            }
            chequeBookDao.updateChequeBook(validatedBook)
            validatedBook.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ثبت دسته‌چک" else "ویرایش دسته‌چک",
            entityType = "دسته‌چک",
            entityId = savedId,
            description = "دسته‌چک ${validatedBook.seriesNumber} ذخیره شد"
        )
        savedId
    }

    suspend fun deleteChequeBook(book: ChequeBook) = database.withTransaction {
        val current = chequeBookDao.getChequeBookByIdDirect(book.id)
            ?: return@withTransaction
        val linkedCheques = chequeBookDao.countLinkedCheques(current.id)
        require(linkedCheques == 0 && current.usedLeaves == 0 && current.voidedLeafNumbers.isBlank()) {
            "این دسته‌چک دارای برگ استفاده‌شده، باطل‌شده یا چک ثبت‌شده است و قابل حذف نیست. برای حفظ سوابق، ابتدا آن را غیرفعال کنید."
        }
        insertAuditInCurrentTransaction(
            action = "حذف دسته‌چک",
            entityType = "دسته‌چک",
            entityId = current.id,
            description = "دسته‌چک ${current.seriesNumber} حذف شد"
        )
        chequeBookDao.deleteChequeBook(current)
    }

    suspend fun voidChequeBookLeaf(
        chequeBookId: Long,
        leafNumber: Long,
        reason: String = "ابطال برگ استفاده‌نشده"
    ) = database.withTransaction {
        val book = chequeBookDao.getChequeBookByIdDirect(chequeBookId)
            ?: throw IllegalArgumentException("دسته‌چک موردنظر یافت نشد.")
        require(book.containsLeaf(leafNumber)) { "شماره برگ خارج از محدوده این دسته‌چک است." }
        val issuedLeafNumbers = validateChequeBookUsage(book)
        val voidedLeaves = parseVoidedChequeBookLeaves(book.voidedLeafNumbers)
        require(leafNumber !in voidedLeaves) { "این برگ قبلاً باطل شده است." }
        require(leafNumber !in issuedLeafNumbers) {
            "این برگ قبلاً به‌عنوان چک صادرشده ثبت شده است؛ از عملیات ابطال همان چک استفاده کنید."
        }
        require(book.usedLeaves < book.totalLeaves) { "تمام برگ‌های این دسته‌چک تعیین‌تکلیف شده‌اند." }

        val updatedVoidedLeaves = (voidedLeaves + leafNumber).sorted().joinToString(",")
        chequeBookDao.updateChequeBook(
            book.copy(
                usedLeaves = book.usedLeaves + 1,
                voidedLeafNumbers = updatedVoidedLeaves
            )
        )
        insertAuditInCurrentTransaction(
            action = "ابطال برگ سفید دسته‌چک",
            entityType = "دسته‌چک",
            entityId = chequeBookId,
            description = "برگ شماره $leafNumber از دسته‌چک " + book.seriesNumber + " باطل شد: " + reason
        )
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

    /**
     * Re-checks cheque-book leaf invariants after backup records have been appended.
     * Called inside the restore transaction; throwing here rolls back imported cheques
     * and books together when their linked ledger is incomplete or inconsistent.
     */
    suspend fun validateChequeBookLedgersForRestore(chequeBookIds: Set<Long>) {
        chequeBookIds.forEach { bookId ->
            require(bookId > 0L) { "شناسه دسته‌چک برای اعتبارسنجی معتبر نیست." }
            val book = chequeBookDao.getChequeBookByIdDirect(bookId)
                ?: throw IllegalArgumentException("دسته‌چک مرتبط با چک بازیابی‌شده پیدا نشد؛ بازیابی متوقف شد.")
            validateChequeBookUsage(book)
        }
    }

    // --- Loans & installments ---
    suspend fun saveLoan(loan: Loan): Long = database.withTransaction {
        val validatedLoan = loan.copy(
            loanName = loan.loanName.trim(),
            bankName = loan.bankName.trim(),
            notes = loan.notes.trim()
        )
        require(validatedLoan.loanName.isNotBlank()) { "نام وام را وارد کنید." }
        require(validatedLoan.bankName.isNotBlank()) { "نام بانک را وارد کنید." }
        require(validatedLoan.totalAmount > 0L) { "مبلغ کل وام باید بزرگتر از صفر باشد." }

        val isNew = validatedLoan.id == 0L
        val savedId = if (isNew) {
            loanDao.insertLoan(validatedLoan)
        } else {
            val current = loanDao.getAllLoansDirect().firstOrNull { it.id == validatedLoan.id }
                ?: throw IllegalArgumentException("وام موردنظر یافت نشد.")
            loanDao.updateLoan(validatedLoan)
            current.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ثبت وام" else "ویرایش وام",
            entityType = "وام",
            entityId = savedId,
            description = "اطلاعات وام ${validatedLoan.loanName} ذخیره شد"
        )
        savedId
    }

    suspend fun deleteLoan(loan: Loan) = database.withTransaction {
        val current = loanDao.getAllLoansDirect().firstOrNull { it.id == loan.id }
            ?: return@withTransaction
        val linkedInstallments = loanDao.getAllInstallmentsDirect().filter { it.loanId == current.id }
        require(linkedInstallments.isEmpty()) {
            "این وام دارای اقساط و سابقه پرداخت است؛ برای جلوگیری از حذف سوابق مالی، حذف وام مجاز نیست."
        }
        insertAuditInCurrentTransaction(
            action = "حذف وام",
            entityType = "وام",
            entityId = current.id,
            description = "وام ${current.loanName} حذف شد"
        )
        loanDao.deleteLoan(current)
    }

    suspend fun addLoanInstallment(item: LoanInstallment): Long = database.withTransaction {
        require(item.amount > 0L) { "مبلغ قسط باید بزرگتر از صفر باشد." }
        val validated = item.copy(
            dueDateShamsi = PersianDateHelper.normalizeAndValidateDate(item.dueDateShamsi)
        )
        val savedId = loanDao.insertInstallment(validated)
        insertAuditInCurrentTransaction(
            action = "ثبت قسط",
            entityType = "قسط وام",
            entityId = savedId,
            description = "قسط وام به مبلغ ${validated.amount} برای تاریخ ${validated.dueDateShamsi} ثبت شد"
        )
        savedId
    }

    suspend fun updateLoanInstallment(item: LoanInstallment) = database.withTransaction {
        val current = loanDao.getAllInstallmentsDirect().firstOrNull { it.id == item.id }
            ?: throw IllegalArgumentException("قسط موردنظر یافت نشد.")
        require(!current.isPaid) {
            "قسط پرداخت‌شده قابل ویرایش نیست؛ برای حفظ سابقه پرداخت، ابتدا وضعیت پرداخت آن را اصلاح کنید."
        }
        require(item.amount > 0L) { "مبلغ قسط باید بزرگتر از صفر باشد." }
        val validated = item.copy(
            isPaid = current.isPaid,
            paidAt = current.paidAt,
            dueDateShamsi = PersianDateHelper.normalizeAndValidateDate(item.dueDateShamsi)
        )
        loanDao.updateInstallment(validated)
        insertAuditInCurrentTransaction(
            action = "ویرایش قسط",
            entityType = "قسط وام",
            entityId = current.id,
            description = "قسط با تاریخ ${validated.dueDateShamsi} و مبلغ ${validated.amount} ویرایش شد"
        )
    }

    suspend fun setLoanInstallmentPaid(item: LoanInstallment, paid: Boolean) = database.withTransaction {
        val current = loanDao.getAllInstallmentsDirect().firstOrNull { it.id == item.id }
            ?: throw IllegalArgumentException("قسط موردنظر یافت نشد.")
        if (current.isPaid == paid) return@withTransaction
        loanDao.setInstallmentPaid(current.id, paid, if (paid) System.currentTimeMillis() else null)
        insertAuditInCurrentTransaction(
            action = if (paid) "پرداخت قسط" else "بازگشت وضعیت قسط",
            entityType = "قسط وام",
            entityId = current.id,
            description = "وضعیت پرداخت قسط ${current.dueDateShamsi} به مبلغ ${current.amount} تغییر کرد"
        )
    }

    suspend fun deleteLoanInstallment(id: Long) = database.withTransaction {
        val installment = loanDao.getAllInstallmentsDirect().firstOrNull { it.id == id }
            ?: return@withTransaction
        require(!installment.isPaid) {
            "قسط پرداخت‌شده قابل حذف نیست؛ برای حفظ سابقه پرداخت، وضعیت وام را از مسیر اصلاح مالی تعیین تکلیف کنید."
        }
        insertAuditInCurrentTransaction(
            action = "حذف قسط",
            entityType = "قسط وام",
            entityId = installment.id,
            description = "قسط ${installment.dueDateShamsi} حذف شد"
        )
        loanDao.deleteInstallment(id)
    }

    fun getInstallments(loanId: Long): Flow<List<LoanInstallment>> = loanDao.getInstallments(loanId)

    /**
     * Balance updates are guarded atomically in SQLite so an overflowing INTEGER
     * addition can never be coerced to REAL and silently lose monetary precision.
     * These methods must be called inside the surrounding Room transaction.
     */
    private suspend fun adjustCustomerBalanceSafely(id: Long, delta: Long) {
        val updatedRows = customerDao.adjustCustomerBalance(id, delta)
        check(updatedRows == 1) {
            "تغییر مانده طرف حساب انجام نشد؛ طرف حساب وجود ندارد یا مبلغ از محدوده عددی مجاز خارج می‌شود."
        }
    }

    private suspend fun adjustAccountBalanceSafely(id: Long, delta: Long) {
        val updatedRows = accountAndSettingsDao.adjustAccountBalance(id, delta)
        check(updatedRows == 1) {
            "تغییر مانده حساب مالی انجام نشد؛ حساب وجود ندارد یا مبلغ از محدوده عددی مجاز خارج می‌شود."
        }
    }

    private suspend fun insertAuditInCurrentTransaction(
        action: String,
        entityType: String,
        entityId: Long?,
        description: String,
        dateShamsi: String = PersianDateHelper.getTodayPersianString()
    ) {
        auditLogDao.insert(
            AuditLog(
                action = action,
                entityType = entityType,
                entityId = entityId,
                description = description,
                dateShamsi = dateShamsi
            )
        )
    }

    // --- Operation history ---
    suspend fun recordAudit(action: String, entityType: String, entityId: Long?, description: String, dateShamsi: String) {
        auditLogDao.insert(AuditLog(action = action, entityType = entityType, entityId = entityId, description = description, dateShamsi = dateShamsi))
    }

    // --- Notes Operations ---
    suspend fun saveNote(note: Note): Long = database.withTransaction {
        require(note.title.isNotBlank()) { "عنوان یادداشت نمی‌تواند خالی باشد." }
        val validatedNote = note.copy(
            dateShamsi = note.dateShamsi.takeIf { it.isNotBlank() }
                ?.let(::normalizeAndValidateChequeDate).orEmpty(),
            dueDateShamsi = note.dueDateShamsi.takeIf { it.isNotBlank() }
                ?.let(::normalizeAndValidateChequeDate).orEmpty()
        )
        val isNew = validatedNote.id == 0L
        val savedId = if (isNew) {
            noteDao.insertNote(validatedNote)
        } else {
            val current = noteDao.getNoteByIdDirect(validatedNote.id)
                ?: throw IllegalArgumentException("یادداشت موردنظر یافت نشد.")
            noteDao.updateNote(validatedNote)
            current.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ایجاد یادداشت" else "ویرایش یادداشت",
            entityType = "یادداشت",
            entityId = savedId,
            description = if (validatedNote.isPrivateReminder) "یادداشت خصوصی ذخیره شد" else "یادداشت ${validatedNote.title} ذخیره شد",
            dateShamsi = validatedNote.dateShamsi.takeIf { it.isNotBlank() } ?: PersianDateHelper.getTodayPersianString()
        )
        savedId
    }

    suspend fun deleteNote(note: Note) = database.withTransaction {
        val current = noteDao.getNoteByIdDirect(note.id)
            ?: return@withTransaction
        insertAuditInCurrentTransaction(
            action = "حذف یادداشت",
            entityType = "یادداشت",
            entityId = current.id,
            description = if (current.isPrivateReminder) "یادداشت خصوصی حذف شد" else "یادداشت ${current.title} حذف شد"
        )
        noteDao.deleteNote(current)
    }

    suspend fun setNoteStatus(noteId: Long, isDone: Boolean) = database.withTransaction {
        val current = noteDao.getNoteByIdDirect(noteId) ?: return@withTransaction
        if (current.isDone == isDone) return@withTransaction
        noteDao.setNoteStatus(noteId, isDone)
        insertAuditInCurrentTransaction(
            action = if (isDone) "تکمیل یادداشت" else "بازگشایی یادداشت",
            entityType = "یادداشت",
            entityId = noteId,
            description = "وضعیت یادداشت تغییر کرد"
        )
    }

    suspend fun setNotePinned(noteId: Long, isPinned: Boolean) = database.withTransaction {
        val current = noteDao.getNoteByIdDirect(noteId) ?: return@withTransaction
        if (current.isPinned == isPinned) return@withTransaction
        noteDao.setNotePinned(noteId, isPinned)
        insertAuditInCurrentTransaction(
            action = if (isPinned) "سنجاق یادداشت" else "برداشتن سنجاق یادداشت",
            entityType = "یادداشت",
            entityId = noteId,
            description = "وضعیت سنجاق یادداشت تغییر کرد"
        )
    }

    fun searchNotes(query: String): Flow<List<Note>> = noteDao.searchNotes(query)

    fun getUpcomingReminderNotes(dueLimit: String): Flow<List<Note>> =
        noteDao.getUpcomingReminderNotes(dueLimit)

    suspend fun insertNotesDirect(notes: List<Note>) { noteDao.insertNotes(notes) }
    suspend fun insertLoansDirect(items: List<Loan>) { loanDao.insertLoans(items) }
    suspend fun insertLoanInstallmentsDirect(items: List<LoanInstallment>) { loanDao.insertInstallments(items) }
    suspend fun insertAuditLogsDirect(items: List<AuditLog>) { auditLogDao.insertAll(items) }


    /**
     * Restores a complete costing ledger only when its event history is internally
     * consistent and the target product has no conflicting local costing history.
     * Existing complete ledgers are treated as idempotent duplicates; partial merges
     * are refused because they could produce a misleading moving-average balance.
     */
    suspend fun restoreInventoryCostLedger(
        expectedBalances: List<InventoryCostBalance>,
        incomingMovements: List<InventoryCostMovement>
    ) = database.withTransaction {
        if (expectedBalances.isEmpty() && incomingMovements.isEmpty()) return@withTransaction
        require(incomingMovements.isNotEmpty()) {
            "بازیابی دفتر بهای تمام‌شده بدون رویدادهای مبنا مجاز نیست."
        }
        val balanceByProduct = expectedBalances.associateBy { it.productId }
        require(balanceByProduct.size == expectedBalances.size) {
            "در فایل پشتیبان، مانده بهای یک کالا تکراری است."
        }
        val movementsByProduct = incomingMovements.groupBy { it.productId }
        require(balanceByProduct.keys == movementsByProduct.keys) {
            "فهرست مانده‌ها با رویدادهای دفتر بهای تمام‌شده تطبیق ندارد."
        }

        for ((productId, productMovements) in movementsByProduct) {
            val product = productDao.getProductByIdDirect(productId)
                ?: throw IllegalArgumentException("کالای مرجع دفتر بهای تمام‌شده در دستگاه مقصد وجود ندارد.")
            require(productMovements.all { it.productId == productId && it.id == 0L }) {
                "شناسه یا ارتباط رویداد دفتر بهای تمام‌شده معتبر نیست."
            }

            val replayed = MovingAverageCosting.replay(
                productMovements.map(InventoryCostMapper::toCostingEvent)
            )
            val movementByKey = productMovements.associateBy { it.sourceKey }
            require(movementByKey.size == productMovements.size) {
                "شناسه منبع تکراری در دفتر بهای تمام‌شده وجود دارد."
            }
            val rebuiltMovements = replayed.map { applied ->
                val source = movementByKey.getValue(applied.event.sourceKey)
                InventoryCostMapper.toMovement(
                    productId = productId,
                    applied = applied,
                    sourceId = source.sourceId,
                    sourceLineId = source.sourceLineId
                )
            }
            require(rebuiltMovements.size == productMovements.size &&
                rebuiltMovements.all { rebuilt ->
                    val original = movementByKey.getValue(rebuilt.sourceKey)
                    rebuilt.copy(id = 0L) == original.copy(id = 0L)
                }) {
                "اطلاعات محاسباتی رویدادهای دفتر بهای تمام‌شده با بازپخش آن‌ها سازگار نیست."
            }

            val expectedBalance = balanceByProduct.getValue(productId)
            val rebuiltBalance = InventoryCostMapper.toBalance(
                productId, replayed.last().state, expectedBalance.updatedAt
            )
            require(rebuiltBalance == expectedBalance) {
                "مانده نهایی کالا با بازپخش دفتر بهای تمام‌شده سازگار نیست."
            }
            val physicalStockTolerance = 1e-8 * maxOf(1.0, kotlin.math.abs(product.currentStock))
            require(
                product.currentStock.isFinite() &&
                    kotlin.math.abs(rebuiltBalance.quantity - product.currentStock) <= physicalStockTolerance
            ) {
                "موجودی فیزیکی کالا با مانده دفتر بهای تمام‌شده در فایل پشتیبان تطابق ندارد."
            }

            val localMovements = inventoryCostDao.getMovementsForProduct(productId)
            val localBalance = inventoryCostDao.getBalance(productId)
            if (localMovements.isNotEmpty() || localBalance != null) {
                val sameMovements = localMovements.size == productMovements.size &&
                    localMovements.all { local ->
                        movementByKey[local.sourceKey]?.let { incoming ->
                            local.copy(id = 0L) == incoming.copy(id = 0L)
                        } == true
                    }
                require(sameMovements && localBalance?.copy(updatedAt = 0L) ==
                    expectedBalance.copy(updatedAt = 0L)) {
                    "برای این کالا دفتر بهای تمام‌شده دیگری در دستگاه مقصد وجود دارد؛ ادغام ناقص یا جایگزینی سابقه مجاز نیست."
                }
                continue
            }

            inventoryCostDao.insertMovements(rebuiltMovements)
            inventoryCostDao.upsertBalance(rebuiltBalance)
        }
    }

    suspend fun getAllDataForBackup(): Map<String, Any> = database.withTransaction {
        // Read every table from one consistent database snapshot. In particular, the
        // costing balances and their replayable movements must never come from
        // different points in time if an inventory operation runs during export.
        val settings = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
        // Strip sensitive credentials so password, salt, and raw PIN never leave the device
        val sanitizedSettings = settings.copy(
            pinCode = "",
            passwordHash = ""
        )
        mapOf(
            "customers" to customerDao.getAllCustomersDirect(),
            "products" to productDao.getAllProductsDirect(),
            "invoices" to invoiceDao.getAllInvoicesDirect(),
            "invoice_items" to invoiceDao.getAllInvoiceItemsDirect(),
            "stock_movements" to stockDao.getAllMovementsDirect(),
            "transactions" to transactionDao.getAllTransactionsDirect(),
            "accounts" to accountAndSettingsDao.getAllAccountsDirect(),
            "settings" to sanitizedSettings,
            "cheques" to chequeDao.getAllChequesDirect(),
            "cheque_transfers" to chequeTransferDao.getAllTransfersDirect(),
            "returned_cheque_cases" to returnedChequeCaseDao.getAllCasesDirect(),
            "returned_cheque_case_events" to returnedChequeCaseDao.getAllEventsDirect(),
            "payments" to invoiceDao.getAllInvoicePaymentsDirect(),
            "cheque_books" to chequeBookDao.getAllChequeBooksDirect(),
            "notes" to noteDao.getAllNotesDirect(),
            "loans" to loanDao.getAllLoansDirect(),
            "loan_installments" to loanDao.getAllInstallmentsDirect(),
            "audit_logs" to auditLogDao.getAllDirect(),
            "inventory_cost_balances" to inventoryCostDao.getAllBalances(),
            "inventory_cost_movements" to inventoryCostDao.getAllMovements()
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

        /**
         * Returns immutable cheque settlement/reversal events for an invoice.
         * These are history only: current invoice balances remain based on payment rows.
         */
        fun filterInvoiceChequeHistoryTransactions(
            transactions: List<FinancialTransaction>
        ): List<FinancialTransaction> {
            val chequeEventTypes = setOf(
                "دریافت_از_مشتری",
                "دریافت_از_تأمین_کننده",
                "پرداخت_به_تأمین_کننده",
                "پرداخت_به_مشتری",
                "برگشت_وصول_چک",
                "برگشت_پرداخت_چک"
            )
            return transactions
                .filter { it.paymentMethod == PaymentMethod.CHEQUE && it.type in chequeEventTypes }
                .sortedWith(compareBy<FinancialTransaction> { it.timestamp }.thenBy { it.id })
        }
    }
}