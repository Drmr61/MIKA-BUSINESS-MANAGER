package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.accounting.NegativeStockFifoAllocator
import com.example.data.accounting.ExactPurchaseCostAllocator
import com.example.data.accounting.InventoryValuationCalculator
import com.example.data.accounting.ProportionalAmountCalculator
import com.example.data.local.*
import com.example.util.PersianDateHelper
import java.math.BigDecimal
import java.math.RoundingMode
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

    /**
     * Financial balances are stored as signed 64-bit integers. Never allow SQLite
     * arithmetic overflow to silently change a persisted customer/account balance.
     * All callers execute inside the enclosing Room write transaction.
     */
    private fun addLongExact(current: Long, delta: Long, label: String): Long {
        return try {
            Math.addExact(current, delta)
        } catch (_: ArithmeticException) {
            throw IllegalArgumentException("مجموع یا مانده $label از محدوده عددی مجاز خارج می‌شود؛ عملیات ثبت نشد.")
        }
    }

    private fun checkedBalanceAdd(current: Long, delta: Long, label: String): Long =
        addLongExact(current, delta, label)

    private fun sumLongExact(values: Iterable<Long>, label: String): Long {
        var total = 0L
        for (value in values) {
            total = addLongExact(total, value, label)
        }
        return total
    }

    private data class FifoAdjustmentState(
        val exactNetAdjustment: BigDecimal,
        val postedNetAdjustment: BigDecimal
    )

    private data class InventoryValuationSnapshot(
        val state: InventoryValuationCalculator.State,
        val latestEntry: InventoryValuationEntry?
    )

    private val inventoryQuantityTolerance = BigDecimal("0.00000001")

    /**
     * Imports a provable pre-weighted-cost inventory balance into the append-only
     * valuation journal. This is deliberately limited to a completely legacy
     * movement chain (no cost snapshots and no existing valuation entries).
     * Ambiguous histories are not guessed or silently valued.
     */
    private suspend fun ensureLegacyOpeningValuationEntry(product: Product) {
        val dao = database.inventoryValuationDao()
        if (dao.getLatestForProductDirect(product.id) != null) return

        val movements = stockDao.getMovementsForProductDirect(product.id).sortedBy { it.id }
        if (movements.isEmpty()) return
        require(movements.all {
            it.previousPurchaseUnitCost == null && it.newPurchaseUnitCost == null
        }) {
            "گردش انبار کالا دارای تصویر بهای جدید است اما دفتر ارزش‌گذاری ندارد؛ بازسازی خودکار مجاز نیست."
        }

        var expectedPrevious = movements.first().previousStock
        require(expectedPrevious.isFinite()) {
            "مانده آغازین گردش قدیمی کالا معتبر نیست؛ دفتر ارزش‌گذاری ایجاد نشد."
        }
        movements.forEach { movement ->
            require(
                movement.previousStock.isFinite() &&
                    movement.quantity.isFinite() &&
                    movement.newStock.isFinite() &&
                    kotlin.math.abs(movement.previousStock - expectedPrevious) <= 1e-8 &&
                    kotlin.math.abs(movement.previousStock + movement.quantity - movement.newStock) <= 1e-8
            ) {
                "زنجیره گردش قدیمی کالا پیوستگی ندارد؛ برای جلوگیری از ثبت بهای افتتاحیه اشتباه، عملیات متوقف شد."
            }
            expectedPrevious = movement.newStock
        }
        require(kotlin.math.abs(expectedPrevious - product.currentStock) <= 1e-8) {
            "آخرین گردش قدیمی با موجودی فعلی کالا تطبیق ندارد؛ بازسازی دفتر ارزش‌گذاری متوقف شد."
        }

        val quantity = BigDecimal.valueOf(product.currentStock)
        val isPositiveStock = quantity.signum() > 0
        val value = if (isPositiveStock) {
            quantity.multiply(BigDecimal.valueOf(product.purchasePrice))
        } else BigDecimal.ZERO
        dao.insert(
            InventoryValuationEntry(
                idempotencyKey = "LEGACY_OPENING_PRODUCT_${product.id}",
                productId = product.id,
                entryType = "OPENING",
                quantityDelta = InventoryValuationCalculator.canonical(quantity),
                valueDelta = InventoryValuationCalculator.canonical(value),
                costOfGoodsSoldDelta = "0",
                otherExpenseDelta = "0",
                resultingQuantity = InventoryValuationCalculator.canonical(quantity),
                resultingValue = InventoryValuationCalculator.canonical(value),
                createdAt = movements.first().timestamp,
                documentDateShamsi = movements.first().dateShamsi,
                valuationStatus = if (isPositiveStock) "ESTIMATED" else "NEEDS_REVIEW",
                calculationPolicyVersion = 1
            )
        )
    }

    /**
     * Reads the append-only valuation projection and verifies that it still agrees
     * with the physical Product balance before any new stock event is posted.
     * Room 19 migration creates an estimated opening row for every non-zero balance.
     */
    private suspend fun getInventoryValuationSnapshot(
        productId: Long,
        expectedPhysicalStock: Double
    ): InventoryValuationSnapshot {
        require(expectedPhysicalStock.isFinite()) {
            "موجودی فیزیکی کالا برای تطبیق دفتر ارزش‌گذاری معتبر نیست."
        }
        val latest = database.inventoryValuationDao().getLatestForProductDirect(productId)
        val state = InventoryValuationCalculator.State(
            quantity = latest?.resultingQuantity?.toBigDecimal() ?: BigDecimal.ZERO,
            value = latest?.resultingValue?.toBigDecimal() ?: BigDecimal.ZERO
        )
        require(state.value.signum() >= 0 && (
            state.quantity.signum() >= 0 || state.value.signum() == 0
        )) {
            "ارزش دفتری موجودی منفی است یا برای موجودی فیزیکی منفی دارایی ثبت شده؛ رویداد جدید متوقف شد."
        }
        val expected = BigDecimal.valueOf(expectedPhysicalStock)
        require(state.quantity.subtract(expected).abs() <= inventoryQuantityTolerance) {
            "مانده مقداری دفتر ارزش‌گذاری با موجودی فیزیکی کالا تطبیق ندارد؛ ابتدا مغایرت انبار را بررسی کنید."
        }
        return InventoryValuationSnapshot(state, latest)
    }

    /**
     * Appends one immutable journal event in the same Room transaction as its
     * source stock movement. Duplicate idempotency keys are accepted only when the
     * complete payload is byte-for-byte equivalent.
     */
    private suspend fun appendInventoryValuationEntry(
        idempotencyKey: String,
        productId: Long,
        entryType: String,
        posting: InventoryValuationCalculator.Posting,
        valuationStatus: String,
        createdAt: Long,
        documentDateShamsi: String,
        movement: StockMovement? = null,
        sourceInvoiceId: Long? = null,
        sourceInvoiceItemId: Long? = null,
        sourceAllocationId: Long? = null,
        reversesEntryId: Long? = null
    ): InventoryValuationEntry {
        require(idempotencyKey.isNotBlank()) { "کلید یکتای دفتر ارزش‌گذاری نمی‌تواند خالی باشد." }
        require(entryType.isNotBlank()) { "نوع رویداد دفتر ارزش‌گذاری مشخص نشده است." }
        require(valuationStatus in setOf("VERIFIED", "ESTIMATED", "NEEDS_REVIEW")) {
            "وضعیت اطمینان رویداد ارزش‌گذاری معتبر نیست."
        }
        require((sourceInvoiceId == null) == (sourceInvoiceItemId == null)) {
            "پیوند فاکتور و ردیف مبدأ دفتر ارزش‌گذاری باید هم‌زمان ثبت شود."
        }
        require(sourceAllocationId == null || sourceInvoiceId != null) {
            "تخصیص FIFO بدون سند مبدأ قابل ثبت نیست."
        }

        val entry = InventoryValuationEntry(
            idempotencyKey = idempotencyKey,
            productId = productId,
            stockMovementId = movement?.id,
            sourceInvoiceId = sourceInvoiceId,
            sourceInvoiceItemId = sourceInvoiceItemId,
            sourceAllocationId = sourceAllocationId,
            entryType = entryType,
            quantityDelta = InventoryValuationCalculator.canonical(posting.quantityDelta),
            valueDelta = InventoryValuationCalculator.canonical(posting.valueDelta),
            costOfGoodsSoldDelta = InventoryValuationCalculator.canonical(posting.costOfGoodsSoldDelta),
            otherExpenseDelta = InventoryValuationCalculator.canonical(posting.otherExpenseDelta),
            resultingQuantity = InventoryValuationCalculator.canonical(posting.resultingQuantity),
            resultingValue = InventoryValuationCalculator.canonical(posting.resultingValue),
            createdAt = createdAt,
            documentDateShamsi = documentDateShamsi,
            reversesEntryId = reversesEntryId,
            valuationStatus = valuationStatus,
            calculationPolicyVersion = 1
        )

        val dao = database.inventoryValuationDao()
        val existing = dao.findByIdempotencyKey(idempotencyKey)
        if (existing != null) {
            require(existing.copy(id = 0L) == entry) {
                "کلید تکراری دفتر ارزش‌گذاری با محتوای متفاوت یافت شد؛ ثبت برای جلوگیری از دوباره‌شماری متوقف شد."
            }
            return existing
        }

        val latest = dao.getLatestForProductDirect(productId)
        val previousState = InventoryValuationCalculator.State(
            quantity = latest?.resultingQuantity?.toBigDecimal() ?: BigDecimal.ZERO,
            value = latest?.resultingValue?.toBigDecimal() ?: BigDecimal.ZERO
        )
        require(previousState.value.signum() >= 0) {
            "ارزش دفتری قبلی کالا منفی است؛ رویداد جدید ثبت نشد."
        }
        require(
            previousState.value.add(posting.valueDelta).compareTo(posting.resultingValue) == 0
        ) {
            "تغییر ارزش رویداد با مانده دفتری قبلی تطبیق ندارد."
        }
        require(
            previousState.quantity.add(posting.quantityDelta)
                .subtract(posting.resultingQuantity).abs() <= inventoryQuantityTolerance
        ) {
            "تغییر مقدار رویداد با مانده مقداری دفتر تطبیق ندارد."
        }

        if (movement != null) {
            require(
                previousState.quantity.subtract(BigDecimal.valueOf(movement.previousStock))
                    .abs() <= inventoryQuantityTolerance &&
                    posting.quantityDelta.subtract(BigDecimal.valueOf(movement.quantity))
                        .abs() <= inventoryQuantityTolerance &&
                    posting.resultingQuantity.subtract(BigDecimal.valueOf(movement.newStock))
                        .abs() <= inventoryQuantityTolerance
            ) {
                "گردش انبار و رویداد دفتر ارزش‌گذاری با یکدیگر همخوانی ندارند."
            }
        } else if (entryType == "INVOICE_EFFECT_REVERSAL") {
            val originalId = reversesEntryId
                ?: throw IllegalArgumentException("رویداد معکوس دفتر باید به رویداد اصلی متصل باشد.")
            val original = dao.getByIdDirect(originalId)
                ?: throw IllegalStateException("رویداد اصلی دفتر ارزش‌گذاری برای اصلاح یافت نشد.")
            require(
                original.productId == productId &&
                    original.sourceInvoiceId == sourceInvoiceId &&
                    original.sourceInvoiceItemId == sourceInvoiceItemId &&
                    original.entryType != "INVOICE_EFFECT_REVERSAL"
            ) {
                "پیوند رویداد معکوس با رویداد اصلی دفتر ارزش‌گذاری معتبر نیست."
            }
            require(
                posting.quantityDelta.compareTo(original.quantityDelta.toBigDecimal().negate()) == 0 &&
                    posting.valueDelta.compareTo(original.valueDelta.toBigDecimal().negate()) == 0 &&
                    posting.costOfGoodsSoldDelta.compareTo(original.costOfGoodsSoldDelta.toBigDecimal().negate()) == 0 &&
                    posting.otherExpenseDelta.compareTo(original.otherExpenseDelta.toBigDecimal().negate()) == 0 &&
                    posting.resultingQuantity.compareTo(original.resultingQuantity.toBigDecimal().subtract(original.quantityDelta.toBigDecimal())) == 0 &&
                    posting.resultingValue.compareTo(original.resultingValue.toBigDecimal().subtract(original.valueDelta.toBigDecimal())) == 0
            ) {
                "مقادیر رویداد معکوس دقیقاً با رویداد اصلی دفتر ارزش‌گذاری تطبیق ندارد."
            }
        } else {
            require(
                posting.quantityDelta.signum() == 0 &&
                    posting.resultingQuantity.subtract(previousState.quantity)
                        .abs() <= inventoryQuantityTolerance
            ) {
                "رویداد اصلاحی بدون گردش انبار نمی‌تواند موجودی فیزیکی را تغییر دهد."
            }
        }

        val insertedId = dao.insert(entry)
        return entry.copy(id = insertedId)
    }

    /**
     * Rebuilds the exact outstanding adjustment and its posted integer ledger total
     * from the append-only layer entries. Fails closed on broken reversal links or
     * quantities instead of silently compensating corrupt history.
     */
    private fun calculateFifoAdjustmentState(
        entries: List<NegativeStockCostAllocationEntity>
    ): FifoAdjustmentState {
        require(entries.all { it.entryType == "ALLOCATION" || it.entryType == "REVERSAL" }) {
            "نوع رکورد ناشناخته در دفتر تعدیلات FIFO وجود دارد."
        }
        require(entries.all {
            it.allocatedQuantity.toBigDecimal().signum() > 0 &&
                it.provisionalUnitCost >= 0L && it.actualUnitCost >= 0L &&
                (it.entryType != "ALLOCATION" ||
                    (it.reversesAllocationId == null &&
                        it.sourceReturnInvoiceId == null &&
                        it.sourceReturnInvoiceItemId == null)) &&
                (it.entryType != "REVERSAL" ||
                    (it.reversesAllocationId != null &&
                        it.sourceReturnInvoiceId != null &&
                        it.sourceReturnInvoiceItemId != null))
        }) {
            "مقدار، بهای یا پیوند یک رکورد در دفتر تعدیلات FIFO معتبر نیست."
        }
        if (entries.isNotEmpty()) {
            val first = entries.first()
            require(entries.all {
                it.shortageLayerId == first.shortageLayerId &&
                    it.productId == first.productId &&
                    it.sourceInvoiceId == first.sourceInvoiceId &&
                    it.sourceInvoiceItemId == first.sourceInvoiceItemId
            }) {
                "رکوردهای دفتر تعدیلات یک ردیف فروش به لایه یا سندهای متفاوت متصل هستند."
            }
        }

        val allocations = entries.filter { it.entryType == "ALLOCATION" }
        val allocationById = allocations.associateBy { it.id }
        require(allocationById.size == allocations.size) {
            "شناسه تخصیص در دفتر FIFO تکراری است."
        }
        val reversals = entries.filter { it.entryType == "REVERSAL" }
        reversals.forEach { reversal ->
            val allocationId = reversal.reversesAllocationId
                ?: throw IllegalStateException("رکورد معکوس‌سازی فاقد پیوند تخصیص اولیه است.")
            val original = allocationById[allocationId]
                ?: throw IllegalStateException("رکورد معکوس‌سازی به تخصیص اولیه موجود متصل نیست.")
            require(
                reversal.shortageLayerId == original.shortageLayerId &&
                    reversal.productId == original.productId &&
                    reversal.sourceInvoiceId == original.sourceInvoiceId &&
                    reversal.sourceInvoiceItemId == original.sourceInvoiceItemId &&
                    reversal.purchaseInvoiceId == original.purchaseInvoiceId &&
                    reversal.purchaseInvoiceItemId == original.purchaseInvoiceItemId &&
                    reversal.provisionalUnitCost == original.provisionalUnitCost &&
                    reversal.actualUnitCost == original.actualUnitCost
            ) {
                "رکورد معکوس‌سازی با تخصیص اولیه خود همخوانی ندارد."
            }
        }

        var exactNetAdjustment = BigDecimal.ZERO
        allocations.forEach { allocation ->
            val allocatedQuantity = allocation.allocatedQuantity.toBigDecimal()
            val reversedQuantity = reversals.asSequence()
                .filter { it.reversesAllocationId == allocation.id }
                .fold(BigDecimal.ZERO) { total, reversal ->
                    total.add(reversal.allocatedQuantity.toBigDecimal())
                }
            require(reversedQuantity <= allocatedQuantity) {
                "مقدار معکوس‌سازی از مقدار تخصیص اولیه بیشتر است."
            }
            val outstandingQuantity = allocatedQuantity.subtract(reversedQuantity)
            val unitDifference = BigDecimal.valueOf(allocation.actualUnitCost)
                .subtract(BigDecimal.valueOf(allocation.provisionalUnitCost))
            exactNetAdjustment = exactNetAdjustment.add(unitDifference.multiply(outstandingQuantity))
        }
        val postedNetAdjustment = entries.fold(BigDecimal.ZERO) { total, entry ->
            total.add(BigDecimal.valueOf(entry.adjustmentAmount))
        }
        return FifoAdjustmentState(exactNetAdjustment, postedNetAdjustment)
    }

    private suspend fun adjustCustomerBalanceChecked(customerId: Long, delta: Long) {
        if (delta == 0L) return
        val customer = customerDao.getCustomerByIdDirect(customerId)
            ?: throw IllegalArgumentException("طرف حساب مرتبط با اثر مالی یافت نشد.")
        val updatedBalance = checkedBalanceAdd(customer.currentBalance, delta, "طرف‌حساب")
        customerDao.updateCustomer(customer.copy(currentBalance = updatedBalance))
    }

    private suspend fun adjustAccountBalanceChecked(accountId: Long, delta: Long) {
        if (delta == 0L) return
        val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
            ?: throw IllegalArgumentException("حساب مرتبط با اثر مالی یافت نشد.")
        val updatedBalance = checkedBalanceAdd(account.currentBalance, delta, "حساب بانکی")
        accountAndSettingsDao.updateAccount(account.copy(currentBalance = updatedBalance))
    }

    // --- Flows for UI ---
    val allCustomers: Flow<List<Customer>> = customerDao.getAllCustomers()
    val allProducts: Flow<List<Product>> = productDao.getAllProducts()
    val lowStockProducts: Flow<List<Product>> = productDao.getLowStockProducts()
    val allInvoices: Flow<List<Invoice>> = invoiceDao.getAllInvoices()
    val allInvoiceItems: Flow<List<InvoiceItem>> = invoiceDao.getAllInvoiceItems()
    val recentInvoices: Flow<List<Invoice>> = invoiceDao.getRecentInvoices(10)
    val unpaidInvoices: Flow<List<Invoice>> = invoiceDao.getUnpaidInvoices()
    val allTransactions: Flow<List<FinancialTransaction>> = transactionDao.getAllTransactions()
    val recentTransactions: Flow<List<FinancialTransaction>> = transactionDao.getRecentTransactions(10)
    val allAccounts: Flow<List<BankAccount>> = accountAndSettingsDao.getAllAccounts()
    val activeAccounts: Flow<List<BankAccount>> = accountAndSettingsDao.getActiveAccounts()
    val allPayments: Flow<List<InvoicePayment>> = invoiceDao.getAllInvoicePayments()
    val businessSettings: Flow<BusinessSettings?> = accountAndSettingsDao.getSettings()
    val allStockMovements: Flow<List<StockMovement>> = stockDao.getAllMovements()
    val allNegativeStockCostAllocations: Flow<List<NegativeStockCostAllocationEntity>> =
        database.negativeStockCostDao().observeAllCostAllocations()
    val allOpenNegativeStockShortageLayers: Flow<List<NegativeStockShortageLayerEntity>> =
        database.negativeStockCostDao().observeOpenShortageLayers()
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
        require(customer.type in setOf("مشتری", "تأمین‌کننده", "هر دو")) {
            "نوع طرف حساب معتبر نیست."
        }
        val isNew = customer.id == 0L
        val savedId = if (isNew) {
            val insertedId = customerDao.insertCustomer(customer)
            // Long.MIN_VALUE has no positive Long representation; retain that
            // legacy extreme balance without fabricating an overflowing event.
            if (customer.currentBalance != 0L && customer.currentBalance != Long.MIN_VALUE) {
                val openingAmount = kotlin.math.abs(customer.currentBalance)
                val balanceLabel = if (customer.currentBalance > 0L) "بدهکار به ما" else "بستانکار از ما"
                transactionDao.insertTransaction(
                    FinancialTransaction(
                        type = "مانده_افتتاحیه_طرف_حساب",
                        amount = openingAmount,
                        customerId = insertedId,
                        customerName = customer.name,
                        category = "مانده افتتاحیه طرف حساب",
                        paymentMethod = "افتتاحیه",
                        description = "ثبت مانده افتتاحیه طرف حساب به مبلغ $openingAmount؛ وضعیت: $balanceLabel. این رویداد سود و زیان را تغییر نمی‌دهد.",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = PersianDateHelper.getTodayPersianString()
                    )
                )
            }
            insertedId
        } else {
            val current = customerDao.getCustomerByIdDirect(customer.id)
                ?: throw IllegalArgumentException("طرف حساب موردنظر یافت نشد.")
            if (current.type != customer.type) {
                val hasInvoices = invoiceDao.getAllInvoicesDirect().any { it.customerId == current.id }
                val hasTransactions = transactionDao.getAllTransactionsDirect().any { it.customerId == current.id }
                val hasCheques = chequeDao.getAllChequesDirect().any { it.customerId == current.id }
                require(
                    current.currentBalance == 0L &&
                        !hasInvoices &&
                        !hasTransactions &&
                        !hasCheques
                ) {
                    "نوع طرف حساب پس از ثبت مانده، فاکتور، تراکنش یا چک قابل تغییر نیست؛ برای حفظ سوابق، نوع فعلی را نگه دارید."
                }
            }
            // The running balance is ledger-managed; ignore stale balance data
            // submitted by an already-open customer edit form.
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
        val hasLinkedNotes = noteDao.getAllNotesDirect().any { it.customerId == current.id }
        require(!hasInvoices && !hasTransactions && !hasCheques && !hasLinkedNotes) {
            "این طرف حساب سابقه فاکتور، تراکنش، چک یا یادداشت پیوندخورده دارد؛ برای حفظ سوابق، حذف آن مجاز نیست."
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
        require(product.purchasePrice >= 0L) { "قیمت خرید کالا نمی‌تواند منفی باشد." }
        require(product.salePrice >= 0L) { "قیمت فروش کالا نمی‌تواند منفی باشد." }
        require(product.minStockAlert.isFinite() && product.minStockAlert >= 0.0) {
            "حداقل موجودی هشدار باید عددی معتبر و صفر یا بیشتر باشد."
        }
        val isNew = product.id == 0L
        if (isNew && !product.isService) {
            require(product.currentStock >= 0.0) {
                "موجودی اولیه کالا نمی‌تواند منفی باشد؛ موجودی منفی فقط از طریق فاکتور فروش ثبت می‌شود."
            }
        }
        val savedId = if (isNew) {
            val initialStock = if (product.isService) 0.0 else product.currentStock
            val normalizedProduct = product.copy(currentStock = initialStock)
            val id = productDao.insertProduct(normalizedProduct)
            if (initialStock != 0.0) {
                val movementType = if (initialStock > 0.0) "ورود_دستی" else "خروج_دستی"
                val movementTimestamp = System.currentTimeMillis()
                val movementDate = PersianDateHelper.getTodayPersianString()
                val openingMovement = StockMovement(
                    productId = id,
                    productName = normalizedProduct.name,
                    type = movementType,
                    quantity = initialStock,
                    previousStock = 0.0,
                    newStock = initialStock,
                    unitPrice = normalizedProduct.purchasePrice,
                    previousPurchaseUnitCost = normalizedProduct.purchasePrice,
                    newPurchaseUnitCost = normalizedProduct.purchasePrice,
                    reason = "ثبت موجودی اولیه هنگام تعریف کالا",
                    timestamp = movementTimestamp,
                    dateShamsi = movementDate
                )
                val movementId = stockDao.insertMovement(openingMovement)
                val initialValue = BigDecimal.valueOf(initialStock)
                    .multiply(BigDecimal.valueOf(normalizedProduct.purchasePrice))
                val posting = InventoryValuationCalculator.Posting(
                    quantityDelta = BigDecimal.valueOf(initialStock),
                    valueDelta = initialValue,
                    costOfGoodsSoldDelta = BigDecimal.ZERO,
                    otherExpenseDelta = BigDecimal.ZERO,
                    resultingQuantity = BigDecimal.valueOf(initialStock),
                    resultingValue = initialValue
                )
                appendInventoryValuationEntry(
                    idempotencyKey = "stock-movement:$movementId",
                    productId = id,
                    entryType = "OPENING",
                    posting = posting,
                    valuationStatus = "ESTIMATED",
                    createdAt = movementTimestamp,
                    documentDateShamsi = movementDate,
                    movement = openingMovement.copy(id = movementId)
                )
            }
            id
        } else {
            val current = productDao.getProductByIdDirect(product.id)
                ?: throw IllegalArgumentException("کالای موردنظر یافت نشد.")
            if (current.isService != product.isService) {
                require(current.currentStock == 0.0) {
                    "برای تغییر نوع کالا/خدمت، ابتدا موجودی انبار باید صفر باشد."
                }
                val hasInvoiceHistory = invoiceDao.getAllInvoiceItemsDirect().any { it.productId == current.id }
                val hasStockHistory = stockDao.getAllMovementsDirect().any { it.productId == current.id }
                require(!hasInvoiceHistory && !hasStockHistory) {
                    "نوع کالا/خدمت پس از ثبت سابقه فاکتور یا گردش انبار قابل تغییر نیست؛ برای حفظ تفسیر تاریخی اسناد، نوع فعلی را نگه دارید."
                }
            }
            val productMovements = stockDao.getMovementsForProductDirect(current.id)
            val weightedCostInitialized = productMovements.any {
                it.previousPurchaseUnitCost != null || it.newPurchaseUnitCost != null
            }
            // Legacy products may need one opening-cost correction before the first
            // movement recorded under the new weighted-average model. After that,
            // the purchase cost is controlled only by invoice/stock workflows.
            require(!weightedCostInitialized || product.purchasePrice == current.purchasePrice) {
                "میانگین موزون بهای خرید پس از شروع گردش‌های جدید فقط از طریق فاکتور خرید و گردش انبار به‌روزرسانی می‌شود."
            }
            // Stock is changed only through stock-adjustment or invoice workflows.
            // Ignore stale/edited stock values submitted by the product information form.
            val effectivePurchasePrice =
                if (weightedCostInitialized) current.purchasePrice else product.purchasePrice
            // A Room 17->18 migration seeds this row for real installations. Tests,
            // restored legacy stores, and databases created before that cutover may
            // still contain only pre-snapshot movements. Reconstruct only when the
            // complete legacy movement chain proves the current physical balance.
            if (!weightedCostInitialized && !current.isService) {
                ensureLegacyOpeningValuationEntry(current)
            }
            productDao.updateProduct(
                product.copy(
                    currentStock = current.currentStock,
                    purchasePrice = effectivePurchasePrice
                )
            )
            // A one-time legacy opening-cost correction changes the valuation basis
            // without changing physical quantity. Preserve that change in stock history
            // so the first modern cost movement cannot make the correction invisible.
            if (!current.isService &&
                !product.isService &&
                !weightedCostInitialized &&
                product.purchasePrice != current.purchasePrice &&
                (current.currentStock != 0.0 || productMovements.isNotEmpty())
            ) {
                val correctionTimestamp = System.currentTimeMillis()
                val correctionDate = PersianDateHelper.getTodayPersianString()
                val correctionMovement = StockMovement(
                    productId = current.id,
                    productName = product.name,
                    type = "اصلاح_بهای_افتتاحیه",
                    quantity = 0.0,
                    previousStock = current.currentStock,
                    newStock = current.currentStock,
                    unitPrice = effectivePurchasePrice,
                    previousPurchaseUnitCost = current.purchasePrice,
                    newPurchaseUnitCost = effectivePurchasePrice,
                    reason = "اصلاح بهای مبنای موجودی افتتاحیه هنگام ویرایش کالا",
                    timestamp = correctionTimestamp,
                    dateShamsi = correctionDate
                )
                val movementId = stockDao.insertMovement(correctionMovement)
                val snapshot = getInventoryValuationSnapshot(current.id, current.currentStock)
                val valueDelta = if (current.currentStock > 0.0) {
                    BigDecimal.valueOf(current.currentStock).multiply(
                        BigDecimal.valueOf(effectivePurchasePrice - current.purchasePrice)
                    )
                } else BigDecimal.ZERO
                val resultingValue = snapshot.state.value.add(valueDelta)
                require(resultingValue.signum() >= 0) {
                    "اصلاح بهای افتتاحیه ارزش دفتری موجودی را منفی می‌کند؛ عملیات متوقف شد."
                }
                val posting = InventoryValuationCalculator.Posting(
                    quantityDelta = BigDecimal.ZERO,
                    valueDelta = valueDelta,
                    costOfGoodsSoldDelta = BigDecimal.ZERO,
                    otherExpenseDelta = BigDecimal.ZERO,
                    resultingQuantity = snapshot.state.quantity,
                    resultingValue = resultingValue
                )
                appendInventoryValuationEntry(
                    idempotencyKey = "stock-movement:$movementId",
                    productId = current.id,
                    entryType = "OPENING_COST_ADJUSTMENT",
                    posting = posting,
                    valuationStatus = if (current.currentStock < 0.0) "NEEDS_REVIEW"
                        else snapshot.latestEntry?.valuationStatus ?: "ESTIMATED",
                    createdAt = correctionTimestamp,
                    documentDateShamsi = correctionDate,
                    movement = correctionMovement.copy(id = movementId)
                )
            }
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
        require(account.type in setOf("بانک", "صندوق", "کارتخوان")) {
            "نوع حساب بانکی معتبر نیست."
        }
        val isNew = account.id == 0L
        val savedId = if (isNew) {
            val insertedId = accountAndSettingsDao.insertAccount(account)
            // Preserve Long.MIN_VALUE for legacy numeric-boundary compatibility;
            // it cannot be represented as a positive Long event amount.
            if (account.currentBalance != 0L && account.currentBalance != Long.MIN_VALUE) {
                val openingAmount = kotlin.math.abs(account.currentBalance)
                val balanceLabel = if (account.currentBalance > 0L) "مثبت" else "منفی"
                transactionDao.insertTransaction(
                    FinancialTransaction(
                        type = "مانده_افتتاحیه_حساب",
                        amount = openingAmount,
                        bankAccountId = insertedId,
                        bankAccountName = account.title,
                        category = "مانده افتتاحیه حساب",
                        paymentMethod = if (account.type == "صندوق") "نقدی" else "حواله_بانکی",
                        description = "ثبت مانده افتتاحیه $balanceLabel برای حساب ${account.title}. این رویداد درآمد یا هزینه عملیاتی نیست.",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = PersianDateHelper.getTodayPersianString()
                    )
                )
            }
            insertedId
        } else {
            val current = accountAndSettingsDao.getAccountByIdDirect(account.id)
                ?: throw IllegalArgumentException("حساب بانکی موردنظر یافت نشد.")
            if (current.type != account.type) {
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
                    current.currentBalance == 0L &&
                        !hasTransactionHistory &&
                        !hasInvoicePaymentHistory &&
                        !hasInvoiceHistory &&
                        !hasChequeHistory &&
                        !hasChequeBookHistory
                ) {
                    "نوع حساب پس از ثبت مانده، تراکنش، فاکتور یا چک قابل تغییر نیست؛ برای حفظ سوابق، نوع فعلی را نگه دارید."
                }
            }
            // The running balance is transaction-managed; preserve the latest
            // value read inside this transaction instead of stale form state.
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

    // Backward-compatible general settings entry point. Authentication fields
    // are intentionally ignored here and can only be changed through
    // updateSecuritySettings after the dedicated password-verification flow.
    suspend fun updateSettings(settings: BusinessSettings) =
        updateBusinessProfileSettings(settings)

    suspend fun updateSecuritySettings(
        isPinLockEnabled: Boolean? = null,
        isBiometricEnabled: Boolean? = null,
        isSecuritySetupCompleted: Boolean? = null,
        passwordHash: String? = null,
        pinCode: String? = null
    ) = database.withTransaction {
        // Read the latest row so a concurrent business-profile save cannot be
        // overwritten by an older in-memory settings snapshot.
        val current = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
        val updated = current.copy(
            isPinLockEnabled = isPinLockEnabled ?: current.isPinLockEnabled,
            isBiometricEnabled = isBiometricEnabled ?: current.isBiometricEnabled,
            isSecuritySetupCompleted = isSecuritySetupCompleted ?: current.isSecuritySetupCompleted,
            passwordHash = passwordHash ?: current.passwordHash,
            pinCode = pinCode ?: current.pinCode
        )
        accountAndSettingsDao.insertOrUpdateSettings(updated)
        insertAuditInCurrentTransaction(
            action = "تغییر تنظیمات امنیتی",
            entityType = "امنیت برنامه",
            entityId = updated.id.toLong(),
            description = "تنظیمات امنیتی برنامه به‌روزرسانی شد"
        )
    }

    suspend fun updateBusinessProfileSettings(settings: BusinessSettings) = database.withTransaction {
        // Only ordinary business preferences are editable through the general Save button.
        // Lock state, biometric state, password hashes and legacy PIN data always come
        // from the latest persisted row and must use their dedicated authenticated paths.
        val current = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
        val updated = current.copy(
            businessName = settings.businessName,
            ownerName = settings.ownerName,
            phoneNumber = settings.phoneNumber,
            mobileNumber = settings.mobileNumber,
            address = settings.address,
            nationalId = settings.nationalId,
            taxPercent = settings.taxPercent,
            currency = settings.currency,
            preventNegativeStock = settings.preventNegativeStock,
            lockTimeoutMinutes = settings.lockTimeoutMinutes,
            invoiceFooterNote = settings.invoiceFooterNote
        )
        accountAndSettingsDao.insertOrUpdateSettings(updated)
        insertAuditInCurrentTransaction(
            action = "ویرایش تنظیمات",
            entityType = "تنظیمات",
            entityId = updated.id.toLong(),
            description = "تنظیمات عمومی کسب‌وکار تغییر کرد"
        )
    }

    /**
     * Applies business-profile settings imported from a backup without creating a new
     * audit event. The backup's own audit log is restored separately with its original
     * IDs; writing a synthetic settings event here would collide with that history.
     * Local security credentials and lock preferences always remain device-local.
     */
    internal suspend fun restoreBusinessProfileSettings(settings: BusinessSettings) = database.withTransaction {
        val current = accountAndSettingsDao.getSettingsDirect() ?: BusinessSettings()
        val restored = current.copy(
            businessName = settings.businessName,
            ownerName = settings.ownerName,
            phoneNumber = settings.phoneNumber,
            mobileNumber = settings.mobileNumber,
            address = settings.address,
            nationalId = settings.nationalId,
            taxPercent = settings.taxPercent,
            currency = settings.currency,
            preventNegativeStock = settings.preventNegativeStock,
            invoiceFooterNote = settings.invoiceFooterNote
        )
        accountAndSettingsDao.insertOrUpdateSettings(restored)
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
        // A newly created invoice with no entered date defaults to today. When
        // editing a legacy invoice with a blank date, preserve its stored date if
        // available; do not silently rewrite an existing historical date.
        val invoiceDateInput = invoice.dateShamsi.takeIf { it.isNotBlank() }
            ?: if (invoice.id > 0L) {
                invoiceDao.getInvoiceByIdDirect(invoice.id)?.dateShamsi
                    ?.takeIf { it.isNotBlank() }
                    ?: PersianDateHelper.getTodayPersianString()
            } else {
                PersianDateHelper.getTodayPersianString()
            }
        val normalizedInvoice = invoice.copy(
            dateShamsi = normalizeAndValidateChequeDate(invoiceDateInput),
            dueDateShamsi = invoice.dueDateShamsi.takeIf { it.isNotBlank() }
                ?.let(::normalizeAndValidateChequeDate).orEmpty()
        )
        validateInvoiceHeaderAmounts(normalizedInvoice)
        validateInvoiceLineTotals(normalizedInvoice, items)

        // Auto-generated identities are only valid as zero on new rows. Positive IDs
        // are retained only when they belong to the invoice currently being edited.
        require(items.all { it.id >= 0L }) { "شناسه ردیف کالا معتبر نیست." }
        require(payments.all { it.id >= 0L }) { "شناسه ردیف پرداخت معتبر نیست." }
        val positiveItemIds = items.filter { it.id > 0L }.map { it.id }
        require(positiveItemIds.distinct().size == positiveItemIds.size) {
            "شناسه یک ردیف کالا در فاکتور تکرار شده است."
        }
        val positivePaymentIds = payments.filter { it.id > 0L }.map { it.id }
        require(positivePaymentIds.distinct().size == positivePaymentIds.size) {
            "شناسه یک ردیف پرداخت در فاکتور تکرار شده است."
        }
        val linkedChequeIds = payments.mapNotNull { it.chequeId }
        require(linkedChequeIds.all { it > 0L } && linkedChequeIds.distinct().size == linkedChequeIds.size) {
            "هر چک فقط یک بار و با شناسه معتبر می‌تواند در پرداخت‌های یک فاکتور استفاده شود."
        }
        payments.forEach { payment ->
            when (payment.method) {
                PaymentMethod.RECEIVED_CHEQUE -> require(payment.chequeId != null) {
                    "برای پرداخت با چک دریافتی باید شناسه چک مشخص باشد."
                }
                PaymentMethod.CHEQUE -> require(payment.id > 0L || payment.chequeId == null) {
                    "چک جدید باید از مسیر ساخت چک فاکتور ایجاد شود و شناسه چک قبلی نگیرد."
                }
                else -> require(payment.chequeId == null) {
                    "روش پرداخت انتخاب‌شده نباید شناسه چک داشته باشد."
                }
            }
        }
        require(normalizedInvoice.customerId >= 0L) { "شناسه طرف حساب معتبر نیست." }
        if (normalizedInvoice.customerId > 0L) {
            val party = customerDao.getCustomerByIdDirect(normalizedInvoice.customerId)
                ?: throw IllegalArgumentException("طرف حساب انتخاب‌شده یافت نشد.")
            when (normalizedInvoice.type) {
                "فروش", "برگشت_فروش" -> require(party.type == "مشتری" || party.type == "هر دو") {
                    "برای فاکتور فروش یا برگشت فروش باید مشتری انتخاب شود."
                }
                "خرید", "برگشت_خرید" -> require(party.type == "تأمین‌کننده" || party.type == "هر دو") {
                    "برای فاکتور خرید یا برگشت خرید باید تأمین‌کننده انتخاب شود."
                }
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
            val allItems = invoiceDao.getAllCurrentInvoiceItemsDirect()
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
            val priorReturnRows = allItems.filter { it.invoiceId in priorReturnIds }
            require(priorReturnRows.all { it.sourceInvoiceItemId != null }) {
                "سوابق برگشت قبلی شامل ردیفی بدون اتصال به ردیف فاکتور اصلی است؛ ابتدا سوابق تطبیق داده شوند."
            }
            val priorReturnRowsBySourceItem = priorReturnRows.groupBy { it.sourceInvoiceItemId!! }
            val priorReturnsBySourceItem = priorReturnRowsBySourceItem.mapValues { (_, rows) ->
                rows.fold(BigDecimal.ZERO) { total, row ->
                    total.add(BigDecimal.valueOf(row.quantity))
                }
            }
            // Validate every previously returned source line, not only the line
            // selected in this document. Old split returns with independent
            // rounding must not silently distort later returns of other lines.
            priorReturnRowsBySourceItem.forEach { (priorSourceItemId, rows) ->
                val priorSourceItem = sourceItems[priorSourceItemId]
                    ?: throw IllegalArgumentException("یکی از ردیف‌های برگشت قبلی به فاکتور اصلی تعلق ندارد.")
                require(rows.all {
                    it.productId == priorSourceItem.productId &&
                        it.unitPrice == priorSourceItem.unitPrice &&
                        it.discount >= 0L && it.totalPrice >= 0L &&
                        it.quantity.isFinite() && it.quantity > 0.0
                }) {
                    "یکی از ردیف‌های برگشت قبلی با کالا، قیمت یا مقدار فاکتور اصلی مطابقت ندارد."
                }
                val priorQuantity = priorReturnsBySourceItem[priorSourceItemId] ?: BigDecimal.ZERO
                val sourceQuantity = BigDecimal.valueOf(priorSourceItem.quantity)
                require(priorQuantity <= sourceQuantity) {
                    "سوابق برگشت قبلی از مقدار ردیف فاکتور اصلی بیشتر است."
                }
                val expectedPriorDiscount = if (priorQuantity.signum() > 0) {
                    ProportionalAmountCalculator.prorateAmount(
                        priorSourceItem.discount, priorQuantity, sourceQuantity
                    )
                } else 0L
                require(sumLongExact(rows.map { it.discount }, "تخفیف ردیف‌های برگشت قبلی") == expectedPriorDiscount) {
                    "تخفیف سوابق برگشت قبلی با تخصیص تجمعی ردیف اصلی سازگار نیست؛ ابتدا سوابق تطبیق داده شوند."
                }
                val expectedPriorTotal =
                    ProportionalAmountCalculator.multiplyQuantityByUnitPriceDown(
                        priorQuantity, priorSourceItem.unitPrice
                    ) - expectedPriorDiscount
                require(sumLongExact(rows.map { it.totalPrice }, "مبلغ ردیف‌های برگشت قبلی") == expectedPriorTotal) {
                    "مبلغ سوابق برگشت قبلی با تخصیص تجمعی ردیف اصلی سازگار نیست؛ ابتدا سوابق تطبیق داده شوند."
                }
            }
            // Only item-linked returns participate in inventory return allocation;
            // receipt-only/supplier-credit documents must not consume item return value.
            val priorReturnInvoices = allInvoices.filter { priorInvoice ->
                priorReturnRows.any { row -> row.invoiceId == priorInvoice.id }
            }
            val priorReturnSubtotal = sumLongExact(priorReturnInvoices.map { it.subtotal }, "جمع برگشت‌های قبلی")
            val priorReturnDiscount = sumLongExact(priorReturnInvoices.map { it.discountAmount }, "تخفیف برگشت‌های قبلی")
            val priorReturnTax = sumLongExact(priorReturnInvoices.map { it.taxAmount }, "مالیات برگشت‌های قبلی")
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
                val sourceQuantity = BigDecimal.valueOf(sourceItem.quantity)
                val previousReturnedQuantity = priorReturnsBySourceItem[sourceItemId] ?: BigDecimal.ZERO
                val currentReturnedQuantity = BigDecimal.valueOf(returnedItem.quantity)
                val cumulativeReturnedQuantity = previousReturnedQuantity.add(currentReturnedQuantity)
                require(cumulativeReturnedQuantity <= sourceQuantity) {
                    "مقدار برگشتی از مقدار ردیف فاکتور اصلی بیشتر است."
                }

                val expectedLineDiscount = ProportionalAmountCalculator.proratedDelta(
                    sourceItem.discount,
                    previousReturnedQuantity,
                    cumulativeReturnedQuantity,
                    sourceQuantity
                )
                val expectedLineGross = ProportionalAmountCalculator.multiplyQuantityByUnitPriceDelta(
                    previousReturnedQuantity,
                    cumulativeReturnedQuantity,
                    sourceItem.unitPrice
                )
                val expectedLineTotal = expectedLineGross - expectedLineDiscount
                require(returnedItem.discount == expectedLineDiscount && returnedItem.totalPrice == expectedLineTotal) {
                    "تخفیف و مبلغ ردیف برگشت باید باقیمانده تجمعی ردیف فاکتور اصلی باشد."
                }
            }
            val returnSubtotal = sumLongExact(items.map { it.totalPrice }, "اقلام برگشت")
            require(normalizedInvoice.subtotal == returnSubtotal) {
                "جمع اقلام برگشت با مبلغ ردیف‌ها برابر نیست."
            }
            val cumulativeReturnSubtotal = addLongExact(
                priorReturnSubtotal, returnSubtotal, "جمع تجمعی برگشت‌ها"
            )
            require(cumulativeReturnSubtotal <= sourceInvoice.subtotal) {
                "جمع برگشت‌های کالا نمی‌تواند از جمع فاکتور اصلی بیشتر شود."
            }
            val expectedPriorInvoiceDiscount = if (sourceInvoice.subtotal > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.discountAmount,
                    BigDecimal.valueOf(priorReturnSubtotal),
                    BigDecimal.valueOf(sourceInvoice.subtotal)
                )
            } else 0L
            require(priorReturnDiscount == expectedPriorInvoiceDiscount) {
                "تخفیف برگشت‌های قبلی با تخصیص تجمعی فاکتور اصلی سازگار نیست؛ ابتدا سوابق برگشت تطبیق داده شوند."
            }
            val cumulativeInvoiceDiscount = if (sourceInvoice.subtotal > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.discountAmount,
                    BigDecimal.valueOf(cumulativeReturnSubtotal),
                    BigDecimal.valueOf(sourceInvoice.subtotal)
                )
            } else 0L
            val expectedInvoiceDiscount = cumulativeInvoiceDiscount - priorReturnDiscount
            require(normalizedInvoice.discountAmount == expectedInvoiceDiscount) {
                "تخفیف این برگشت باید باقیمانده تجمعی تخفیف فاکتور اصلی باشد."
            }
            val returnAfterDiscount = returnSubtotal - expectedInvoiceDiscount
            val priorReturnNetBeforeTax = priorReturnSubtotal - priorReturnDiscount
            val cumulativeReturnNetBeforeTax = addLongExact(
                priorReturnNetBeforeTax, returnAfterDiscount, "جمع خالص تجمعی برگشت‌ها"
            )
            val sourceNetBeforeTax = (sourceInvoice.subtotal - sourceInvoice.discountAmount).coerceAtLeast(0L)
            val expectedPriorReturnTax = if (sourceNetBeforeTax > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.taxAmount,
                    BigDecimal.valueOf(priorReturnNetBeforeTax),
                    BigDecimal.valueOf(sourceNetBeforeTax)
                )
            } else 0L
            require(priorReturnTax == expectedPriorReturnTax) {
                "مالیات برگشت‌های قبلی با تخصیص تجمعی فاکتور اصلی سازگار نیست؛ ابتدا سوابق برگشت تطبیق داده شوند."
            }
            val cumulativeReturnTax = if (sourceNetBeforeTax > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.taxAmount,
                    BigDecimal.valueOf(cumulativeReturnNetBeforeTax),
                    BigDecimal.valueOf(sourceNetBeforeTax)
                )
            } else 0L
            val expectedReturnTax = cumulativeReturnTax - priorReturnTax
            require(normalizedInvoice.taxAmount == expectedReturnTax &&
                normalizedInvoice.finalTotal == returnAfterDiscount + expectedReturnTax
            ) {
                "مالیات و مبلغ نهایی برگشت باید متناسب با فاکتور فروش اصلی باشد."
            }
            sourceItems
        } else if (normalizedInvoice.type == "برگشت_خرید" && items.isNotEmpty()) {
            // Item-bearing purchase returns must reverse exact lines from a finalized
            // supplier purchase. Empty-item purchase-return documents remain available
            // as financial supplier-credit/refund notes.
            val sourceInvoiceId = normalizedInvoice.sourceInvoiceId
                ?: throw IllegalArgumentException("برای برگشت کالای خرید، فاکتور خرید اصلی باید انتخاب شود.")
            val sourceInvoice = invoiceDao.getInvoiceByIdDirect(sourceInvoiceId)
                ?: throw IllegalArgumentException("فاکتور خرید اصلی یافت نشد.")
            require(sourceInvoice.type == "خرید" && sourceInvoice.status == "قطعی") {
                "فقط از فاکتور خرید قطعی می‌توان برگشت کالا ثبت کرد."
            }
            require(normalizedInvoice.customerId == sourceInvoice.customerId) {
                "تأمین‌کننده برگشت باید با تأمین‌کننده فاکتور خرید اصلی یکسان باشد."
            }
            if (normalizedInvoice.id > 0L) {
                val existingReturn = invoiceDao.getInvoiceByIdDirect(normalizedInvoice.id)
                    ?: throw IllegalArgumentException("فاکتور برگشت خرید برای ویرایش یافت نشد.")
                require(existingReturn.sourceInvoiceId == sourceInvoiceId) {
                    "فاکتور خرید اصلی برگشت پس از ثبت قابل تغییر نیست."
                }
            }

            val allInvoices = invoiceDao.getAllInvoicesDirect()
            val allItems = invoiceDao.getAllCurrentInvoiceItemsDirect()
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
                "برای این تأمین‌کننده برگشت خرید قدیمیِ بدون اتصال به فاکتور اصلی وجود دارد؛ ابتدا سوابق برگشت باید تطبیق داده شوند."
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
            val priorReturnRows = allItems.filter { it.invoiceId in priorReturnIds }
            require(priorReturnRows.all { it.sourceInvoiceItemId != null }) {
                "سوابق برگشت قبلی شامل ردیفی بدون اتصال به ردیف فاکتور اصلی است؛ ابتدا سوابق تطبیق داده شوند."
            }
            val priorReturnRowsBySourceItem = priorReturnRows.groupBy { it.sourceInvoiceItemId!! }
            val priorReturnsBySourceItem = priorReturnRowsBySourceItem.mapValues { (_, rows) ->
                rows.fold(BigDecimal.ZERO) { total, row ->
                    total.add(BigDecimal.valueOf(row.quantity))
                }
            }
            // Validate every previously returned source line, not only the line
            // selected in this document. Old split returns with independent
            // rounding must not silently distort later returns of other lines.
            priorReturnRowsBySourceItem.forEach { (priorSourceItemId, rows) ->
                val priorSourceItem = sourceItems[priorSourceItemId]
                    ?: throw IllegalArgumentException("یکی از ردیف‌های برگشت قبلی به فاکتور اصلی تعلق ندارد.")
                require(rows.all {
                    it.productId == priorSourceItem.productId &&
                        it.unitPrice == priorSourceItem.unitPrice &&
                        it.discount >= 0L && it.totalPrice >= 0L &&
                        it.quantity.isFinite() && it.quantity > 0.0
                }) {
                    "یکی از ردیف‌های برگشت قبلی با کالا، قیمت یا مقدار فاکتور اصلی مطابقت ندارد."
                }
                val priorQuantity = priorReturnsBySourceItem[priorSourceItemId] ?: BigDecimal.ZERO
                val sourceQuantity = BigDecimal.valueOf(priorSourceItem.quantity)
                require(priorQuantity <= sourceQuantity) {
                    "سوابق برگشت قبلی از مقدار ردیف فاکتور اصلی بیشتر است."
                }
                val expectedPriorDiscount = if (priorQuantity.signum() > 0) {
                    ProportionalAmountCalculator.prorateAmount(
                        priorSourceItem.discount, priorQuantity, sourceQuantity
                    )
                } else 0L
                require(sumLongExact(rows.map { it.discount }, "تخفیف ردیف‌های برگشت قبلی") == expectedPriorDiscount) {
                    "تخفیف سوابق برگشت قبلی با تخصیص تجمعی ردیف اصلی سازگار نیست؛ ابتدا سوابق تطبیق داده شوند."
                }
                val expectedPriorTotal =
                    ProportionalAmountCalculator.multiplyQuantityByUnitPriceDown(
                        priorQuantity, priorSourceItem.unitPrice
                    ) - expectedPriorDiscount
                require(sumLongExact(rows.map { it.totalPrice }, "مبلغ ردیف‌های برگشت قبلی") == expectedPriorTotal) {
                    "مبلغ سوابق برگشت قبلی با تخصیص تجمعی ردیف اصلی سازگار نیست؛ ابتدا سوابق تطبیق داده شوند."
                }
            }
            // Only item-linked returns participate in inventory return allocation;
            // receipt-only/supplier-credit documents must not consume item return value.
            val priorReturnInvoices = allInvoices.filter { priorInvoice ->
                priorReturnRows.any { row -> row.invoiceId == priorInvoice.id }
            }
            val priorReturnSubtotal = sumLongExact(priorReturnInvoices.map { it.subtotal }, "جمع برگشت‌های قبلی")
            val priorReturnDiscount = sumLongExact(priorReturnInvoices.map { it.discountAmount }, "تخفیف برگشت‌های قبلی")
            val priorReturnTax = sumLongExact(priorReturnInvoices.map { it.taxAmount }, "مالیات برگشت‌های قبلی")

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
                val sourceQuantity = BigDecimal.valueOf(sourceItem.quantity)
                val previousReturnedQuantity = priorReturnsBySourceItem[sourceItemId] ?: BigDecimal.ZERO
                val currentReturnedQuantity = BigDecimal.valueOf(returnedItem.quantity)
                val cumulativeReturnedQuantity = previousReturnedQuantity.add(currentReturnedQuantity)
                require(cumulativeReturnedQuantity <= sourceQuantity) {
                    "مقدار برگشتی از مقدار ردیف فاکتور اصلی بیشتر است."
                }

                val expectedLineDiscount = ProportionalAmountCalculator.proratedDelta(
                    sourceItem.discount,
                    previousReturnedQuantity,
                    cumulativeReturnedQuantity,
                    sourceQuantity
                )
                val expectedLineGross = ProportionalAmountCalculator.multiplyQuantityByUnitPriceDelta(
                    previousReturnedQuantity,
                    cumulativeReturnedQuantity,
                    sourceItem.unitPrice
                )
                val expectedLineTotal = expectedLineGross - expectedLineDiscount
                require(returnedItem.discount == expectedLineDiscount && returnedItem.totalPrice == expectedLineTotal) {
                    "تخفیف و مبلغ ردیف برگشت باید باقیمانده تجمعی ردیف فاکتور اصلی باشد."
                }
            }
            val returnSubtotal = sumLongExact(items.map { it.totalPrice }, "اقلام برگشت خرید")
            require(normalizedInvoice.subtotal == returnSubtotal) {
                "جمع اقلام برگشت خرید با مبلغ ردیف‌ها برابر نیست."
            }
            val cumulativeReturnSubtotal = addLongExact(
                priorReturnSubtotal, returnSubtotal, "جمع تجمعی برگشت‌ها"
            )
            require(cumulativeReturnSubtotal <= sourceInvoice.subtotal) {
                "جمع برگشت‌های کالا نمی‌تواند از جمع فاکتور اصلی بیشتر شود."
            }
            val expectedPriorInvoiceDiscount = if (sourceInvoice.subtotal > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.discountAmount,
                    BigDecimal.valueOf(priorReturnSubtotal),
                    BigDecimal.valueOf(sourceInvoice.subtotal)
                )
            } else 0L
            require(priorReturnDiscount == expectedPriorInvoiceDiscount) {
                "تخفیف برگشت‌های قبلی با تخصیص تجمعی فاکتور اصلی سازگار نیست؛ ابتدا سوابق برگشت تطبیق داده شوند."
            }
            val cumulativeInvoiceDiscount = if (sourceInvoice.subtotal > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.discountAmount,
                    BigDecimal.valueOf(cumulativeReturnSubtotal),
                    BigDecimal.valueOf(sourceInvoice.subtotal)
                )
            } else 0L
            val expectedInvoiceDiscount = cumulativeInvoiceDiscount - priorReturnDiscount
            require(normalizedInvoice.discountAmount == expectedInvoiceDiscount) {
                "تخفیف این برگشت باید باقیمانده تجمعی تخفیف فاکتور اصلی باشد."
            }
            val returnAfterDiscount = returnSubtotal - expectedInvoiceDiscount
            val priorReturnNetBeforeTax = priorReturnSubtotal - priorReturnDiscount
            val cumulativeReturnNetBeforeTax = addLongExact(
                priorReturnNetBeforeTax, returnAfterDiscount, "جمع خالص تجمعی برگشت‌ها"
            )
            val sourceNetBeforeTax = (sourceInvoice.subtotal - sourceInvoice.discountAmount).coerceAtLeast(0L)
            val expectedPriorReturnTax = if (sourceNetBeforeTax > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.taxAmount,
                    BigDecimal.valueOf(priorReturnNetBeforeTax),
                    BigDecimal.valueOf(sourceNetBeforeTax)
                )
            } else 0L
            require(priorReturnTax == expectedPriorReturnTax) {
                "مالیات برگشت‌های قبلی با تخصیص تجمعی فاکتور اصلی سازگار نیست؛ ابتدا سوابق برگشت تطبیق داده شوند."
            }
            val cumulativeReturnTax = if (sourceNetBeforeTax > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    sourceInvoice.taxAmount,
                    BigDecimal.valueOf(cumulativeReturnNetBeforeTax),
                    BigDecimal.valueOf(sourceNetBeforeTax)
                )
            } else 0L
            val expectedReturnTax = cumulativeReturnTax - priorReturnTax
            require(normalizedInvoice.taxAmount == expectedReturnTax &&
                normalizedInvoice.finalTotal == returnAfterDiscount + expectedReturnTax
            ) {
                "مالیات و مبلغ نهایی برگشت خرید باید متناسب با فاکتور خرید اصلی باشد."
            }
            sourceItems
        } else {
            require(normalizedInvoice.sourceInvoiceId == null && items.all { it.sourceInvoiceItemId == null }) {
                "اتصال به فاکتور اصلی فقط برای برگشت‌های دارای اقلام مجاز است."
            }
            emptyMap()
        }

        val preservedClearedChequeIds = mutableSetOf<Long>()
        val effectiveInvoiceNumber: String
        var originalItemsById: Map<Long, InvoiceItem> = emptyMap()
        var originalInvoiceWasFinalized = false
        var preserveInventoryEffectsOnEdit = false
        var preserveExistingInvoiceItemRows = false
        var archiveInvoiceItemsOnEdit = false
        var allowReceiptOnlySaleEdit = false
        val invoiceId = if (invoice.id == 0L) {
            require(items.none { it.id > 0L }) {
                "ردیف کالای یک فاکتور دیگر را نمی‌توان در فاکتور جدید استفاده کرد."
            }
            require(payments.none { it.id > 0L }) {
                "ردیف پرداخت یک فاکتور دیگر را نمی‌توان در فاکتور جدید استفاده کرد."
            }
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
            val existingItemRows = invoiceDao.getItemsForInvoiceDirect(existingInvoice.id)
            val existingPaymentRows = invoiceDao.getPaymentsForInvoiceDirect(existingInvoice.id)
            val existingItemIds = existingItemRows.map { it.id }.toSet()
            val existingPaymentIds = existingPaymentRows.map { it.id }.toSet()
            require(items.filter { it.id > 0L }.all { it.id in existingItemIds }) {
                "شناسه یکی از ردیف‌های کالا متعلق به این فاکتور نیست؛ ویرایش متوقف شد."
            }
            require(payments.filter { it.id > 0L }.all { it.id in existingPaymentIds }) {
                "شناسه یکی از پرداخت‌ها متعلق به این فاکتور نیست؛ ویرایش متوقف شد."
            }
            originalItemsById = existingItemRows.associateBy { it.id }
            require(existingInvoice.status != "قطعی" || normalizedInvoice.status == "قطعی") {
                "فاکتور قطعی به پیش‌نویس برگردانده نمی‌شود؛ برای اصلاح آن، اطلاعات فاکتور را در همان وضعیت قطعی ویرایش کنید."
            }
            originalInvoiceWasFinalized = existingInvoice.status == "قطعی"
            if (existingInvoice.type == "فروش" && existingInvoice.status == "قطعی" && items.isEmpty()) {
                require(existingInvoice.status == "قطعی") {
                    "تبدیل به سند دریافت فقط از طریق ویرایش فاکتور فروش قطعی مجاز است."
                }
                require(existingPaymentRows.isNotEmpty()) {
                    "برای تبدیل فاکتور فروش به سند دریافت، باید ردیف‌های دریافت قبلی موجود باشند."
                }
                require(payments == existingPaymentRows) {
                    "در سند دریافت بدون قلم، دریافت‌های قبلی قابل تغییر یا حذف نیستند."
                }
                allowReceiptOnlySaleEdit = true
            }
            if (existingInvoice.type == "فروش") {
                val hasFinalizedReturns = invoiceDao.getAllInvoicesDirect().any {
                    it.type == "برگشت_فروش" &&
                        it.sourceInvoiceId == existingInvoice.id &&
                        it.status == "قطعی"
                }
                require(!hasFinalizedReturns) {
                    "این فاکتور فروش دارای برگشت قطعی است؛ برای حفظ ارتباط تاریخی و محاسبات انبار و سود، ویرایش فاکتور اصلی مجاز نیست."
                }
            }
            if (existingInvoice.type == "خرید") {
                val hasFinalizedReturns = invoiceDao.getAllInvoicesDirect().any {
                    it.type == "برگشت_خرید" &&
                        it.sourceInvoiceId == existingInvoice.id &&
                        it.status == "قطعی"
                }
                require(!hasFinalizedReturns) {
                    "این فاکتور خرید دارای برگشت قطعی است؛ برای حفظ ارتباط تاریخی با تأمین‌کننده و بهای خرید، ویرایش فاکتور اصلی مجاز نیست."
                }
            }
            effectiveInvoiceNumber = existingInvoice.invoiceNumber

            if (existingInvoice.status == "قطعی") {
                preserveInventoryEffectsOnEdit = hasSameInventoryEffect(
                    originalInvoice = existingInvoice,
                    replacementInvoice = normalizedInvoice,
                    originalItemsById = originalItemsById,
                    replacementItems = items
                )
                val existingValuationHistory =
                    database.inventoryValuationDao().getForSourceInvoiceDirect(existingInvoice.id)
                // Whenever the inventory effect is unchanged, retain item IDs even
                // for legacy invoices without a valuation journal. FIFO/shortage
                // dependencies can still reference those identities.
                preserveExistingInvoiceItemRows = preserveInventoryEffectsOnEdit
                if (existingValuationHistory.isNotEmpty()) {
                    // Changed valuation-backed lines are archived, never deleted.
                    archiveInvoiceItemsOnEdit = !preserveExistingInvoiceItemRows
                }
                if (!preserveInventoryEffectsOnEdit) {
                    ensureNoLaterInventoryMovementsForInvoice(
                        invoice = existingInvoice,
                        originalItems = originalItemsById.values.toList(),
                        replacementItems = items
                    )
                }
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
                    preservedChequeIds = preservedClearedChequeIds,
                    preserveInventoryEffects = preserveInventoryEffectsOnEdit,
                    archiveInvoiceItems = archiveInvoiceItemsOnEdit
                )
            } else {
                invoiceDao.deleteItemsForInvoice(existingInvoice.id)
                invoiceDao.deletePaymentsForInvoice(existingInvoice.id)
            }

            // Negative stock is allowed by business rule. The invoice UI warns the user,
            // and the inventory adjustment below records the resulting negative balance.

            // Keep original ID and invoiceNumber intact
            invoiceDao.updateInvoice(normalizedInvoice.copy(id = existingInvoice.id, invoiceNumber = effectiveInvoiceNumber))
            existingInvoice.id
        }

        val finalInvoice = normalizedInvoice.copy(id = invoiceId, invoiceNumber = effectiveInvoiceNumber)
        val purchaseUnitCosts = if (normalizedInvoice.type == "خرید") {
            calculatePurchaseUnitCosts(normalizedInvoice, items)
        } else emptyList()
        val exactPurchaseCosts = if (normalizedInvoice.type == "خرید") {
            calculateExactPurchaseCostAllocations(normalizedInvoice, items)
        } else emptyList()
        // Legacy purchase rows may predate immutable unit-cost snapshots. For a
        // linked supplier return, reconstruct only those missing snapshots from
        // the original purchase header/lines (including allocated invoice discount).
        val missingSourcePurchaseCosts = if (
            normalizedInvoice.type == "برگشت_خرید" && items.isNotEmpty()
        ) {
            val sourceId = requireNotNull(normalizedInvoice.sourceInvoiceId)
            val sourceInvoice = requireNotNull(invoiceDao.getInvoiceByIdDirect(sourceId))
            val sourceLines = invoiceDao.getItemsForInvoiceDirect(sourceId)
            val calculatedCosts = calculatePurchaseUnitCosts(sourceInvoice, sourceLines)
            sourceLines.mapIndexedNotNull { sourceIndex, sourceLine ->
                if (sourceLine.purchaseUnitCost == null) {
                    sourceLine.id to calculatedCosts[sourceIndex]
                } else null
            }.toMap()
        } else emptyMap()
        val mappedItems = items.mapIndexed { index, item ->
            val previousItem = item.id.takeIf { it > 0L }?.let(originalItemsById::get)
            val product = productDao.getProductByIdDirect(item.productId)
            val sourceItem = if (normalizedInvoice.type in listOf("برگشت_فروش", "برگشت_خرید")) {
                item.sourceInvoiceItemId?.let(sourceItemsById::get)
                    ?: throw IllegalArgumentException("ردیف برگشت به فاکتور اصلی متصل نیست.")
            } else null
            // Only finalized documents own an immutable historical cost snapshot.
            // A draft must use the live moving average when it is finalized/edited.
            val sameProductPreviousCost = previousItem
                ?.takeIf { originalInvoiceWasFinalized && it.productId == item.productId }
                ?.purchaseUnitCost
            val purchaseUnitCost = when {
                // A legacy source sale without a historical cost must remain unknown
                // on its return line; using today's average would disguise an estimate
                // as a historical snapshot in profit reports.
                sourceItem != null -> if (normalizedInvoice.type == "برگشت_خرید") {
                    sourceItem.purchaseUnitCost ?: missingSourcePurchaseCosts[sourceItem.id]
                } else sourceItem.purchaseUnitCost
                normalizedInvoice.type == "خرید" -> purchaseUnitCosts[index]
                normalizedInvoice.type == "فروش" ->
                    sameProductPreviousCost ?: product?.purchasePrice
                normalizedInvoice.type == "برگشت_خرید" ->
                    sameProductPreviousCost ?: product?.purchasePrice
                else -> sameProductPreviousCost ?: product?.purchasePrice
            }
            val exactPurchaseCost = exactPurchaseCosts.getOrNull(index)
            val sourceExactUnitCost = sourceItem?.purchaseUnitCostExact
                ?: sourceItem?.purchaseUnitCost?.toString()
                ?: sourceItem?.id?.let { missingSourcePurchaseCosts[it]?.toString() }
            val sourceCostStatus = when {
                sourceItem == null -> "LEGACY_ESTIMATED"
                sourceItem.purchaseUnitCostExact != null -> sourceItem.costSnapshotStatus
                sourceExactUnitCost != null -> "ESTIMATED"
                else -> sourceItem.costSnapshotStatus
            }
            if (product == null && normalizedInvoice.type != "برگشت_فروش") {
                throw IllegalArgumentException("کالای ردیف فاکتور برای محاسبه بهای تمام‌شده یافت نشد.")
            }
            item.copy(
                invoiceId = invoiceId,
                purchaseUnitCost = purchaseUnitCost,
                purchaseLineNetValueExact = exactPurchaseCost?.let {
                    ExactPurchaseCostAllocator.canonicalString(it.netLineValueExact)
                },
                purchaseUnitCostExact = exactPurchaseCost?.let {
                    ExactPurchaseCostAllocator.canonicalString(it.unitCostExact)
                } ?: sourceExactUnitCost,
                costSnapshotStatus = if (exactPurchaseCost != null) "VERIFIED" else sourceCostStatus,
                productName = sourceItem?.productName ?: item.productName,
                unit = sourceItem?.unit ?: item.unit,
                unitPrice = sourceItem?.unitPrice ?: item.unitPrice,
                sourceInvoiceItemId = sourceItem?.id ?: item.sourceInvoiceItemId
            )
        }
        // Room-generated item IDs are required by the inventory cost ledger.
        // Capture them immediately so every shortage/allocation record can point to
        // the exact persisted invoice line rather than a transient UI identity.
        val itemsForPersistence = if (archiveInvoiceItemsOnEdit) {
            // Old IDs remain available to immutable valuation/FIFO references.
            mappedItems.map { it.copy(id = 0L, isCurrent = true) }
        } else mappedItems
        val persistedItems = if (preserveExistingInvoiceItemRows) {
            val updatedCount = invoiceDao.updateInvoiceItems(mappedItems)
            require(updatedCount == mappedItems.size) {
                "ردیف‌های فعال فاکتور برای به‌روزرسانی امن به‌طور کامل پیدا نشدند."
            }
            mappedItems
        } else if (itemsForPersistence.isNotEmpty()) {
            val insertedItemIds = invoiceDao.insertInvoiceItemsStrict(itemsForPersistence)
            require(insertedItemIds.size == itemsForPersistence.size && insertedItemIds.all { it > 0L }) {
                "شناسه ردیف‌های ثبت‌شده فاکتور معتبر نیست."
            }
            itemsForPersistence.mapIndexed { index, item -> item.copy(id = insertedItemIds[index]) }
        } else emptyList()

        val mappedPayments = payments.map { it.copy(invoiceId = invoiceId, invoiceNumber = effectiveInvoiceNumber) }
        val persistedPayments: List<InvoicePayment> = if (mappedPayments.isNotEmpty()) {
            val insertedIds = invoiceDao.insertInvoicePaymentsStrict(mappedPayments)
            mappedPayments.mapIndexed { index, payment -> payment.copy(id = insertedIds[index]) }
        } else emptyList()

        // If the invoice is finalized ("قطعی"), apply changes to Stock, Customer Balance, Accounts, and Cheques
        if (finalInvoice.status == "قطعی") {
            applyFinalizedInvoiceEffects(
                invoice = finalInvoice,
                items = persistedItems,
                payments = persistedPayments,
                preservedClearedChequeIds = preservedClearedChequeIds,
                preserveInventoryEffects = preserveInventoryEffectsOnEdit,
                allowReceiptOnlySale = allowReceiptOnlySaleEdit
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
     * A finalized invoice may be edited without replaying inventory history only when
     * every stock-affecting line remains identical. This permits edits to notes,
     * invoice amounts, and settlement data without changing stock twice.
     */
    private fun hasSameInventoryEffect(
        originalInvoice: Invoice,
        replacementInvoice: Invoice,
        originalItemsById: Map<Long, InvoiceItem>,
        replacementItems: List<InvoiceItem>
    ): Boolean {
        if (originalInvoice.type != replacementInvoice.type ||
            originalInvoice.status != replacementInvoice.status ||
            originalInvoice.dateShamsi != replacementInvoice.dateShamsi ||
            originalInvoice.timestamp != replacementInvoice.timestamp ||
            (originalInvoice.type in listOf("برگشت_فروش", "برگشت_خرید") &&
                originalInvoice.sourceInvoiceId != replacementInvoice.sourceInvoiceId) ||
            originalItemsById.size != replacementItems.size ||
            replacementItems.map { it.id }.toSet().size != replacementItems.size ||
            replacementItems.map { it.id }.toSet() != originalItemsById.keys
        ) return false

        val replacementPurchaseCosts = if (replacementInvoice.type == "خرید") {
            calculatePurchaseUnitCosts(replacementInvoice, replacementItems)
        } else emptyList()
        val replacementExactPurchaseCosts = if (replacementInvoice.type == "خرید") {
            calculateExactPurchaseCostAllocations(replacementInvoice, replacementItems)
        } else emptyList()

        return replacementItems.mapIndexed { index, item ->
            val previous = originalItemsById[item.id] ?: return false
            if (previous.productId != item.productId ||
                previous.quantity != item.quantity ||
                previous.purchaseUnitCost != item.purchaseUnitCost
            ) {
                return false
            }
            if (replacementInvoice.type == "خرید") {
                val exact = replacementExactPurchaseCosts[index]
                if (previous.purchaseUnitCost != replacementPurchaseCosts[index] ||
                    previous.purchaseLineNetValueExact != ExactPurchaseCostAllocator.canonicalString(exact.netLineValueExact) ||
                    previous.purchaseUnitCostExact != ExactPurchaseCostAllocator.canonicalString(exact.unitCostExact) ||
                    previous.costSnapshotStatus != "VERIFIED"
                ) return false
            }
            if (replacementInvoice.type in listOf("برگشت_فروش", "برگشت_خرید") &&
                previous.sourceInvoiceItemId != item.sourceInvoiceItemId
            ) return false
            true
        }.all { it }
    }

    private fun validateInvoiceHeaderAmounts(invoice: Invoice) {
        require(
            invoice.subtotal >= 0L &&
                invoice.discountAmount >= 0L &&
                invoice.taxAmount >= 0L &&
                invoice.finalTotal >= 0L &&
                invoice.paidAmount >= 0L &&
                invoice.remainingBalance >= 0L
        ) {
            "جمع، تخفیف، مالیات، مبلغ نهایی، پرداخت‌شده و مانده فاکتور نمی‌توانند منفی باشند."
        }
        require(invoice.discountAmount <= invoice.subtotal) {
            "تخفیف کل فاکتور نمی‌تواند از جمع فاکتور بیشتر باشد."
        }
    }

    /**
     * All item-bearing invoices use one amount contract:
     * each line's net total equals quantity × unit price minus line discount;
     * subtotal is the sum of those net lines; invoice discount and tax then
     * produce finalTotal. Empty-item documents are intentionally exempt because
     * receipt-only/payment-only records are supported by the product.
     */
    private fun validateInvoiceLineTotals(invoice: Invoice, items: List<InvoiceItem>) {
        if (items.isEmpty()) return
        require(invoice.subtotal >= 0L && invoice.discountAmount >= 0L && invoice.taxAmount >= 0L) {
            "جمع، تخفیف و مالیات فاکتور نمی‌توانند منفی باشند."
        }
        require(invoice.discountAmount <= invoice.subtotal) {
            "تخفیف کل فاکتور نمی‌تواند از جمع ردیف‌ها بیشتر باشد."
        }

        var computedSubtotal = 0L
        items.forEach { item ->
            require(item.quantity.isFinite() && item.quantity > 0.0 && item.unitPrice >= 0L) {
                "تعداد و قیمت واحد ردیف فاکتور معتبر نیست."
            }
            if (invoice.type in listOf("برگشت_فروش", "برگشت_خرید")) {
                // A split return line is the difference between two cumulative
                // rounded amounts, so its value may differ from floor(qty * price)
                // for this individual return document. The linked-source validation
                // below verifies its exact discount and value.
                require(item.discount >= 0L && item.totalPrice >= 0L) {
                    "تخفیف و مبلغ ردیف برگشت نمی‌توانند منفی باشند."
                }
                computedSubtotal = addLongExact(computedSubtotal, item.totalPrice, "جمع ردیف‌های برگشت")
                return@forEach
            }
            val grossLineAmount = BigDecimal.valueOf(item.quantity)
                .multiply(BigDecimal.valueOf(item.unitPrice))
            require(
                grossLineAmount.signum() >= 0 &&
                    grossLineAmount.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) <= 0
            ) {
                "مبلغ ناخالص ردیف فاکتور از محدوده عددی معتبر خارج است."
            }
            val grossLineTotal = grossLineAmount
                .setScale(0, RoundingMode.DOWN)
                .longValueExact()
            require(item.discount >= 0L && item.discount <= grossLineTotal) {
                "تخفیف ردیف نمی‌تواند منفی یا بیشتر از مبلغ ناخالص همان ردیف باشد."
            }
            val expectedLineTotal = grossLineTotal - item.discount
            require(item.totalPrice == expectedLineTotal) {
                "مبلغ خالص ردیف با تعداد، قیمت واحد و تخفیف ردیف همخوانی ندارد."
            }
            computedSubtotal = addLongExact(computedSubtotal, item.totalPrice, "جمع ردیف‌های فاکتور")
        }
        require(invoice.subtotal == computedSubtotal) {
            "جمع فاکتور با مجموع مبلغ خالص ردیف‌های آن برابر نیست."
        }
        val expectedFinalTotal = addLongExact(
            invoice.subtotal - invoice.discountAmount,
            invoice.taxAmount,
            "مبلغ نهایی فاکتور"
        )
        require(invoice.finalTotal == expectedFinalTotal) {
            "مبلغ نهایی فاکتور با جمع پس از تخفیف و مالیات همخوانی ندارد."
        }
    }

    /**
     * Exact purchase-cost allocation is persisted beside the legacy rounded unit
     * cost. The current invoice line position is the deterministic tie-break key;
     * this remains stable between save and edit as long as the line order is unchanged.
     */
    private fun calculateExactPurchaseCostAllocations(
        invoice: Invoice,
        items: List<InvoiceItem>
    ): List<ExactPurchaseCostAllocator.AllocatedLine> {
        if (items.isEmpty()) return emptyList()
        val lines = items.mapIndexed { index, item ->
            ExactPurchaseCostAllocator.PurchaseLine(
                lineId = index.toLong(),
                grossLineValue = item.totalPrice,
                quantity = BigDecimal.valueOf(item.quantity)
            )
        }
        return ExactPurchaseCostAllocator.allocate(lines, invoice.discountAmount)
    }

    /**
     * Allocate the invoice-level purchase discount across net line amounts, then
     * store the acquisition cost per unit. VAT is intentionally excluded from
     * inventory cost because it is treated as a separately reported tax amount.
     */
    private fun calculatePurchaseUnitCosts(invoice: Invoice, items: List<InvoiceItem>): List<Long> {
        if (items.isEmpty()) return emptyList()

        require(invoice.subtotal >= 0L && invoice.discountAmount >= 0L && invoice.taxAmount >= 0L) {
            "جمع، تخفیف و مالیات فاکتور خرید نمی‌توانند منفی باشند."
        }
        require(invoice.discountAmount <= invoice.subtotal) {
            "تخفیف کل فاکتور خرید نمی‌تواند از جمع ردیف‌ها بیشتر باشد."
        }

        var remainingSubtotal = items.fold(0L) { total, item ->
            addLongExact(total, item.totalPrice, "مجموع ردیف‌های خرید")
        }
        var remainingDiscount = invoice.discountAmount
        return items.mapIndexed { index, item ->
            val lineBase = item.totalPrice
            val allocatedDiscount = when {
                remainingSubtotal <= 0L -> 0L
                index == items.lastIndex -> remainingDiscount.coerceAtMost(lineBase)
                else -> BigDecimal.valueOf(remainingDiscount)
                    .multiply(BigDecimal.valueOf(lineBase))
                    .divide(BigDecimal.valueOf(remainingSubtotal), 0, RoundingMode.DOWN)
                    .longValueExact()
                    .coerceAtMost(lineBase)
            }
            remainingDiscount -= allocatedDiscount
            remainingSubtotal -= lineBase
            val netLineCost = (lineBase - allocatedDiscount).coerceAtLeast(0L)
            BigDecimal.valueOf(netLineCost)
                .divide(BigDecimal.valueOf(item.quantity), 0, RoundingMode.HALF_UP)
                .longValueExact()
        }
    }

    /** Moving weighted-average cost for a positive inventory receipt. */
    private fun calculateMovingAverageCost(
        previousStock: Double,
        previousAverageCost: Long,
        incomingQuantity: Double,
        incomingUnitCost: Long
    ): Long {
        require(previousStock.isFinite() && incomingQuantity.isFinite() && incomingQuantity > 0.0)
        require(previousAverageCost >= 0L && incomingUnitCost >= 0L)
        // When stock is zero or negative, the new receipt establishes the cost basis
        // for the replenished/remaining quantity. Existing sale snapshots stay unchanged.
        if (previousStock <= 0.0) return incomingUnitCost
        val newStock = previousStock + incomingQuantity
        require(newStock.isFinite() && newStock > 0.0) {
            "موجودی برای محاسبه میانگین موزون معتبر نیست."
        }
        val totalValue = BigDecimal.valueOf(previousStock)
            .multiply(BigDecimal.valueOf(previousAverageCost))
            .add(
                BigDecimal.valueOf(incomingQuantity)
                    .multiply(BigDecimal.valueOf(incomingUnitCost))
            )
        return totalValue.divide(BigDecimal.valueOf(newStock), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }


    /**
     * Remove supplier-returned goods from the moving-average inventory carrying
     * value. The caller must prevent the physical return from making stock negative.
     * If positive stock remains, remove the source purchase's historical unit cost
     * and recompute the remaining average. If stock becomes zero, the remaining
     * carrying value must also round to zero; otherwise a purchase-return variance
     * would need an explicit ledger entry, so the operation fails closed.
     */
    private fun calculateMovingAverageCostAfterPurchaseReturn(
        previousStock: Double,
        previousAverageCost: Long,
        returnedQuantity: Double,
        returnedUnitCost: Long
    ): Long {
        require(previousStock.isFinite() && returnedQuantity.isFinite() && returnedQuantity > 0.0)
        require(previousAverageCost >= 0L && returnedUnitCost >= 0L)
        require(previousStock > 0.0) {
            "برای برگشت کالای خرید باید موجودی مثبت و قابل‌برگشت وجود داشته باشد."
        }
        val newStock = previousStock - returnedQuantity
        require(newStock.isFinite() && newStock >= -1e-8) {
            "مقدار برگشت خرید نمی‌تواند موجودی انبار را منفی کند."
        }

        val remainingInventoryValue = BigDecimal.valueOf(previousStock)
            .multiply(BigDecimal.valueOf(previousAverageCost))
            .subtract(
                BigDecimal.valueOf(returnedQuantity)
                    .multiply(BigDecimal.valueOf(returnedUnitCost))
            )
        require(remainingInventoryValue.signum() >= 0) {
            "بهای تاریخی کالای برگشتی از ارزش دفتری موجودی باقی‌مانده بیشتر است؛ ابتدا موجودی و بهای کالا را تطبیق دهید."
        }
        if (newStock <= 1e-8) {
            require(remainingInventoryValue.setScale(0, RoundingMode.HALF_UP).signum() == 0) {
                "با برگشت کامل موجودی، ارزش دفتری با بهای کالای برگشتی برابر نیست؛ ثبت بدون رویداد اختلاف بهای خرید مجاز نیست."
            }
            return previousAverageCost
        }
        return remainingInventoryValue.divide(BigDecimal.valueOf(newStock), 0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    /**
     * Historical weighted-average cost cannot be safely recomputed after later
     * stock events without replaying/repricing all downstream invoices. Keep the
     * existing immutable cost snapshots safe by refusing such an edit.
     */
    private suspend fun ensureNoLaterInventoryMovementsForInvoice(
        invoice: Invoice,
        originalItems: List<InvoiceItem>,
        replacementItems: List<InvoiceItem> = emptyList()
    ) {
        val allMovements = stockDao.getAllMovementsDirect()
        val linkedMovements = allMovements.filter { it.referenceInvoiceNumber == invoice.invoiceNumber }
        if (linkedMovements.isEmpty()) {
            val candidateProductIds = (originalItems + replacementItems).map { it.productId }.toSet()
            val hasAnyInventoryHistory = allMovements.any {
                it.productId in candidateProductIds
            }
            require(!hasAnyInventoryHistory) {
                "برای این فاکتور قدیمی گردش انبارِ متناظر و تصویر بهای قبل/بعد وجود ندارد، اما یکی از کالاهای آن سابقه گردش دارد؛ تغییر اقلام بدون بازسازی کامل تاریخچه ایمن نیست."
            }
            return
        }
        val lastLinkedMovementId = linkedMovements.maxOf { it.id }
        val originalProductIds = originalItems.map { it.productId }.toSet()
        val replacementOnlyProductIds = replacementItems.map { it.productId }.toSet() - originalProductIds
        require(allMovements.none { it.productId in replacementOnlyProductIds }) {
            "جایگزینی کالای فاکتور قطعی با کالایی که سابقه گردش انبار دارد، بدون بازسازی تاریخچه مجاز نیست."
        }
        val affectedProductIds = (
            originalProductIds +
                replacementItems.map { it.productId } +
                linkedMovements.map { it.productId }
            ).toSet()
        if (affectedProductIds.isEmpty()) return
        val hasLaterMovement = allMovements.any { movement ->
            movement.id > lastLinkedMovementId &&
                movement.productId in affectedProductIds &&
                movement.referenceInvoiceNumber != invoice.invoiceNumber
        }
        require(!hasLaterMovement) {
            "پس از ثبت این فاکتور، برای یکی از کالاهای آن گردش انبار دیگری ثبت شده است. برای حفظ میانگین موزون و بهای تاریخی فروش‌ها، ویرایش مستقیم این فاکتور مجاز نیست؛ ابتدا سند اصلاحی متناسب ثبت شود."
        }
        val lastCorrectionId = linkedMovements
            .filter { it.type == "اصلاح_فاکتور" }
            .maxOfOrNull { it.id } ?: 0L
        val currentAppliedMovements = linkedMovements.filter {
            it.id > lastCorrectionId && it.type != "اصلاح_فاکتور" && it.type != "ابطال_فاکتور"
        }
        require(currentAppliedMovements.all { it.previousStock >= 0.0 }) {
            "این فاکتور زمانی ثبت شده که موجودی کالا منفی بوده است؛ برای حفظ بهای تمام‌شده تاریخی، ویرایش مستقیم آن مجاز نیست."
        }
        require(currentAppliedMovements.all {
            it.previousPurchaseUnitCost != null && it.newPurchaseUnitCost != null
        }) {
            "برای این فاکتور قدیمی، تصویر دقیق میانگین بهای خرید در گردش انبار ذخیره نشده است؛ ویرایش خودکار آن ایمن نیست."
        }
    }

    /**
     * Return the exact average cost immediately before this invoice was posted.
     * The earliest active movement for each product stores that prior snapshot;
     * the latest movement must still match the Product table's live average.
     */
    private suspend fun getActiveStockMovementsForInvoice(invoice: Invoice): List<StockMovement> {
        val linkedMovements = stockDao.getAllMovementsDirect()
            .filter { it.referenceInvoiceNumber == invoice.invoiceNumber }
        if (linkedMovements.isEmpty()) return emptyList()
        val lastCorrectionId = linkedMovements
            .filter { it.type == "اصلاح_فاکتور" }
            .maxOfOrNull { it.id } ?: 0L
        return linkedMovements.filter {
            it.id > lastCorrectionId &&
                it.type != "اصلاح_فاکتور" &&
                it.type != "ابطال_فاکتور"
        }
    }

    private suspend fun getPreviousAverageCostsForInvoice(
        invoice: Invoice,
        activeMovements: List<StockMovement>
    ): Map<Long, Long> {
        if (activeMovements.isEmpty()) return emptyMap()
        return activeMovements.groupBy { it.productId }.mapValues { (productId, movements) ->
            val first = movements.minBy { it.id }
            val last = movements.maxBy { it.id }
            val previousCost = first.previousPurchaseUnitCost
                ?: throw IllegalStateException("تصویر قبلی میانگین بهای خرید برای فاکتور " + invoice.invoiceNumber + " موجود نیست.")
            val currentCost = last.newPurchaseUnitCost
                ?: throw IllegalStateException("تصویر فعلی میانگین بهای خرید برای فاکتور " + invoice.invoiceNumber + " موجود نیست.")
            val product = productDao.getProductByIdDirect(productId)
                ?: throw IllegalStateException("کالای متصل به گردش انبار فاکتور یافت نشد.")
            require(product.purchasePrice == currentCost) {
                "میانگین بهای خرید کالا با آخرین گردش ثبت‌شده فاکتور همخوانی ندارد؛ عملیات اصلاح متوقف شد."
            }
            require(kotlin.math.abs(product.currentStock - last.newStock) <= 1e-9) {
                "موجودی کالا با آخرین گردش ثبت‌شده فاکتور همخوانی ندارد؛ عملیات اصلاح متوقف شد."
            }
            previousCost
        }
    }

    private suspend fun recordNegativeStockShortage(
        invoice: Invoice,
        item: InvoiceItem,
        product: Product,
        provisionalUnitCost: Long
    ) {
        require(item.id > 0L) { "برای ثبت کسری انبار، شناسه پایدار ردیف فروش لازم است." }
        require(provisionalUnitCost >= 0L) { "بهای موقت کالا برای ثبت کسری موجودی معتبر نیست." }
        val dao = database.negativeStockCostDao()
        val existingOpenLayers = dao.getOpenShortageLayers(product.id)
        val existingOpenQuantity = existingOpenLayers.fold(BigDecimal.ZERO) { total, layer ->
            total.add(layer.openQuantity.toBigDecimal())
        }
        val physicalShortage = if (product.currentStock < 0.0) {
            BigDecimal.valueOf(-product.currentStock)
        } else BigDecimal.ZERO
        require(existingOpenQuantity.subtract(physicalShortage).abs() <= BigDecimal("0.00000001")) {
            "کسری فیزیکی کالا با لایه‌های باز FIFO تطبیق ندارد؛ فروش جدید تا تعیین تکلیف مغایرت ثبت نمی‌شود."
        }
        val soldQuantity = NegativeStockFifoAllocator.quantity(item.quantity)
        val availablePositiveStock = NegativeStockFifoAllocator.quantity(product.currentStock.coerceAtLeast(0.0))
        val shortage = soldQuantity.subtract(availablePositiveStock).max(BigDecimal.ZERO).stripTrailingZeros()
        if (shortage.signum() <= 0) return

        require(dao.getShortageLayerForSourceItem(item.id) == null) {
            "برای این ردیف فروش قبلاً لایه کسری ثبت شده است؛ از ثبت دوباره اثر انبار جلوگیری شد."
        }
        val quantityText = shortage.toPlainString()
        dao.insertShortageLayer(
            NegativeStockShortageLayerEntity(
                productId = product.id,
                sourceInvoiceId = invoice.id,
                sourceInvoiceItemId = item.id,
                createdAt = invoice.timestamp,
                originalQuantity = quantityText,
                returnedQuantity = "0",
                openQuantity = quantityText,
                provisionalUnitCost = provisionalUnitCost
            )
        )
    }

    private suspend fun allocatePurchaseToNegativeStockShortages(
        invoice: Invoice,
        item: InvoiceItem,
        product: Product,
        actualUnitCost: Long
    ): List<NegativeStockCostAllocationEntity> {
        require(item.id > 0L) { "برای تخصیص بهای خرید، شناسه پایدار ردیف فاکتور لازم است." }
        require(actualUnitCost >= 0L) { "بهای واقعی خرید برای تخصیص کسری معتبر نیست." }
        val dao = database.negativeStockCostDao()
        val storedLayers = dao.getOpenShortageLayers(product.id)
        if (storedLayers.isEmpty()) {
            require(product.currentStock >= -1e-8) {
                "موجودی کالا منفی است اما لایه FIFO متناظر وجود ندارد؛ تخصیص خرید تا بازسازی کسری تاریخی متوقف شد."
            }
            return emptyList()
        }

        val openShortageQuantity = storedLayers.fold(BigDecimal.ZERO) { total, layer ->
            val quantity = layer.openQuantity.toBigDecimal()
            require(quantity.signum() > 0) {
                "مقدار لایه کسری باز معتبر نیست؛ تخصیص خرید متوقف شد."
            }
            total.add(quantity)
        }
        val physicalShortageQuantity = if (product.currentStock.isFinite() && product.currentStock < 0.0) {
            BigDecimal.valueOf(-product.currentStock)
        } else BigDecimal.ZERO
        require(
            product.currentStock < 0.0 &&
                openShortageQuantity.subtract(physicalShortageQuantity).abs() <= BigDecimal("0.00000001")
        ) {
            "جمع لایه‌های کسری باز با موجودی منفی فیزیکی کالا تطبیق ندارد؛ ابتدا مغایرت انبار را تعیین تکلیف کنید، سپس خرید را ثبت کنید."
        }

        val layers = storedLayers.map { layer ->
            val priorEntries = dao.getEntriesForSourceSaleItem(layer.sourceInvoiceItemId)
            require(priorEntries.all { it.shortageLayerId == layer.id }) {
                "دفتر تعدیلات یک ردیف فروش به بیش از یک لایه کسری متصل است؛ تخصیص جدید متوقف شد."
            }
            val priorState = calculateFifoAdjustmentState(priorEntries)
            NegativeStockFifoAllocator.ShortageLayer(
                id = layer.id,
                productId = layer.productId,
                sourceInvoiceId = layer.sourceInvoiceId,
                sourceInvoiceItemId = layer.sourceInvoiceItemId,
                createdAt = layer.createdAt,
                openQuantity = layer.openQuantity.toBigDecimal(),
                provisionalUnitCost = layer.provisionalUnitCost,
                priorNetExactAdjustment = priorState.exactNetAdjustment,
                priorNetPostedAdjustment = priorState.postedNetAdjustment
            )
        }
        val receipt = NegativeStockFifoAllocator.PurchaseReceipt(
            invoiceId = invoice.id,
            invoiceItemId = item.id,
            productId = product.id,
            createdAt = invoice.timestamp,
            quantity = NegativeStockFifoAllocator.quantity(item.quantity),
            actualUnitCost = actualUnitCost
        )
        val result = NegativeStockFifoAllocator.allocate(product.id, layers, receipt)
        val storedById = storedLayers.associateBy { it.id }

        result.remainingOpenQuantities.forEach { (layerId, remainingQuantity) ->
            val stored = storedById[layerId] ?: error("لایه کسری در زمان تخصیص خرید یافت نشد.")
            val newOpen = remainingQuantity.stripTrailingZeros().toPlainString()
            if (newOpen != stored.openQuantity) {
                val changed = dao.updateReturnAndOpenQuantitiesIfUnchanged(
                    id = stored.id,
                    expectedOpenQuantity = stored.openQuantity,
                    newOpenQuantity = newOpen,
                    expectedReturnedQuantity = stored.returnedQuantity,
                    newReturnedQuantity = stored.returnedQuantity
                )
                require(changed == 1) {
                    "مانده لایه کسری هم‌زمان تغییر کرده است؛ تخصیص خرید برای جلوگیری از ثبت ناسازگار متوقف شد."
                }
            }
        }

        val insertedAllocations = mutableListOf<NegativeStockCostAllocationEntity>()
        result.allocations.forEach { allocation ->
            val key = "purchase-item:" + allocation.purchaseInvoiceItemId + ":shortage-layer:" + allocation.shortageLayerId
            require(dao.getAllocationByIdempotencyKey(key) == null) {
                "این ردیف خرید قبلاً به لایه کسری تخصیص یافته است؛ از تعدیل دوباره بهای تمام‌شده جلوگیری شد."
            }
            val entry = NegativeStockCostAllocationEntity(
                idempotencyKey = key,
                entryType = "ALLOCATION",
                shortageLayerId = allocation.shortageLayerId,
                productId = product.id,
                sourceInvoiceId = allocation.sourceInvoiceId,
                sourceInvoiceItemId = allocation.sourceInvoiceItemId,
                purchaseInvoiceId = allocation.purchaseInvoiceId,
                purchaseInvoiceItemId = allocation.purchaseInvoiceItemId,
                allocatedQuantity = allocation.quantity.stripTrailingZeros().toPlainString(),
                provisionalUnitCost = allocation.provisionalUnitCost,
                actualUnitCost = allocation.actualUnitCost,
                adjustmentAmount = allocation.adjustmentAmount,
                createdAt = invoice.timestamp
            )
            val insertedId = dao.insertCostAllocation(entry)
            insertedAllocations.add(entry.copy(id = insertedId))
        }
        return insertedAllocations
    }

    /**
     * A sales return consumes any still-open shortage first, then reverses the most
     * recent covered allocations. This deterministic rule keeps partial returns exact.
     */
    private suspend fun applySalesReturnToNegativeStockShortage(
        invoice: Invoice,
        item: InvoiceItem
    ): List<NegativeStockCostAllocationEntity> {
        val sourceItemId = item.sourceInvoiceItemId ?: return emptyList()
        require(item.id > 0L) { "برای ثبت معکوس‌سازی بهای کسری، شناسه ردیف برگشت لازم است." }
        val dao = database.negativeStockCostDao()
        val layer = dao.getShortageLayerForSourceItem(sourceItemId)
        if (layer == null) {
            require(dao.getOpenShortageLayers(item.productId).isEmpty()) {
                "این برگشت از فروش به ردیفی مربوط است که لایه کسری ندارد، اما برای همین کالا کسری فروش دیگری باز است؛ تا زمان تخصیص امن کالای برگشتی به کسری‌های قدیمی، ثبت برگشت متوقف شد."
            }
            return emptyList()
        }

        val original = layer.originalQuantity.toBigDecimal()
        val alreadyReturned = layer.returnedQuantity.toBigDecimal()
        val remainingShortage = original.subtract(alreadyReturned).max(BigDecimal.ZERO)
        val returnQuantity = NegativeStockFifoAllocator.quantity(item.quantity)
        val shortageReturnQuantity = returnQuantity.min(remainingShortage).stripTrailingZeros()
        val openQuantity = layer.openQuantity.toBigDecimal()
        require(openQuantity.signum() >= 0 && openQuantity <= remainingShortage) {
            "مانده لایه کسری از مقدار باقیمانده فروش بیشتر است؛ برگشت برای جلوگیری از مغایرت متوقف شد."
        }
        val consumedOpen = shortageReturnQuantity.min(openQuantity).stripTrailingZeros()
        val otherOpenLayers = dao.getOpenShortageLayers(item.productId)
            .filter { it.id != layer.id }
        // A return may first close its own still-open shortage. Any additional
        // returned quantity would physically reduce another sale's open shortage
        // without replaying/reallocating that layer. Until cross-layer FIFO replay
        // exists, fail closed rather than leave physical stock and open layers apart.
        require(otherOpenLayers.isEmpty() || returnQuantity <= consumedOpen) {
            "برای این کالا کسری فروش دیگری باز است؛ برگشت این ردیف بیش از کسری بازِ خودش است و به بازتخصیص کامل FIFO نیاز دارد."
        }
        if (shortageReturnQuantity.signum() <= 0) return emptyList()

        val insertedReversals = mutableListOf<NegativeStockCostAllocationEntity>()
        var quantityToReverse = shortageReturnQuantity.subtract(consumedOpen).stripTrailingZeros()

        if (quantityToReverse.signum() > 0) {
            val entries = dao.getEntriesForSourceSaleItem(sourceItemId)
            require(entries.all { it.shortageLayerId == layer.id }) {
                "دفتر تعدیلات ردیف فروش به لایه کسری دیگری متصل است؛ برگشت فروش متوقف شد."
            }
            val adjustmentState = calculateFifoAdjustmentState(entries)
            val reversals = entries.filter { it.entryType == "REVERSAL" }
            val allocations = entries.filter { it.entryType == "ALLOCATION" }.sortedByDescending { it.id }
            var netExactAdjustment = adjustmentState.exactNetAdjustment
            var postedNetAdjustment = adjustmentState.postedNetAdjustment

            for (allocation in allocations) {
                if (quantityToReverse.signum() <= 0) break
                val eventOrder = compareValues(allocation.createdAt, invoice.timestamp)
                    .takeIf { it != 0 }
                    ?: compareValues(allocation.purchaseInvoiceId, invoice.id).takeIf { it != 0 }
                    ?: compareValues(allocation.purchaseInvoiceItemId, item.id)
                require(eventOrder < 0) {
                    "تاریخ برگشت فروش نمی‌تواند پیش از خریدی باشد که بهای کسری این کالا را پوشش داده است؛ تاریخ سند برگشت را اصلاح کنید."
                }
                val alreadyReversedQuantity = reversals.asSequence()
                    .filter { it.reversesAllocationId == allocation.id }
                    .fold(BigDecimal.ZERO) { total, reversal ->
                        total.add(reversal.allocatedQuantity.toBigDecimal())
                    }
                val available = allocation.allocatedQuantity.toBigDecimal()
                    .subtract(alreadyReversedQuantity).max(BigDecimal.ZERO)
                if (available.signum() <= 0) continue

                val take = available.min(quantityToReverse).stripTrailingZeros()
                val unitDifference = BigDecimal.valueOf(allocation.actualUnitCost)
                    .subtract(BigDecimal.valueOf(allocation.provisionalUnitCost))
                val exactNetAfterReversal = netExactAdjustment.subtract(
                    unitDifference.multiply(take)
                )
                val reversalAdjustment = NegativeStockFifoAllocator.adjustmentDeltaToReachRoundedTotal(
                    exactNetAfterChange = exactNetAfterReversal,
                    postedNetBeforeChange = postedNetAdjustment
                )
                val key = "return-item:" + item.id + ":allocation:" + allocation.id
                require(dao.getAllocationByIdempotencyKey(key) == null) {
                    "این ردیف برگشت قبلاً تخصیص خرید را معکوس کرده است؛ عملیات تکراری متوقف شد."
                }
                val reversalEntry = NegativeStockCostAllocationEntity(
                    idempotencyKey = key,
                    entryType = "REVERSAL",
                    shortageLayerId = allocation.shortageLayerId,
                    productId = allocation.productId,
                    sourceInvoiceId = allocation.sourceInvoiceId,
                    sourceInvoiceItemId = allocation.sourceInvoiceItemId,
                    purchaseInvoiceId = allocation.purchaseInvoiceId,
                    purchaseInvoiceItemId = allocation.purchaseInvoiceItemId,
                    allocatedQuantity = take.toPlainString(),
                    provisionalUnitCost = allocation.provisionalUnitCost,
                    actualUnitCost = allocation.actualUnitCost,
                    adjustmentAmount = reversalAdjustment,
                    createdAt = invoice.timestamp,
                    reversesAllocationId = allocation.id,
                    sourceReturnInvoiceId = invoice.id,
                    sourceReturnInvoiceItemId = item.id
                )
                val insertedId = dao.insertCostAllocation(reversalEntry)
                insertedReversals.add(reversalEntry.copy(id = insertedId))
                netExactAdjustment = exactNetAfterReversal
                postedNetAdjustment = postedNetAdjustment.add(BigDecimal.valueOf(reversalAdjustment))
                quantityToReverse = quantityToReverse.subtract(take)
            }
            require(quantityToReverse.signum() == 0) {
                "مقدار برگشت از مقدار تخصیص‌یافته به کسری بیشتر است؛ بازسازی دفتر بهای تمام‌شده لازم است."
            }
        }

        val newReturned = alreadyReturned.add(shortageReturnQuantity).stripTrailingZeros().toPlainString()
        val newOpen = openQuantity.subtract(consumedOpen).stripTrailingZeros().toPlainString()
        val changed = dao.updateReturnAndOpenQuantitiesIfUnchanged(
            id = layer.id,
            expectedOpenQuantity = layer.openQuantity,
            newOpenQuantity = newOpen,
            expectedReturnedQuantity = layer.returnedQuantity,
            newReturnedQuantity = newReturned
        )
        require(changed == 1) {
            "لایه کسری هنگام ثبت برگشت تغییر کرده است؛ عملیات برای حفظ صحت سوابق متوقف شد."
        }
        return insertedReversals
    }

    /**
     * Values returned goods at the cost actually assigned to the shortage portion.
     * Any non-shortage part of the same sale line retains its original snapshot cost.
     */
    private suspend fun calculateSalesReturnInventoryUnitCost(
        item: InvoiceItem,
        fallbackUnitCost: Long
    ): Long {
        val sourceItemId = item.sourceInvoiceItemId ?: return fallbackUnitCost
        val dao = database.negativeStockCostDao()
        val layer = dao.getShortageLayerForSourceItem(sourceItemId) ?: return fallbackUnitCost

        val returnQuantity = NegativeStockFifoAllocator.quantity(item.quantity)
        val shortageRemaining = layer.originalQuantity.toBigDecimal()
            .subtract(layer.returnedQuantity.toBigDecimal())
            .max(BigDecimal.ZERO)
        val shortageReturnQuantity = returnQuantity.min(shortageRemaining)
        if (shortageReturnQuantity.signum() <= 0) return fallbackUnitCost

        val openPart = shortageReturnQuantity.min(layer.openQuantity.toBigDecimal())
        var allocatedPartRemaining = shortageReturnQuantity.subtract(openPart)
        var returnedCost = openPart.multiply(BigDecimal.valueOf(layer.provisionalUnitCost))

        if (allocatedPartRemaining.signum() > 0) {
            val entries = dao.getEntriesForSourceSaleItem(sourceItemId)
            val reversals = entries.filter { it.entryType == "REVERSAL" }
            val allocations = entries.filter { it.entryType == "ALLOCATION" }.sortedByDescending { it.id }
            for (allocation in allocations) {
                if (allocatedPartRemaining.signum() <= 0) break
                val reversedQuantity = reversals.asSequence()
                    .filter { it.reversesAllocationId == allocation.id }
                    .fold(BigDecimal.ZERO) { total, reversal ->
                        total.add(reversal.allocatedQuantity.toBigDecimal())
                    }
                val available = allocation.allocatedQuantity.toBigDecimal()
                    .subtract(reversedQuantity).max(BigDecimal.ZERO)
                val take = available.min(allocatedPartRemaining)
                if (take.signum() <= 0) continue
                returnedCost = returnedCost.add(take.multiply(BigDecimal.valueOf(allocation.actualUnitCost)))
                allocatedPartRemaining = allocatedPartRemaining.subtract(take)
            }
            require(allocatedPartRemaining.signum() == 0) {
                "بهای واقعی بخش پوشش‌یافته برگشت فروش قابل بازسازی نیست؛ ثبت برگشت متوقف شد."
            }
        }

        val nonShortagePart = returnQuantity.subtract(shortageReturnQuantity)
        returnedCost = returnedCost.add(nonShortagePart.multiply(BigDecimal.valueOf(fallbackUnitCost)))
        return returnedCost.divide(returnQuantity, 0, RoundingMode.HALF_UP).longValueExact()
    }

    private suspend fun postSaleValuation(
        invoice: Invoice,
        item: InvoiceItem,
        product: Product,
        movement: StockMovement
    ): InventoryValuationEntry {
        val snapshot = getInventoryValuationSnapshot(product.id, movement.previousStock)
        val soldQuantity = BigDecimal.valueOf(movement.quantity).negate()
        require(soldQuantity.signum() > 0) { "مقدار خروج فروش برای دفتر ارزش‌گذاری معتبر نیست." }
        val provisionalUnitCost = BigDecimal.valueOf(item.purchaseUnitCost ?: product.purchasePrice)
        val posting = InventoryValuationCalculator.sale(
            state = snapshot.state,
            soldQuantity = soldQuantity,
            provisionalUnitCost = provisionalUnitCost
        ).copy(resultingQuantity = BigDecimal.valueOf(movement.newStock))
        val positiveAvailable = snapshot.state.quantity.max(BigDecimal.ZERO)
        val shortageQuantity = soldQuantity.subtract(soldQuantity.min(positiveAvailable))
        val status = when {
            snapshot.latestEntry?.valuationStatus == "NEEDS_REVIEW" -> "NEEDS_REVIEW"
            shortageQuantity.signum() > 0 -> "ESTIMATED"
            else -> snapshot.latestEntry?.valuationStatus ?: "ESTIMATED"
        }
        return appendInventoryValuationEntry(
            idempotencyKey = "stock-movement:${movement.id}",
            productId = product.id,
            entryType = "SALE_ISSUE",
            posting = posting,
            valuationStatus = status,
            createdAt = invoice.timestamp,
            documentDateShamsi = invoice.dateShamsi,
            movement = movement,
            sourceInvoiceId = invoice.id,
            sourceInvoiceItemId = item.id
        )
    }

    private suspend fun postPurchaseValuation(
        invoice: Invoice,
        item: InvoiceItem,
        product: Product,
        movement: StockMovement,
        allocations: List<NegativeStockCostAllocationEntity>
    ): InventoryValuationEntry {
        val snapshot = getInventoryValuationSnapshot(product.id, movement.previousStock)
        val receiptQuantity = BigDecimal.valueOf(movement.quantity)
        require(receiptQuantity.signum() > 0) { "مقدار ورود خرید برای دفتر ارزش‌گذاری معتبر نیست." }
        val exactLineNetValue = item.purchaseLineNetValueExact?.toBigDecimal()
            ?: BigDecimal.valueOf(item.purchaseUnitCost ?: product.purchasePrice).multiply(receiptQuantity)
        val fifoCoverage = allocations.map { allocation ->
            InventoryValuationCalculator.FifoCoverage(
                quantity = allocation.allocatedQuantity.toBigDecimal(),
                provisionalUnitCost = BigDecimal.valueOf(allocation.provisionalUnitCost)
            )
        }
        val calculation = InventoryValuationCalculator.purchaseReceipt(
            state = snapshot.state,
            receiptQuantity = receiptQuantity,
            exactLineNetValue = exactLineNetValue,
            fifoCoverage = fifoCoverage
        )
        require(calculation.fifoAdjustments.size == allocations.size) {
            "تعداد تعدیلات FIFO با تخصیص‌های ذخیره‌شده برابر نیست؛ ثبت ارزش‌گذاری خرید متوقف شد."
        }
        val mainStatus = when {
            snapshot.latestEntry?.valuationStatus == "NEEDS_REVIEW" -> "NEEDS_REVIEW"
            item.purchaseLineNetValueExact == null -> "ESTIMATED"
            snapshot.state.quantity.signum() > 0 &&
                snapshot.latestEntry?.valuationStatus == "ESTIMATED" -> "ESTIMATED"
            else -> "VERIFIED"
        }
        val mainEntry = appendInventoryValuationEntry(
            idempotencyKey = "stock-movement:${movement.id}",
            productId = product.id,
            entryType = "PURCHASE_RECEIPT",
            posting = calculation.posting.copy(
                resultingQuantity = BigDecimal.valueOf(movement.newStock)
            ),
            valuationStatus = mainStatus,
            createdAt = invoice.timestamp,
            documentDateShamsi = invoice.dateShamsi,
            movement = movement,
            sourceInvoiceId = invoice.id,
            sourceInvoiceItemId = item.id
        )

        allocations.zip(calculation.fifoAdjustments).forEach { (allocation, adjustment) ->
            val current = getInventoryValuationSnapshot(product.id, movement.newStock).state
            val adjustmentPosting = InventoryValuationCalculator.Posting(
                quantityDelta = BigDecimal.ZERO,
                valueDelta = BigDecimal.ZERO,
                costOfGoodsSoldDelta = adjustment.costOfGoodsSoldDelta,
                otherExpenseDelta = BigDecimal.ZERO,
                resultingQuantity = current.quantity,
                resultingValue = current.value
            )
            appendInventoryValuationEntry(
                idempotencyKey = "fifo-allocation:${allocation.id}",
                productId = product.id,
                entryType = "FIFO_COGS_ADJUSTMENT",
                posting = adjustmentPosting,
                valuationStatus = if (item.purchaseLineNetValueExact != null) "VERIFIED" else "ESTIMATED",
                createdAt = invoice.timestamp,
                documentDateShamsi = invoice.dateShamsi,
                sourceInvoiceId = invoice.id,
                sourceInvoiceItemId = item.id,
                sourceAllocationId = allocation.id
            )
        }
        return mainEntry
    }

    private data class SalesReturnCostSegment(
        val quantity: BigDecimal,
        val unitCost: BigDecimal
    )

    private data class SalesReturnValuationCosts(
        val baseCostOfGoodsSoldReversal: BigDecimal,
        val inventoryAssetIncrease: BigDecimal
    )

    private suspend fun calculateSalesReturnValuationCosts(
        product: Product,
        sourceSaleItem: InvoiceItem,
        sourceSaleEntry: InventoryValuationEntry?,
        sourceLayerBeforeReturn: NegativeStockShortageLayerEntity?,
        fifoReversals: List<NegativeStockCostAllocationEntity>,
        movement: StockMovement
    ): SalesReturnValuationCosts {
        val returnQuantity = BigDecimal.valueOf(movement.quantity)
        val originalSaleQuantity = BigDecimal.valueOf(sourceSaleItem.quantity)
        val layerOriginalQuantity = sourceLayerBeforeReturn?.originalQuantity?.toBigDecimal()
            ?: BigDecimal.ZERO
        require(layerOriginalQuantity <= originalSaleQuantity) {
            "مقدار لایه کسری از مقدار ردیف فروش بیشتر است؛ بهای برگشت قابل بازسازی نیست."
        }
        val alreadyReturned = sourceLayerBeforeReturn?.returnedQuantity?.toBigDecimal()
            ?: BigDecimal.ZERO
        val remainingShortage = layerOriginalQuantity.subtract(alreadyReturned).max(BigDecimal.ZERO)
        val shortageReturnQuantity = returnQuantity.min(remainingShortage)
        val provisionalUnitCost = BigDecimal.valueOf(
            sourceLayerBeforeReturn?.provisionalUnitCost
                ?: (sourceSaleItem.purchaseUnitCost ?: product.purchasePrice)
        )
        val openPart = shortageReturnQuantity.min(
            sourceLayerBeforeReturn?.openQuantity?.toBigDecimal() ?: BigDecimal.ZERO
        )
        val allocatedPart = shortageReturnQuantity.subtract(openPart)
        val nonShortagePart = returnQuantity.subtract(shortageReturnQuantity)
        val nonShortageQuantity = originalSaleQuantity.subtract(layerOriginalQuantity)

        val nonShortageUnitCost = if (sourceSaleEntry != null) {
            val totalBaseCost = sourceSaleEntry.costOfGoodsSoldDelta.toBigDecimal()
            val originalProvisionalShortageCost = layerOriginalQuantity.multiply(provisionalUnitCost)
            val nonShortageTotalCost = totalBaseCost.subtract(originalProvisionalShortageCost)
            require(nonShortageTotalCost.signum() >= 0) {
                "بهای تمام‌شده ثبت‌شده فروش با بهای موقت لایه کسری همخوانی ندارد."
            }
            if (nonShortageQuantity.signum() > 0) {
                nonShortageTotalCost.divide(
                    nonShortageQuantity,
                    InventoryValuationCalculator.VALUE_SCALE,
                    RoundingMode.HALF_EVEN
                )
            } else {
                require(nonShortageTotalCost.signum() == 0) {
                    "برای ردیف فروش بدون موجودی مثبت، بهای اضافی غیرقابل انتساب وجود دارد."
                }
                BigDecimal.ZERO
            }
        } else {
            sourceSaleItem.purchaseUnitCostExact?.toBigDecimal()
                ?: BigDecimal.valueOf(sourceSaleItem.purchaseUnitCost ?: product.purchasePrice)
        }

        val baseCogsReversal = shortageReturnQuantity.multiply(provisionalUnitCost)
            .add(nonShortagePart.multiply(nonShortageUnitCost))
        val segments = mutableListOf<SalesReturnCostSegment>()
        if (openPart.signum() > 0) segments.add(SalesReturnCostSegment(openPart, provisionalUnitCost))

        val negativeStockDao = database.negativeStockCostDao()
        val sourceAllocations = negativeStockDao.getEntriesForSourceSaleItem(sourceSaleItem.id)
        val allocatedReversalQuantity = fifoReversals.fold(BigDecimal.ZERO) { total, reversal ->
            total.add(reversal.allocatedQuantity.toBigDecimal())
        }
        require(allocatedReversalQuantity.compareTo(allocatedPart) == 0) {
            "مقدار معکوس‌سازی تخصیص FIFO با بخش پوشش‌یافته برگشت برابر نیست."
        }
        fifoReversals.forEach { reversal ->
            val allocation = sourceAllocations.firstOrNull {
                it.id == reversal.reversesAllocationId && it.entryType == "ALLOCATION"
            } ?: throw IllegalStateException("تخصیص اصلی FIFO برای محاسبه بهای برگشت یافت نشد.")
            val purchaseItem = invoiceDao.getItemsForInvoiceDirect(allocation.purchaseInvoiceId)
                .firstOrNull { it.id == allocation.purchaseInvoiceItemId }
            val actualUnitCost = purchaseItem?.purchaseUnitCostExact?.toBigDecimal()
                ?: BigDecimal.valueOf(allocation.actualUnitCost)
            segments.add(SalesReturnCostSegment(reversal.allocatedQuantity.toBigDecimal(), actualUnitCost))
        }
        if (nonShortagePart.signum() > 0) segments.add(SalesReturnCostSegment(nonShortagePart, nonShortageUnitCost))

        val previousPositiveStock = BigDecimal.valueOf(movement.previousStock).max(BigDecimal.ZERO)
        val newPositiveStock = BigDecimal.valueOf(movement.newStock).max(BigDecimal.ZERO)
        val inventoryAssetQuantity = newPositiveStock.subtract(previousPositiveStock)
            .max(BigDecimal.ZERO).min(returnQuantity)
        var remainingAssetQuantity = inventoryAssetQuantity
        var inventoryAssetIncrease = BigDecimal.ZERO
        for (segment in segments.asReversed()) {
            if (remainingAssetQuantity.signum() <= 0) break
            val take = segment.quantity.min(remainingAssetQuantity)
            inventoryAssetIncrease = inventoryAssetIncrease.add(take.multiply(segment.unitCost))
            remainingAssetQuantity = remainingAssetQuantity.subtract(take)
        }
        require(remainingAssetQuantity.abs() <= inventoryQuantityTolerance) {
            "مقدار برگشتی واردشده به موجودی مثبت از بهای تاریخی ردیف قابل تفکیک نیست."
        }
        return SalesReturnValuationCosts(baseCogsReversal, inventoryAssetIncrease)
    }

    private suspend fun postSalesReturnValuation(
        invoice: Invoice,
        item: InvoiceItem,
        product: Product,
        movement: StockMovement,
        sourceLayerBeforeReturn: NegativeStockShortageLayerEntity?,
        fifoReversals: List<NegativeStockCostAllocationEntity>
    ): InventoryValuationEntry {
        val sourceInvoiceId = invoice.sourceInvoiceId
            ?: throw IllegalArgumentException("فاکتور مبدأ برگشت فروش مشخص نشده است.")
        val sourceItemId = item.sourceInvoiceItemId
            ?: throw IllegalArgumentException("ردیف فروش مبدأ برای برگشت مشخص نشده است.")
        val sourceSaleItem = invoiceDao.getItemsForInvoiceDirect(sourceInvoiceId)
            .firstOrNull { it.id == sourceItemId }
            ?: throw IllegalArgumentException("ردیف مبدأ برگشت فروش یافت نشد.")
        val valuationDao = database.inventoryValuationDao()
        val sourceSaleEntry = valuationDao.getForSourceInvoiceDirect(sourceInvoiceId)
            .firstOrNull { it.sourceInvoiceItemId == sourceItemId && it.entryType == "SALE_ISSUE" }
        if (sourceSaleEntry != null) {
            require(invoice.timestamp >= sourceSaleEntry.createdAt) {
                "تاریخ برگشت فروش نمی‌تواند پیش از رویداد فروش اصلی باشد."
            }
        }
        val breakdown = calculateSalesReturnValuationCosts(
            product = product,
            sourceSaleItem = sourceSaleItem,
            sourceSaleEntry = sourceSaleEntry,
            sourceLayerBeforeReturn = sourceLayerBeforeReturn,
            fifoReversals = fifoReversals,
            movement = movement
        )
        val snapshot = getInventoryValuationSnapshot(product.id, movement.previousStock)
        val posting = InventoryValuationCalculator.salesReturn(
            state = snapshot.state,
            returnedQuantity = BigDecimal.valueOf(movement.quantity),
            inventoryAssetIncrease = breakdown.inventoryAssetIncrease,
            baseCostOfGoodsSoldReversal = breakdown.baseCostOfGoodsSoldReversal
        ).copy(resultingQuantity = BigDecimal.valueOf(movement.newStock))
        val status = when {
            sourceSaleEntry == null -> "NEEDS_REVIEW"
            sourceSaleEntry.valuationStatus == "NEEDS_REVIEW" -> "NEEDS_REVIEW"
            else -> sourceSaleEntry.valuationStatus
        }
        val mainEntry = appendInventoryValuationEntry(
            idempotencyKey = "stock-movement:${movement.id}",
            productId = product.id,
            entryType = "SALES_RETURN",
            posting = posting,
            valuationStatus = status,
            createdAt = invoice.timestamp,
            documentDateShamsi = invoice.dateShamsi,
            movement = movement,
            sourceInvoiceId = invoice.id,
            sourceInvoiceItemId = item.id,
            reversesEntryId = sourceSaleEntry?.id
        )

        val negativeStockDao = database.negativeStockCostDao()
        fifoReversals.forEach { reversal ->
            val allocation = negativeStockDao.getEntriesForSourceSaleItem(sourceItemId)
                .firstOrNull { it.id == reversal.reversesAllocationId && it.entryType == "ALLOCATION" }
                ?: throw IllegalStateException("تخصیص FIFO برای ثبت معکوس‌سازی دفتر ارزش‌گذاری یافت نشد.")
            val originalValuation = valuationDao.getForSourceAllocationDirect(allocation.id)
            val cogsDelta: BigDecimal
            val reversalStatus: String
            if (originalValuation != null) {
                val allReversals = negativeStockDao.getEntriesForSourceSaleItem(sourceItemId)
                    .filter { it.entryType == "REVERSAL" && it.reversesAllocationId == allocation.id }
                    .sortedBy { it.id }
                val previousQuantity = allReversals.asSequence()
                    .filter { it.id < reversal.id }
                    .fold(BigDecimal.ZERO) { total, row -> total.add(row.allocatedQuantity.toBigDecimal()) }
                val cumulativeQuantity = previousQuantity.add(reversal.allocatedQuantity.toBigDecimal())
                val totalAllocationQuantity = allocation.allocatedQuantity.toBigDecimal()
                require(cumulativeQuantity <= totalAllocationQuantity) {
                    "مقدار معکوس‌سازی FIFO از تخصیص اصلی بیشتر است."
                }
                fun cumulativeAdjustment(quantity: BigDecimal): BigDecimal =
                    if (quantity.compareTo(totalAllocationQuantity) == 0) {
                        originalValuation.costOfGoodsSoldDelta.toBigDecimal()
                    } else {
                        originalValuation.costOfGoodsSoldDelta.toBigDecimal()
                            .multiply(quantity)
                            .divide(totalAllocationQuantity, InventoryValuationCalculator.VALUE_SCALE, RoundingMode.HALF_EVEN)
                    }
                val adjustmentToReverse = cumulativeAdjustment(cumulativeQuantity)
                    .subtract(cumulativeAdjustment(previousQuantity))
                cogsDelta = adjustmentToReverse.negate()
                reversalStatus = originalValuation.valuationStatus
            } else {
                cogsDelta = BigDecimal.valueOf(reversal.adjustmentAmount)
                reversalStatus = "NEEDS_REVIEW"
            }
            val current = getInventoryValuationSnapshot(product.id, movement.newStock).state
            val reversalPosting = InventoryValuationCalculator.Posting(
                quantityDelta = BigDecimal.ZERO,
                valueDelta = BigDecimal.ZERO,
                costOfGoodsSoldDelta = cogsDelta,
                otherExpenseDelta = BigDecimal.ZERO,
                resultingQuantity = current.quantity,
                resultingValue = current.value
            )
            appendInventoryValuationEntry(
                idempotencyKey = "fifo-reversal:${reversal.id}",
                productId = product.id,
                entryType = "FIFO_COGS_REVERSAL",
                posting = reversalPosting,
                valuationStatus = reversalStatus,
                createdAt = invoice.timestamp,
                documentDateShamsi = invoice.dateShamsi,
                sourceInvoiceId = invoice.id,
                sourceInvoiceItemId = item.id,
                reversesEntryId = originalValuation?.id
            )
        }
        return mainEntry
    }

    private suspend fun postPurchaseReturnValuation(
        invoice: Invoice,
        item: InvoiceItem,
        product: Product,
        movement: StockMovement
    ): InventoryValuationEntry {
        val sourceInvoiceId = invoice.sourceInvoiceId
            ?: throw IllegalArgumentException("فاکتور خرید مبدأ برای برگشت خرید مشخص نشده است.")
        val sourceItemId = item.sourceInvoiceItemId
            ?: throw IllegalArgumentException("ردیف خرید مبدأ برای برگشت خرید مشخص نشده است.")
        val sourcePurchaseItem = invoiceDao.getItemsForInvoiceDirect(sourceInvoiceId)
            .firstOrNull { it.id == sourceItemId }
            ?: throw IllegalArgumentException("ردیف خرید مبدأ برای برگشت یافت نشد.")
        val sourcePurchaseEntry = database.inventoryValuationDao()
            .getForSourceInvoiceDirect(sourceInvoiceId)
            .firstOrNull { it.sourceInvoiceItemId == sourceItemId && it.entryType == "PURCHASE_RECEIPT" }
        if (sourcePurchaseEntry != null) {
            require(invoice.timestamp >= sourcePurchaseEntry.createdAt) {
                "تاریخ برگشت خرید نمی‌تواند پیش از رویداد خرید اصلی باشد."
            }
        }
        val returnedQuantity = BigDecimal.valueOf(movement.quantity).negate()
        val historicalUnitCost = sourcePurchaseItem.purchaseUnitCostExact?.toBigDecimal()
            ?: BigDecimal.valueOf(
                sourcePurchaseItem.purchaseUnitCost ?: item.purchaseUnitCost ?: product.purchasePrice
            )
        val historicalReturnedCost = historicalUnitCost.multiply(returnedQuantity)
        val snapshot = getInventoryValuationSnapshot(product.id, movement.previousStock)
        val posting = InventoryValuationCalculator.purchaseReturn(
            state = snapshot.state,
            returnedQuantity = returnedQuantity,
            historicalReturnedCost = historicalReturnedCost
        ).copy(resultingQuantity = BigDecimal.valueOf(movement.newStock))
        val status = when {
            sourcePurchaseEntry == null -> "NEEDS_REVIEW"
            sourcePurchaseEntry.valuationStatus == "NEEDS_REVIEW" -> "NEEDS_REVIEW"
            sourcePurchaseItem.costSnapshotStatus != "VERIFIED" -> "ESTIMATED"
            else -> "VERIFIED"
        }
        return appendInventoryValuationEntry(
            idempotencyKey = "stock-movement:${movement.id}",
            productId = product.id,
            entryType = "PURCHASE_RETURN",
            posting = posting,
            valuationStatus = status,
            createdAt = invoice.timestamp,
            documentDateShamsi = invoice.dateShamsi,
            movement = movement,
            sourceInvoiceId = invoice.id,
            sourceInvoiceItemId = item.id,
            reversesEntryId = sourcePurchaseEntry?.id
        )
    }

    private suspend fun applyFinalizedInvoiceEffects(
        invoice: Invoice,
        items: List<InvoiceItem>,
        payments: List<InvoicePayment>,
        preservedClearedChequeIds: Set<Long> = emptySet(),
        preserveInventoryEffects: Boolean = false,
        allowReceiptOnlySale: Boolean = false
    ) {
        val isSale = invoice.type == "فروش"
        val isPurchase = invoice.type == "خرید"
        val isReturnSale = invoice.type == "برگشت_فروش"
        val isReturnPurchase = invoice.type == "برگشت_خرید"
        // Return invoices reverse settlement direction: sales returns pay customers;
        // purchase returns receive funds or cheques back from suppliers.
        val isIncomingSettlement = isSale || isReturnPurchase
        val isReceiptOnlySale = isSale && allowReceiptOnlySale && items.isEmpty() && payments.isNotEmpty()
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
            require(payments.filter {
                it.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)
            }.all { it.bankAccountId != null }) {
                "برای هر پرداخت نقدی، کارتخوان یا حواله، حساب صندوق یا بانک باید مشخص باشد."
            }
            val paymentsTotal = sumLongExact(payments.map { it.amount }, "پرداخت‌های فاکتور")
            require(paymentsTotal == invoice.paidAmount) {
                "مجموع روش‌های پرداخت ($paymentsTotal) با مبلغ پرداخت‌شده فاکتور (${invoice.paidAmount}) برابر نیست."
            }
        }

        // 1. Update Inventory only when the stock-affecting fields changed.
        if (!preserveInventoryEffects) {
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
                val calculatedNewStock = product.currentStock + stockDelta
                require(calculatedNewStock.isFinite()) { "موجودی جدید کالا از محدوده عددی معتبر خارج است." }
                val newStock = if (isReturnPurchase && kotlin.math.abs(calculatedNewStock) <= 1e-8) {
                    0.0
                } else calculatedNewStock
                if (isReturnPurchase) {
                    require(newStock >= 0.0) {
                        "مقدار برگشت خرید از موجودی فیزیکی قابل‌برگشت بیشتر است؛ ابتدا کالا را تأمین یا مقدار برگشت را اصلاح کنید."
                    }
                }
                val appliedStockDelta =
                    if (isReturnPurchase && newStock != calculatedNewStock) newStock - product.currentStock
                    else stockDelta
                val snapshotUnitCost = item.purchaseUnitCost ?: product.purchasePrice
                val inventoryUnitCost = if (isReturnSale) {
                    calculateSalesReturnInventoryUnitCost(item, snapshotUnitCost)
                } else snapshotUnitCost
                val newAverageCost = when {
                    stockDelta > 0.0 -> calculateMovingAverageCost(
                        previousStock = product.currentStock,
                        previousAverageCost = product.purchasePrice,
                        incomingQuantity = stockDelta,
                        incomingUnitCost = inventoryUnitCost
                    )
                    isReturnPurchase -> calculateMovingAverageCostAfterPurchaseReturn(
                        previousStock = product.currentStock,
                        previousAverageCost = product.purchasePrice,
                        returnedQuantity = item.quantity,
                        returnedUnitCost = inventoryUnitCost
                    )
                    else -> product.purchasePrice
                }
                productDao.updateStockAndPurchasePrice(product.id, newStock, newAverageCost)

                val movementType = when {
                    isSale -> "خروج_فروش"
                    isPurchase -> "ورود_خرید"
                    isReturnSale -> "برگشت_فروش"
                    isReturnPurchase -> "برگشت_خرید"
                    else -> "تغییر_فاکتور"
                }

                val stockMovement = StockMovement(
                    productId = product.id,
                    productName = product.name,
                    type = movementType,
                    quantity = appliedStockDelta,
                    previousStock = product.currentStock,
                    newStock = newStock,
                    unitPrice = inventoryUnitCost,
                    previousPurchaseUnitCost = product.purchasePrice,
                    newPurchaseUnitCost = newAverageCost,
                    referenceInvoiceNumber = invoice.invoiceNumber,
                    reason = "ثبت در فاکتور شماره ${invoice.invoiceNumber}",
                    timestamp = invoice.timestamp,
                    dateShamsi = invoice.dateShamsi
                )
                val stockMovementId = stockDao.insertMovement(stockMovement)
                val persistedMovement = stockMovement.copy(id = stockMovementId)
                val sourceLayerBeforeReturn = if (isReturnSale && item.sourceInvoiceItemId != null) {
                    database.negativeStockCostDao()
                        .getShortageLayerForSourceItem(item.sourceInvoiceItemId)
                } else null

                // Cost-ledger rows and the valuation journal are committed together
                // with this stock movement and the invoice rows.
                val fifoAllocations = when {
                    isPurchase -> allocatePurchaseToNegativeStockShortages(
                        invoice, item, product, inventoryUnitCost
                    )
                    else -> emptyList()
                }
                val fifoReversals = when {
                    isReturnSale -> applySalesReturnToNegativeStockShortage(invoice, item)
                    else -> emptyList()
                }
                when {
                    isSale -> recordNegativeStockShortage(invoice, item, product, inventoryUnitCost)
                    isReturnPurchase && item.sourceInvoiceItemId != null -> {
                        require(
                            database.negativeStockCostDao()
                                .getEntriesForPurchaseItem(item.sourceInvoiceItemId).isEmpty()
                        ) {
                            "این خرید قبلاً برای پوشش کسری موجودی استفاده شده است؛ برگشت خرید تا زمان بازسازی زنجیره بهای تمام‌شده مجاز نیست."
                        }
                    }
                }

                when {
                    isSale -> postSaleValuation(invoice, item, product, persistedMovement)
                    isPurchase -> postPurchaseValuation(
                        invoice, item, product, persistedMovement, fifoAllocations
                    )
                    isReturnSale -> postSalesReturnValuation(
                        invoice, item, product, persistedMovement, sourceLayerBeforeReturn, fifoReversals
                    )
                    isReturnPurchase -> postPurchaseReturnValuation(
                        invoice, item, product, persistedMovement
                    )
                }
            }
        }
        }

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
            adjustCustomerBalanceChecked(invoice.customerId, balanceDelta)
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
                            adjustAccountBalanceChecked(accId, delta)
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
                            adjustAccountBalanceChecked(accId, delta)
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
                            adjustAccountBalanceChecked(accId, delta)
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
                        transactionDao.insertTransaction(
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
                    }
                }
            }
        } else if (invoice.paidAmount > 0) {
            // Legacy single-payment invoices do not carry a cheque identity or cheque
            // lifecycle metadata. Never post CHEQUE/RECEIVED_CHEQUE through this cash fallback.
            require(invoice.paymentMethod !in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE)) {
                "برای ثبت پرداخت چکی، ردیف پرداخت با مشخصات کامل چک الزامی است؛ ثبت تک‌پرداختی بدون شناسه چک مجاز نیست."
            }
            require(invoice.paymentMethod in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
                "روش پرداخت فاکتور قدیمی معتبر نیست؛ روش تسویه باید پیش از ثبت مالی تطبیق داده شود."
            }
            val legacyAccountId = requireNotNull(invoice.bankAccountId) {
                "برای تسویه تک‌پرداختی نقدی، کارتخوان یا حواله، حساب صندوق یا بانک باید مشخص باشد."
            }
            val legacyAccount = accountAndSettingsDao.getAccountByIdDirect(legacyAccountId)
                ?: throw IllegalArgumentException("حساب مالی ثبت‌شده در تسویه قدیمی یافت نشد.")
            require(legacyAccount.isActive) {
                "حساب مالی غیرفعال است؛ برای ثبت تسویه فاکتور قدیمی ابتدا حساب را فعال کنید."
            }
            // Fallback for single payment mode (backward compatibility)
            val txType = settlementTransactionType
            val accountTitle = legacyAccount.title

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
                val accDelta = if (isIncomingSettlement) invoice.paidAmount else -invoice.paidAmount
                adjustAccountBalanceChecked(accId, accDelta)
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

    /**
     * Preserves an invoice-linked financial event by appending exactly one linked
     * reversal row. The original transaction is never edited or deleted.
     *
     * Balance changes remain owned by the surrounding invoice/cheque workflow;
     * this method records the matching history event only, in the same Room transaction.
     */
    private suspend fun appendInvoiceTransactionReversal(
        original: FinancialTransaction,
        invoice: Invoice,
        reason: String
    ): Long {
        require(original.id > 0L && original.reversalOfTransactionId == null) {
            "تراکنش مبدأ برای ثبت برگشت مالی معتبر نیست."
        }
        val persisted = transactionDao.getTransactionByIdDirect(original.id)
            ?: throw IllegalStateException("تراکنش اصلی یافت نشد؛ برگشت مالی ثبت نشد.")
        require(persisted == original) {
            "اطلاعات تراکنش اصلی تغییر کرده است؛ برای حفظ سوابق، برگشت مالی متوقف شد."
        }

        val reversalType = when (original.type) {
            "دریافت_از_مشتری" -> "برگشت_دریافت_از_مشتری"
            "دریافت_از_تأمین_کننده" -> "برگشت_دریافت_از_تأمین_کننده"
            "پرداخت_به_تأمین_کننده" -> "برگشت_پرداخت_به_تأمین_کننده"
            "پرداخت_به_مشتری" -> "برگشت_پرداخت_به_مشتری"
            "دریافت_چک_از_مشتری" -> "ابطال_دریافت_چک_از_مشتری"
            "تسویه_فاکتور" -> when (invoice.type) {
                "فروش" -> "برگشت_دریافت_از_مشتری"
                "برگشت_خرید" -> "برگشت_دریافت_از_تأمین_کننده"
                "خرید" -> "برگشت_پرداخت_به_تأمین_کننده"
                "برگشت_فروش" -> "برگشت_پرداخت_به_مشتری"
                else -> throw IllegalStateException(
                    "نوع فاکتور برای تعیین اثر برگشت تراکنش مشخص نیست؛ عملیات متوقف شد."
                )
            }
            else -> throw IllegalStateException(
                "برای نوع تراکنش «${original.type}» الگوی برگشت قطعی تعریف نشده است؛ عملیات متوقف شد."
            )
        }

        val existingReversal = transactionDao.getReversalForTransactionDirect(original.id)
        if (existingReversal != null) {
            require(
                existingReversal.type == reversalType &&
                    existingReversal.amount == original.amount &&
                    existingReversal.referenceInvoiceNumber == original.referenceInvoiceNumber &&
                    existingReversal.bankAccountId == original.bankAccountId &&
                    existingReversal.bankAccountName == original.bankAccountName &&
                    existingReversal.toBankAccountId == original.toBankAccountId &&
                    existingReversal.customerId == original.customerId &&
                    existingReversal.customerName == original.customerName &&
                    existingReversal.paymentMethod == original.paymentMethod &&
                    existingReversal.trackingNumber == original.trackingNumber &&
                    existingReversal.invoicePaymentId == null &&
                    existingReversal.reversalOfTransactionId == original.id
            ) {
                "برای این تراکنش قبلاً برگشت مالی ناسازگاری ثبت شده است؛ عملیات متوقف شد."
            }
            return existingReversal.id
        }

        val today = PersianDateHelper.getTodayPersianString()
        val reversalId = transactionDao.insertTransaction(
            original.copy(
                id = 0L,
                type = reversalType,
                category = "برگشت رویداد مالی",
                description = "برگشت تراکنش اصلی شماره ${original.id}؛ علت: $reason",
                timestamp = System.currentTimeMillis(),
                dateShamsi = today,
                invoicePaymentId = null,
                reversalOfTransactionId = original.id
            )
        )
        insertAuditInCurrentTransaction(
            action = "ثبت برگشت تراکنش مالی",
            entityType = "تراکنش مالی",
            entityId = reversalId,
            description = "تراکنش شماره ${original.id} در فاکتور ${invoice.invoiceNumber} بدون حذف سابقه اصلی برگشت داده شد: $reason",
            dateShamsi = today
        )
        return reversalId
    }

    private suspend fun reverseInventoryValuationEntriesForInvoice(invoice: Invoice) {
        val dao = database.inventoryValuationDao()
        val allEntries = dao.getAllDirect()
        val alreadyReversedIds = allEntries.asSequence()
            .filter { it.entryType == "INVOICE_EFFECT_REVERSAL" }
            .mapNotNull { it.reversesEntryId }
            .toSet()
        val activeInvoiceEntries = allEntries.filter { entry ->
            entry.sourceInvoiceId == invoice.id &&
                entry.entryType != "INVOICE_EFFECT_REVERSAL" &&
                entry.id !in alreadyReversedIds
        }
        if (activeInvoiceEntries.isEmpty()) return

        activeInvoiceEntries.groupBy { it.productId }.forEach { (productId, productEntries) ->
            val latestForProduct = allEntries
                .asSequence()
                .filter { it.productId == productId }
                .maxByOrNull { it.id }
            val latestInvoiceEntry = productEntries.maxBy { it.id }
            val reversalCreatedAt = maxOf(
                System.currentTimeMillis(),
                productEntries.maxOf { it.createdAt }
            )
            require(latestForProduct?.id == latestInvoiceEntry.id) {
                "برای کالای این فاکتور رویداد ارزش‌گذاری جدیدتری وجود دارد؛ بازپخش امن تاریخچه ممکن نیست."
            }
            for (original in productEntries.sortedByDescending { it.id }) {
                val sourceItemId = original.sourceInvoiceItemId
                    ?: throw IllegalStateException("شناسه ردیف مبدأ در دفتر ارزش‌گذاری موجود نیست؛ اصلاح متوقف شد.")
                val posting = InventoryValuationCalculator.Posting(
                    quantityDelta = original.quantityDelta.toBigDecimal().negate(),
                    valueDelta = original.valueDelta.toBigDecimal().negate(),
                    costOfGoodsSoldDelta = original.costOfGoodsSoldDelta.toBigDecimal().negate(),
                    otherExpenseDelta = original.otherExpenseDelta.toBigDecimal().negate(),
                    resultingQuantity = original.resultingQuantity.toBigDecimal().subtract(original.quantityDelta.toBigDecimal()),
                    resultingValue = original.resultingValue.toBigDecimal().subtract(original.valueDelta.toBigDecimal())
                )
                appendInventoryValuationEntry(
                    idempotencyKey = "invoice-effect-reversal:${invoice.id}:${original.id}",
                    productId = productId,
                    entryType = "INVOICE_EFFECT_REVERSAL",
                    posting = posting,
                    valuationStatus = original.valuationStatus,
                    createdAt = reversalCreatedAt,
                    documentDateShamsi = PersianDateHelper.getTodayPersianString(),
                    sourceInvoiceId = invoice.id,
                    sourceInvoiceItemId = sourceItemId,
                    reversesEntryId = original.id
                )
            }
        }
    }

    private suspend fun reverseFinalizedInvoiceEffects(
        invoice: Invoice,
        isCancel: Boolean = false,
        preservedChequeIds: Set<Long> = emptySet(),
        preserveInventoryEffects: Boolean = false,
        archiveInvoiceItems: Boolean = false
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
        val costLedger = database.negativeStockCostDao()
        val hasCostLedgerDependencies =
            costLedger.getShortageLayersForSourceInvoice(invoice.id).isNotEmpty() ||
                costLedger.getEntriesForSourceInvoice(invoice.id).isNotEmpty() ||
                costLedger.getEntriesForPurchaseInvoice(invoice.id).isNotEmpty() ||
                costLedger.getEntriesForReturnInvoice(invoice.id).isNotEmpty() ||
                items.any { item ->
                    costLedger.getEntriesForSourceSaleItem(item.id).isNotEmpty() ||
                        costLedger.getEntriesForPurchaseItem(item.id).isNotEmpty()
                }
        require(!hasCostLedgerDependencies || (preserveInventoryEffects && !isCancel)) {
            "این فاکتور به دفتر بهای کسری موجودی وابستگی دارد؛ تا زمان پیاده‌سازی بازپخش کامل زنجیره هزینه، تغییر اقلام یا ابطال آن مجاز نیست. فقط ویرایش اطلاعات غیرانبارداری با حفظ کامل اقلام و اثر موجودی امکان‌پذیر است."
        }
        val isSale = invoice.type == "فروش"
        val isPurchase = invoice.type == "خرید"
        val isReturnSale = invoice.type == "برگشت_فروش"
        val isReturnPurchase = invoice.type == "برگشت_خرید"
        val isIncomingSettlement = isSale || isReturnPurchase

        // Reverse inventory history only if stock-affecting fields changed.
        if (!preserveInventoryEffects) {
            ensureNoLaterInventoryMovementsForInvoice(invoice, items)
            val activeInventoryMovements = getActiveStockMovementsForInvoice(invoice)
            val previousAverageCosts = getPreviousAverageCostsForInvoice(invoice, activeInventoryMovements)
            val goodsProductIds = items.mapNotNull { item ->
                productDao.getProductByIdDirect(item.productId)
                    ?.takeIf { !it.isService }
                    ?.id
            }.toSet()
            require(previousAverageCosts.keys.containsAll(goodsProductIds)) {
                "تصویر بهای تمام‌شده یکی از کالاهای این فاکتور موجود نیست؛ اصلاح امن انجام نشد."
            }
            // Reverse the movement quantity actually persisted, not the requested
            // invoice quantity. This matters when an allowed floating-point tolerance
            // normalized a purchase return to an exact zero stock balance.
            val reverseDeltaByProduct = activeInventoryMovements
                .groupBy { it.productId }
                .mapValues { (_, movements) ->
                    val recordedDelta = movements.fold(BigDecimal.ZERO) { total, movement ->
                        total.add(BigDecimal.valueOf(movement.quantity))
                    }
                    val reverseDelta = recordedDelta.negate().toDouble()
                    require(reverseDelta.isFinite()) {
                        "مقدار گردش انبار برای اصلاح فاکتور از محدوده معتبر خارج است."
                    }
                    reverseDelta
                }
            val reversedProductIds = mutableSetOf<Long>()

            // 1. Reverse Inventory Changes
            for (item in items) {
            val product = productDao.getProductByIdDirect(item.productId)
            if (product != null && !product.isService) {
                val reverseDelta = if (reversedProductIds.add(product.id)) {
                    reverseDeltaByProduct[product.id]
                        ?: throw IllegalStateException("گردش انبار متناظر با فاکتور برای کالا یافت نشد؛ اصلاح متوقف شد.")
                } else 0.0
                val newStock = product.currentStock + reverseDelta
                require(newStock.isFinite()) { "موجودی جدید کالا هنگام اصلاح فاکتور از محدوده عددی معتبر خارج است." }
                val inventoryUnitCost = item.purchaseUnitCost ?: product.purchasePrice
                // Restore the exact pre-invoice average snapshot. Reconstructing it
                // from the rounded current average would introduce rounding drift.
                val newAverageCost = previousAverageCosts[product.id] ?: product.purchasePrice
                productDao.updateStockAndPurchasePrice(product.id, newStock, newAverageCost)

                stockDao.insertMovement(
                    StockMovement(
                        productId = product.id,
                        productName = product.name,
                        type = if (isCancel) "ابطال_فاکتور" else "اصلاح_فاکتور",
                        quantity = reverseDelta,
                        previousStock = product.currentStock,
                        newStock = newStock,
                        unitPrice = inventoryUnitCost,
                        previousPurchaseUnitCost = product.purchasePrice,
                        newPurchaseUnitCost = newAverageCost,
                        referenceInvoiceNumber = invoice.invoiceNumber,
                        reason = if (isCancel) "ابطال فاکتور شماره ${invoice.invoiceNumber}" else "اصلاح قبل از ویرایش فاکتور ${invoice.invoiceNumber}",
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = PersianDateHelper.getTodayPersianString()
                    )
                )
            }
        }
            reverseInventoryValuationEntriesForInvoice(invoice)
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
            adjustCustomerBalanceChecked(invoice.customerId, -originalDelta)
        }

        // 3. Reverse bank/cash effects exactly once
        val payments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
        if (payments.isEmpty() && invoice.paidAmount > 0 && invoice.bankAccountId != null) {
            val accDelta = if (isIncomingSettlement) -invoice.paidAmount else invoice.paidAmount
            adjustAccountBalanceChecked(invoice.bankAccountId, accDelta)
        }

        for (pay in payments) {
            if (pay.bankAccountId != null && (pay.method == "نقدی" || pay.method == "کارتخوان" || pay.method == "حواله_بانکی")) {
                val delta = if (isIncomingSettlement) -pay.amount else pay.amount
                adjustAccountBalanceChecked(pay.bankAccountId, delta)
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
            if (ch.status == ChequeStatus.CLEARED && ch.depositedBankAccountId != null) {
                val reverseDelta = if (ch.type == ChequeType.RECEIVABLE) -ch.amount else ch.amount
                adjustAccountBalanceChecked(ch.depositedBankAccountId, reverseDelta)
            }
            if (ch.chequeBookId != null) {
                chequeBookDao.decrementUsedLeaves(ch.chequeBookId)
            }
            chequeDao.deleteCheque(ch)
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
            // Reversal rows are immutable history too; never reverse a reversal.
            if (tx.reversalOfTransactionId != null) continue
            val isHistoricalChequeTransaction =
                tx.paymentMethod == PaymentMethod.CHEQUE && tx.trackingNumber in chequeNumbersToKeep
            if (!isHistoricalChequeTransaction) {
                appendInvoiceTransactionReversal(
                    original = tx,
                    invoice = invoice,
                    reason = if (isCancel) "ابطال فاکتور" else "ویرایش فاکتور"
                )
            }
        }
        // Editing replaces the old detail rows with the user's revised rows.
        // Cancellation is different: keep invoice items and payment rows as an immutable
        // historical record for customer statements and invoice review.
        if (!isCancel) {
            val hasValuationHistory =
                database.inventoryValuationDao().getForSourceInvoiceDirect(invoice.id).isNotEmpty()
            when {
                archiveInvoiceItems && hasValuationHistory -> {
                    val archivedCount = invoiceDao.archiveCurrentItemsForInvoice(invoice.id)
                    require(archivedCount == items.size) {
                        "نسخه فعال ردیف‌های فاکتور هنگام بایگانی تغییر کرده است؛ ویرایش متوقف شد."
                    }
                }
                !preserveInventoryEffects ->
                    invoiceDao.deleteItemsForInvoice(invoice.id)
            }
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
        val voidedLeaves = parseVoidedChequeBookLeaves(book.voidedLeafNumbers)
        require(voidedLeaves.all { it in book.startNumber..book.endNumber }) {
            "سوابق برگ‌های باطل‌شده خارج از محدوده دسته‌چک است؛ ثبت چک متوقف شد."
        }
        require(leafNum !in voidedLeaves) { "این برگ از دسته‌چک قبلاً باطل شده و قابل صدور نیست." }
        val duplicateByNumber = chequeDao.getAllChequesDirect().any {
            it.chequeBookId == bookId &&
                it.id != cheque.id &&
                PersianDateHelper.toEnglishDigits(it.chequeNumber).trim().toLongOrNull() == leafNum
        }
        require(!duplicateByNumber) { "این شماره برگ قبلاً از همین دسته‌چک ثبت شده است." }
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


    /**
     * Receiving a standalone cheque from a known customer settles that customer's
     * receivable immediately, just like an invoice cheque. Bank balance changes only
     * when the cheque clears. Invoice-owned cheques are excluded because their invoice
     * settlement has already applied the party-balance effect.
     */
    private fun standaloneChequeReceiptCategory(chequeId: Long): String =
        "دریافت چک مستقل از مشتری (شناسه چک: $chequeId)"

    private suspend fun hasStandaloneReceivableChequeReceipt(cheque: Cheque): Boolean {
        if (cheque.id <= 0L) return false
        val expectedCategory = standaloneChequeReceiptCategory(cheque.id)
        return transactionDao.getAllTransactionsDirect().any {
            it.type == "دریافت_چک_از_مشتری" &&
                it.customerId == cheque.customerId &&
                it.trackingNumber == cheque.chequeNumber &&
                it.category == expectedCategory
        }
    }

    private suspend fun postStandaloneReceivableChequeReceipt(cheque: Cheque) {
        if (cheque.type != ChequeType.RECEIVABLE ||
            cheque.invoiceId != null ||
            cheque.invoiceNumber.isNotBlank()
        ) return
        val customerId = cheque.customerId ?: return
        if (hasStandaloneReceivableChequeReceipt(cheque)) return
        val customer = customerDao.getCustomerByIdDirect(customerId)
            ?: throw IllegalStateException("مشتری متصل به چک مستقل یافت نشد؛ ثبت دریافت متوقف شد.")
        require(customer.type == "مشتری" || customer.type == "هر دو") {
            "طرف حساب متصل به چک دریافتی مشتری معتبر نیست."
        }
        adjustCustomerBalanceChecked(customerId, -cheque.amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "دریافت_چک_از_مشتری",
                amount = cheque.amount,
                customerId = customerId,
                customerName = customer.name,
                category = standaloneChequeReceiptCategory(cheque.id),
                paymentMethod = PaymentMethod.CHEQUE,
                trackingNumber = cheque.chequeNumber,
                description = "دریافت چک شماره ${cheque.chequeNumber} از مشتری ${customer.name}؛ وصول بانکی هنوز ثبت نشده است.",
                timestamp = System.currentTimeMillis(),
                dateShamsi = cheque.dateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }
            )
        )
    }

    suspend fun saveCheque(cheque: Cheque): Long = database.withTransaction {
        require(cheque.amount > 0L) { "مبلغ چک باید بزرگتر از صفر باشد." }
        require(cheque.chequeNumber.isNotBlank()) { "شماره یا شناسه صیادی چک الزامی است." }
        val validatedCheque = cheque.copy(
            dueDateShamsi = normalizeAndValidateChequeDate(cheque.dueDateShamsi)
        )
        validatedCheque.customerId?.let { customerId ->
            val linkedParty = customerDao.getCustomerByIdDirect(customerId)
                ?: throw IllegalArgumentException("طرف حساب مرتبط با چک یافت نشد.")
            val allowedPartyTypes = if (validatedCheque.type == ChequeType.RECEIVABLE) {
                setOf("مشتری", "هر دو")
            } else {
                setOf("تأمین‌کننده", "هر دو")
            }
            require(linkedParty.type in allowedPartyTypes) {
                if (validatedCheque.type == ChequeType.RECEIVABLE) {
                    "چک دریافتی فقط می‌تواند به مشتری یا طرف حساب دوگانه متصل شود."
                } else {
                    "چک پرداختی فقط می‌تواند به تأمین‌کننده یا طرف حساب دوگانه متصل شود."
                }
            }
        }
        val savedId = if (validatedCheque.id == 0L) {
            require(validatedCheque.status == ChequeStatus.PENDING) {
                "چک جدید فقط با وضعیت «در انتظار وصول» قابل ثبت است."
            }
            if (validatedCheque.chequeBookId != null) {
                validateAndConsumeChequeBookLeaf(validatedCheque)
            }
            val insertedId = chequeDao.insertCheque(validatedCheque)
            postStandaloneReceivableChequeReceipt(validatedCheque.copy(id = insertedId))
            insertedId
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
                (existing.customerId == validatedCheque.customerId ||
                    (existing.customerId == null &&
                        validatedCheque.customerId != null &&
                        existing.status == ChequeStatus.PENDING &&
                        existing.invoiceId == null &&
                        existing.invoiceNumber.isBlank())) &&
                existing.depositedBankAccountId == validatedCheque.depositedBankAccountId
            ) {
                "مشخصات مالی و هویتی چک پس از ثبت قابل ویرایش نیست؛ فقط اتصال اولیه چک مستقلِ در انتظار وصول به طرف حساب مجاز است."
            }
            chequeDao.updateCheque(validatedCheque)
            if (existing.customerId == null && validatedCheque.customerId != null) {
                postStandaloneReceivableChequeReceipt(validatedCheque)
            }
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
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "هزینه",
                amount = cheque.amount,
                category = expenseCategory,
                paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
                trackingNumber = cheque.chequeNumber,
                description = "پرداخت هزینه $expenseCategory با چک دریافتی شماره ${cheque.chequeNumber}" +
                    if (detail.isNotBlank()) " | $detail" else "",
                timestamp = System.currentTimeMillis(),
                dateShamsi = validatedDate
            )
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
        transactionDao.insertTransaction(
            FinancialTransaction(
                type = "واگذاری_چک_دریافتی",
                amount = current.amount,
                customerId = current.customerId,
                customerName = current.drawerName.ifBlank { current.customerName },
                category = "ثبت واگذاری فیزیکی چک",
                paymentMethod = PaymentMethod.RECEIVED_CHEQUE,
                trackingNumber = current.chequeNumber,
                referenceInvoiceNumber = current.invoiceNumber,
                description = "چک دریافتی شماره ${current.chequeNumber} به ${recipientName.trim()} واگذار شد؛ این ثبت به‌تنهایی مانده تأمین‌کننده یا هزینه را تغییر نمی‌دهد." +
                    notes.trim().takeIf { it.isNotBlank() }?.let { " | $it" }.orEmpty(),
                timestamp = System.currentTimeMillis(),
                dateShamsi = validatedTransferDate
            )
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
        require(
            !(current.type == ChequeType.RECEIVABLE &&
                current.customerId != null &&
                current.invoiceId == null &&
                current.invoiceNumber.isBlank())
        ) {
            "چک مستقل متصل به مشتری را حذف مستقیم نکنید؛ برای بازگرداندن مانده مشتری، از مسیر ابطال یا برگشت چک استفاده کنید."
        }
        removeChequePaymentFromInvoice(current)
        if (current.chequeBookId != null) {
            chequeBookDao.decrementUsedLeaves(current.chequeBookId)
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
                val linkedTransactions = transactionDao.getTransactionsByInvoicePaymentIdDirect(payment.id)
                require(linkedTransactions.size <= 1) {
                    "بیش از یک گردش مالی فعال به این پرداخت متصل است؛ حذف چک متوقف شد تا سابقه مالی مبهم نشود."
                }
                val linkedTransaction = linkedTransactions.singleOrNull()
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
                transactionToDelete?.let {
                    appendInvoiceTransactionReversal(
                        original = it,
                        invoice = invoice,
                        reason = "حذف پرداخت چک شماره ${cheque.chequeNumber} از فاکتور"
                    )
                }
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
                adjustCustomerBalanceChecked(invoice.customerId, reverseCustomerDelta)
            }
            val remainingPayments = invoiceDao.getPaymentsForInvoiceDirect(invoice.id)
            val totalPaid = sumLongExact(remainingPayments.map { it.amount }, "پرداخت‌های باقی‌مانده فاکتور")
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
        val standaloneCustomerReceipt = if (
            cheque.type == ChequeType.RECEIVABLE &&
            cheque.invoiceId == null &&
            cheque.invoiceNumber.isBlank() &&
            cheque.customerId != null
        ) {
            transactionDao.getAllTransactionsDirect().filter {
                it.type == "دریافت_چک_از_مشتری" &&
                    it.customerId == cheque.customerId &&
                    it.trackingNumber == cheque.chequeNumber &&
                    it.category == standaloneChequeReceiptCategory(cheque.id)
            }.also {
                require(it.size <= 1) {
                    "چند رسید مستقل برای این چک ثبت شده است؛ برگشت متوقف شد."
                }
                it.singleOrNull()?.let { original ->
                    require(transactionDao.getReversalForTransactionDirect(original.id) == null) {
                        "رسید مستقل این چک قبلاً برگشت خورده است؛ عملیات متوقف شد."
                    }
                }
            }.singleOrNull()
        } else null

        val clearedStandaloneReceipt = if (
            cheque.type == ChequeType.RECEIVABLE &&
            cheque.invoiceId == null &&
            cheque.invoiceNumber.isBlank() &&
            cheque.customerId != null
        ) {
            transactionDao.getAllTransactionsDirect().filter {
                it.type == "وصول_چک_دریافتی" &&
                    it.trackingNumber == cheque.chequeNumber &&
                    it.customerId == cheque.customerId &&
                    it.bankAccountId == accountId
            }.also {
                require(it.size <= 1) {
                    "چند رویداد وصول بانکی برای این چک ثبت شده است؛ برگشت متوقف شد."
                }
                it.singleOrNull()?.let { original ->
                    require(transactionDao.getReversalForTransactionDirect(original.id) == null) {
                        "رویداد وصول بانکی این چک قبلاً برگشت خورده است؛ عملیات متوقف شد."
                    }
                }
            }.singleOrNull()
        } else null

        adjustAccountBalanceChecked(accountId, -cheque.amount)
        reverseStandaloneReceivableChequeReceipt(cheque)
        standaloneCustomerReceipt?.let { original ->
            transactionDao.insertTransaction(
                FinancialTransaction(
                    type = "برگشت_دریافت_چک_از_مشتری",
                    amount = cheque.amount,
                    reversalOfTransactionId = original.id,
                    customerId = cheque.customerId,
                    customerName = cheque.drawerName.ifBlank { cheque.customerName },
                    category = "برگشت رسید چک مستقل",
                    paymentMethod = PaymentMethod.CHEQUE,
                    trackingNumber = cheque.chequeNumber,
                    description = "${category}؛ برگشت اثر رسید چک مستقل شماره ${cheque.chequeNumber}: ${reason}",
                    timestamp = System.currentTimeMillis(),
                    dateShamsi = actionDateShamsi
                )
            )
        }
        transactionDao.insertTransaction(
            FinancialTransaction(
                // A bounced/refunded incoming cheque reverses a receipt; it is
                // a cash outflow, not an operating expense in the profit report.
                type = "برگشت_وصول_چک",
                amount = cheque.amount,
                reversalOfTransactionId = clearedStandaloneReceipt?.id,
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
        adjustAccountBalanceChecked(accountId, cheque.amount)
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


    /**
     * A pending cheque can be bounced, refunded or voided before it ever reaches the bank.
     * Removing its payment row reverses the customer/supplier balance, but there is no bank
     * reversal transaction in that case. Preserve a non-posting lifecycle event so invoice
     * statements still explain why the original cheque settlement disappeared.
     */
    private suspend fun recordPendingChequeLifecycleEvent(
        cheque: Cheque,
        newStatus: String,
        reason: String,
        actionDateShamsi: String
    ) {
        val standaloneReceipt = if (
            cheque.type == ChequeType.RECEIVABLE &&
            cheque.invoiceId == null &&
            cheque.invoiceNumber.isBlank() &&
            cheque.customerId != null
        ) {
            transactionDao.getAllTransactionsDirect().filter {
                it.type == "دریافت_چک_از_مشتری" &&
                    it.customerId == cheque.customerId &&
                    it.trackingNumber == cheque.chequeNumber &&
                    it.category == standaloneChequeReceiptCategory(cheque.id)
            }.also {
                require(it.size <= 1) {
                    "چند رسید مستقل برای این چک ثبت شده است؛ عملیات برگشت متوقف شد."
                }
                it.singleOrNull()?.let { original ->
                    require(transactionDao.getReversalForTransactionDirect(original.id) == null) {
                        "رسید مستقل این چک قبلاً برگشت خورده است؛ عملیات متوقف شد."
                    }
                }
            }.singleOrNull()
        } else null

        reverseStandaloneReceivableChequeReceipt(cheque)
        val eventType = when (newStatus) {
            ChequeStatus.BOUNCED -> "برگشت_چک_وصول_نشده"
            ChequeStatus.REFUNDED -> "استرداد_چک_وصول_نشده"
            ChequeStatus.VOIDED -> "ابطال_چک_وصول_نشده"
            else -> throw IllegalArgumentException("رویداد چرخه چک برای این وضعیت تعریف نشده است.")
        }
        val actionLabel = when (newStatus) {
            ChequeStatus.BOUNCED -> "برگشت"
            ChequeStatus.REFUNDED -> "استرداد"
            else -> "ابطال"
        }
        val explanation = listOf(
            "$actionLabel چک شماره ${cheque.chequeNumber} پیش از وصول بانکی ثبت شد",
            reason.trim().takeIf { it.isNotBlank() }
        ).filterNotNull().joinToString(": ")

        transactionDao.insertTransaction(
            FinancialTransaction(
                type = eventType,
                amount = cheque.amount,
                reversalOfTransactionId = standaloneReceipt?.id,
                customerId = cheque.customerId,
                customerName = cheque.drawerName.ifBlank { cheque.customerName },
                category = "رویداد غیرنقدی چرخه چک",
                paymentMethod = PaymentMethod.CHEQUE,
                referenceInvoiceNumber = cheque.invoiceNumber,
                trackingNumber = cheque.chequeNumber,
                description = explanation,
                timestamp = System.currentTimeMillis(),
                dateShamsi = actionDateShamsi
            )
        )
    }


    /**
     * A standalone receivable cheque is a customer receipt only when it has an
     * explicit customer link and no invoice/payment ownership. Invoice-linked cheques
     * already affect the party balance through invoice settlement and must never be
     * adjusted a second time here.
     */
    private suspend fun reverseStandaloneReceivableChequeReceipt(cheque: Cheque) {
        if (cheque.type != ChequeType.RECEIVABLE ||
            cheque.invoiceId != null ||
            cheque.invoiceNumber.isNotBlank()
        ) return
        val customerId = cheque.customerId ?: return
        if (!hasStandaloneReceivableChequeReceipt(cheque)) return
        val customer = customerDao.getCustomerByIdDirect(customerId)
            ?: throw IllegalStateException("مشتری متصل به چک مستقل یافت نشد؛ عملیات مالی متوقف شد.")
        require(customer.type == "مشتری" || customer.type == "هر دو") {
            "طرف حساب متصل به چک دریافتی دیگر مشتری معتبر نیست؛ عملیات متوقف شد."
        }
        adjustCustomerBalanceChecked(customerId, cheque.amount)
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
                val isStandaloneReceivableCheque = isReceivable &&
                    cheque.invoiceId == null &&
                    cheque.invoiceNumber.isBlank()
                val clearedTransactionType = when {
                    isStandaloneReceivableCheque && cheque.customerId != null -> "وصول_چک_دریافتی"
                    isReceivable && linkedInvoiceType == "برگشت_خرید" -> "دریافت_از_تأمین_کننده"
                    !isReceivable && linkedInvoiceType == "برگشت_فروش" -> "پرداخت_به_مشتری"
                    isReceivable -> "دریافت_از_مشتری"
                    else -> "پرداخت_به_تأمین_کننده"
                }

                if (isReceivable) {
                    // Ensure legacy standalone customer-linked cheques are posted once.
                    // New cheques already carry this receipt event from their save step.
                    postStandaloneReceivableChequeReceipt(cheque)
                    // چک دریافتی: موجودی بانک افزایش می‌یابد
                    adjustAccountBalanceChecked(accountId, cheque.amount)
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
                    adjustAccountBalanceChecked(accountId, -cheque.amount)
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
                        adjustAccountBalanceChecked(accountId, cheque.amount)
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
                if (cheque.status == ChequeStatus.PENDING) {
                    recordPendingChequeLifecycleEvent(
                        cheque = cheque,
                        newStatus = ChequeStatus.BOUNCED,
                        reason = reasonOrNotes,
                        actionDateShamsi = validatedActionDateShamsi
                    )
                }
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
                if (cheque.status == ChequeStatus.PENDING) {
                    recordPendingChequeLifecycleEvent(
                        cheque = cheque,
                        newStatus = ChequeStatus.REFUNDED,
                        reason = reasonOrNotes,
                        actionDateShamsi = validatedActionDateShamsi
                    )
                }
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
                if (cheque.status == ChequeStatus.PENDING) {
                    recordPendingChequeLifecycleEvent(
                        cheque = cheque,
                        newStatus = ChequeStatus.VOIDED,
                        reason = reasonOrNotes,
                        actionDateShamsi = validatedActionDateShamsi
                    )
                }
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
        when (type) {
            "ورود_دستی" -> require(quantityDelta > 0.0) {
                "مقدار ورود دستی باید مثبت باشد."
            }
            "خروج_دستی", "ضایعات" -> require(quantityDelta < 0.0) {
                "مقدار خروج یا ضایعات باید منفی باشد."
            }
        }
        val product = productDao.getProductByIdDirect(productId)
            ?: throw IllegalArgumentException("کالای موردنظر برای عملیات انبار یافت نشد.")
        require(!product.isService) { "برای خدمت، عملیات انبار قابل ثبت نیست." }
        require(product.currentStock.isFinite()) { "موجودی فعلی کالا معتبر نیست." }
        val openShortageLayers = database.negativeStockCostDao().getOpenShortageLayers(productId)
        require(openShortageLayers.isEmpty()) {
            "این کالا لایه کسری باز در دفتر FIFO دارد؛ اصلاح دستی موجودی تا زمان تطبیق کامل آن مجاز نیست."
        }
        require(product.currentStock >= -1e-8) {
            "موجودی کالا منفی است اما لایه FIFO متناظر ندارد؛ اصلاح دستی تا بازسازی سابقه کسری مجاز نیست."
        }
        val valuationSnapshot = getInventoryValuationSnapshot(productId, product.currentStock)
        val averageCostExact = if (valuationSnapshot.state.quantity.signum() > 0) {
            valuationSnapshot.state.value.divide(
                valuationSnapshot.state.quantity,
                InventoryValuationCalculator.VALUE_SCALE,
                RoundingMode.HALF_EVEN
            )
        } else BigDecimal.valueOf(product.purchasePrice)
        val newStock = product.currentStock + quantityDelta
        require(newStock.isFinite()) { "موجودی جدید کالا از محدوده عددی معتبر خارج است." }
        require(quantityDelta > 0.0 || newStock >= -1e-8) {
            "خروج دستی یا ضایعات نمی‌تواند موجودی انبار را منفی کند؛ برای فروشِ دارای کسری، فاکتور فروش را ثبت کنید."
        }
        val normalizedNewStock =
            if (quantityDelta < 0.0 && kotlin.math.abs(newStock) <= 1e-8) 0.0 else newStock
        // When floating-point tolerance closes a tiny negative remainder to zero,
        // record the quantity actually applied to stock rather than the oversized input.
        val appliedQuantityDelta =
            if (normalizedNewStock != newStock) normalizedNewStock - product.currentStock
            else quantityDelta
        require(appliedQuantityDelta != 0.0) {
            "مقدار عملیات در محدوده تلرانس عددی هیچ تغییری در موجودی ایجاد نمی‌کند؛ عملیات ثبت نشد."
        }

        // A write-off is a non-cash operating expense. Calculate it before changing
        // stock so invalid legacy costs or Long overflow abort the whole transaction.
        val writeOffExpenseAmount = if (type == "ضایعات") {
            require(product.purchasePrice >= 0L) {
                "بهای خرید کالا برای محاسبه هزینه ضایعات معتبر نیست؛ ابتدا بهای کالا را اصلاح کنید."
            }
            try {
                BigDecimal.valueOf(appliedQuantityDelta).negate()
                    .multiply(averageCostExact)
                    .setScale(0, RoundingMode.DOWN)
                    .longValueExact()
            } catch (_: ArithmeticException) {
                throw IllegalArgumentException("ارزش ضایعات از محدوده مبلغ قابل ثبت خارج است؛ عملیات انجام نشد.")
            }
        } else null

        val operationTimestamp = System.currentTimeMillis()
        val operationDateShamsi = PersianDateHelper.getTodayPersianString()
        productDao.updateStock(productId, normalizedNewStock)

        val stockMovement = StockMovement(
            productId = productId,
            productName = product.name,
            type = type,
            quantity = appliedQuantityDelta,
            previousStock = product.currentStock,
            newStock = normalizedNewStock,
            unitPrice = product.purchasePrice,
            previousPurchaseUnitCost = product.purchasePrice,
            newPurchaseUnitCost = product.purchasePrice,
            reason = reason,
            timestamp = operationTimestamp,
            dateShamsi = operationDateShamsi
        )
        val stockMovementId = stockDao.insertMovement(stockMovement)
        val calculationState = if (
            valuationSnapshot.state.quantity.signum() < 0 &&
            valuationSnapshot.state.quantity.abs() <= inventoryQuantityTolerance
        ) {
            valuationSnapshot.state.copy(quantity = BigDecimal.ZERO)
        } else valuationSnapshot.state
        val valuationPosting = InventoryValuationCalculator.manualAdjustment(
            state = calculationState,
            quantityDelta = BigDecimal.valueOf(appliedQuantityDelta),
            unitCost = if (appliedQuantityDelta > 0.0) {
                BigDecimal.valueOf(product.purchasePrice)
            } else averageCostExact,
            isWriteOff = type == "ضایعات"
        ).copy(resultingQuantity = BigDecimal.valueOf(normalizedNewStock))
        val valuationStatus = when (type) {
            "ورود_دستی" -> "ESTIMATED"
            "خروج_دستی" -> "NEEDS_REVIEW"
            else -> valuationSnapshot.latestEntry?.valuationStatus ?: "ESTIMATED"
        }
        appendInventoryValuationEntry(
            idempotencyKey = "stock-movement:$stockMovementId",
            productId = productId,
            entryType = when (type) {
                "ورود_دستی" -> "MANUAL_IN"
                "خروج_دستی" -> "MANUAL_OUT"
                else -> "WRITE_OFF"
            },
            posting = valuationPosting,
            valuationStatus = valuationStatus,
            createdAt = operationTimestamp,
            documentDateShamsi = operationDateShamsi,
            movement = stockMovement.copy(id = stockMovementId)
        )

        if (type == "ضایعات" && writeOffExpenseAmount != null && writeOffExpenseAmount > 0L) {
            transactionDao.insertTransaction(
                FinancialTransaction(
                    type = "هزینه",
                    amount = writeOffExpenseAmount,
                    category = "ضایعات انبار",
                    paymentMethod = PaymentMethod.NON_CASH,
                    trackingNumber = "STOCK-MOVEMENT:$stockMovementId",
                    description = "هزینه غیرنقدی ضایعات کالای ${product.name}؛ مقدار: ${-appliedQuantityDelta}؛ علت: ${reason.trim()}",
                    timestamp = operationTimestamp,
                    dateShamsi = operationDateShamsi
                )
            )
        }

        insertAuditInCurrentTransaction(
            action = if (type == "ضایعات") "ثبت ضایعات و هزینه غیرنقدی" else "اصلاح موجودی",
            entityType = "انبار",
            entityId = productId,
            description = if (type == "ضایعات") {
                "ضایعات ${product.name} به مبلغ هزینه غیرنقدی ${writeOffExpenseAmount ?: 0L}: $reason"
            } else {
                "اصلاح موجودی ${product.name}: $reason"
            },
            dateShamsi = operationDateShamsi
        )
    }

    // --- Record Standalone Financial Transaction (Receipt / Payment / Expense / Income) ---
    suspend fun recordTransaction(transaction: FinancialTransaction) = database.withTransaction {
        require(transaction.id == 0L) {
            "تراکنش مستقل فقط به‌صورت رویداد جدید ثبت می‌شود؛ شناسه تراکنش قبلی قابل استفاده مجدد نیست."
        }
        require(transaction.invoicePaymentId == null) {
            "تراکنش مستقل نمی‌تواند به شناسه پرداخت فاکتور دیگری متصل شود."
        }
        require(transaction.toBankAccountId == null) {
            "انتقال بین حساب‌ها باید از مسیر اختصاصی انتقال وجه ثبت شود."
        }
        require(transaction.amount > 0L) { "مبلغ تراکنش باید بزرگتر از صفر باشد." }
        require(transaction.type in setOf(
            "هزینه",
            "دریافت_از_مشتری",
            "پرداخت_به_تأمین_کننده",
            "درآمد_متفرقه"
        )) {
            "نوع این رویداد فقط از مسیر فاکتور یا چرخه چک ثبت می‌شود و تراکنش مستقل مجاز نیست."
        }
        // A standalone transaction has no cheque identity/lifecycle metadata. Neither
        // an issued cheque nor a received cheque may be treated as cleared cash here.
        // Both must be recorded through an invoice/cheque workflow with a stable cheque ID.
        require(transaction.paymentMethod !in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE)) {
            "ثبت تراکنش مستقل با چک از این مسیر مجاز نیست؛ چک باید با مشخصات کامل در گردش چک یا پرداخت فاکتور ثبت شود."
        }
        require(transaction.paymentMethod in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
            "روش پرداخت تراکنش مستقل معتبر نیست؛ فقط نقدی، کارتخوان یا حواله بانکی مجاز است."
        }
        val accountId = requireNotNull(transaction.bankAccountId) {
            "برای ثبت تراکنش مستقل، انتخاب حساب صندوق یا بانک الزامی است."
        }

        val partyForTransaction = when (transaction.type) {
            "دریافت_از_مشتری" -> {
                val customerId = requireNotNull(transaction.customerId) {
                    "برای ثبت دریافت از مشتری، انتخاب مشتری الزامی است."
                }
                requireNotNull(transaction.bankAccountId) {
                    "برای ثبت دریافت از مشتری، انتخاب حساب صندوق یا بانک الزامی است."
                }
                val customer = customerDao.getCustomerByIdDirect(customerId)
                    ?: throw IllegalArgumentException("مشتری انتخاب‌شده یافت نشد.")
                require(customer.type == "مشتری" || customer.type == "هر دو") {
                    "طرف حساب انتخاب‌شده، مشتری نیست."
                }
                customer
            }
            "پرداخت_به_تأمین_کننده" -> {
                val supplierId = requireNotNull(transaction.customerId) {
                    "برای ثبت پرداخت مستقیم به تأمین‌کننده، انتخاب تأمین‌کننده الزامی است."
                }
                requireNotNull(transaction.bankAccountId) {
                    "برای ثبت پرداخت به تأمین‌کننده، انتخاب حساب صندوق یا بانک الزامی است."
                }
                val supplier = customerDao.getCustomerByIdDirect(supplierId)
                    ?: throw IllegalArgumentException("تأمین‌کننده انتخاب‌شده یافت نشد.")
                require(supplier.type == "تأمین‌کننده" || supplier.type == "هر دو") {
                    "طرف حساب انتخاب‌شده، تأمین‌کننده نیست."
                }
                supplier
            }
            else -> null
        }

        val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
            ?: throw IllegalArgumentException("حساب مالی انتخاب‌شده یافت نشد.")
        require(account.isActive) { "حساب غیرفعال برای تراکنش جدید قابل استفاده نیست." }

        // Never trust a stale UI name when a customer/supplier-linked movement is posted.
        val transactionToSave = partyForTransaction?.let {
            transaction.copy(customerName = it.name)
        } ?: transaction
        transactionDao.insertTransaction(transactionToSave)

        // Adjust Account Balance
        val isIncome = transactionToSave.type == "دریافت_از_مشتری" ||
            transactionToSave.type == "درآمد_متفرقه"
        val accountDelta = if (isIncome) transactionToSave.amount else -transactionToSave.amount
        adjustAccountBalanceChecked(accountId, accountDelta)

        // Adjust Customer Balance if tied to customer
        transactionToSave.customerId?.let { custId ->
            if (transactionToSave.type == "دریافت_از_مشتری") {
                adjustCustomerBalanceChecked(custId, -transactionToSave.amount) // کاهش طلب
            } else if (transactionToSave.type == "پرداخت_به_تأمین_کننده") {
                adjustCustomerBalanceChecked(custId, transactionToSave.amount) // کاهش بدهی
            }
        }
        insertAuditInCurrentTransaction(
            action = "ثبت تراکنش",
            entityType = "تراکنش مالی",
            entityId = null,
            description = "${transactionToSave.type} به مبلغ ${transactionToSave.amount} ثبت شد"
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

        adjustAccountBalanceChecked(fromAccountId, -amount)
        adjustAccountBalanceChecked(toAccountId, amount)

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

        adjustAccountBalanceChecked(bankAccountId, amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                // A cash/bank deposit is not necessarily revenue. Capital,
                // loan proceeds, transfers and opening-balance corrections must
                // stay outside profit until their accounting nature is explicit.
                type = "واریز_غیرعملیاتی",
                amount = amount,
                bankAccountId = bankAccountId,
                bankAccountName = account.title,
                category = category,
                paymentMethod = if (account.type == "صندوق") "نقدی" else "حواله_بانکی",
                description = description.ifBlank { "واریز وجه به حساب ${account.title} (ماهیت درآمدی ثبت نشده)" },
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

        adjustAccountBalanceChecked(bankAccountId, -amount)
        transactionDao.insertTransaction(
            FinancialTransaction(
                // A withdrawal is not automatically an operating expense. Owner
                // draws, loan principal and transfers must not reduce profit by default.
                type = "برداشت_غیرعملیاتی",
                amount = amount,
                bankAccountId = bankAccountId,
                bankAccountName = account.title,
                category = category,
                paymentMethod = if (account.type == "صندوق") "نقدی" else "حواله_بانکی",
                description = description.ifBlank { "برداشت وجه از حساب ${account.title} (ماهیت هزینه‌ای ثبت نشده)" },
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
        val totalPaid = sumLongExact(payments.map { it.amount }, "پرداخت‌های فاکتور")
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

        require(payment.id == 0L) {
            "پرداخت مرحله‌ای باید با شناسه جدید ثبت شود؛ شناسه پرداخت قبلی قابل استفاده مجدد نیست."
        }
        require(payment.chequeId == null || payment.method == PaymentMethod.RECEIVED_CHEQUE) {
            "فقط پرداخت با چک دریافتی می‌تواند شناسه چک موجود داشته باشد."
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
        require(payment.method != PaymentMethod.RECEIVED_CHEQUE || payment.chequeId != null) {
            "برای پرداخت با چک دریافتی باید شناسه چک مشخص باشد."
        }
        if (payment.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
            requireNotNull(payment.bankAccountId) {
                "برای ثبت دریافت یا پرداخت نقدی، کارتخوان یا حواله، انتخاب حساب صندوق یا بانک الزامی است."
            }
        }
        payment.bankAccountId?.let { accountId ->
            val account = accountAndSettingsDao.getAccountByIdDirect(accountId)
                ?: throw IllegalArgumentException("حساب انتخاب‌شده برای دریافت یافت نشد.")
            require(account.isActive) { "حساب غیرفعال برای دریافت جدید قابل استفاده نیست." }
        }

        // جلوگیری از ثبت دوباره دریافت تکراری (Duplicate payment prevention)
        val existingPayments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        val alreadyPaid = sumLongExact(existingPayments.map { it.amount }, "پرداخت‌های قبلی فاکتور")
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
        val paymentId = invoiceDao.insertInvoicePaymentStrict(paymentToInsert)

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
                transactionDao.insertTransaction(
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
            }
            PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER -> {
                // دریافت‌های نقدی، کارتخوان یا حواله بلافاصله حساب مقصد را به‌روزرسانی می‌کنند
                payment.bankAccountId?.let { accId ->
                    val delta = if (isIncomingSettlement) payment.amount else -payment.amount
                    adjustAccountBalanceChecked(accId, delta)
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
            adjustCustomerBalanceChecked(invoice.customerId, customerDelta)
        }

        // محاسبه و بازنگری مجدد مانده فاکتور به صورت صحیح
        val allCurrentPayments = invoiceDao.getPaymentsForInvoiceDirect(invoiceId)
        val totalPaid = sumLongExact(allCurrentPayments.map { it.amount }, "پرداخت‌های فعلی فاکتور")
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
                // برگ دسته‌چک فقط وقتی آزاد می‌شود که چکِ در انتظار وصول حذف شود.
                linkedCheque.chequeBookId?.let { chequeBookDao.decrementUsedLeaves(it) }
                chequeDao.deleteCheque(linkedCheque)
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
            val exactLinkedTransactions = if (paymentToDelete.id > 0L) {
                transactionDao.getTransactionsByInvoicePaymentIdDirect(paymentToDelete.id)
            } else emptyList()
            check(exactLinkedTransactions.size <= 1) {
                "بیش از یک گردش مالی به این پرداخت متصل است؛ برای جلوگیری از باقی‌ماندن گردش یتیم، حذف پرداخت متوقف شد."
            }
            val exactLinkedTransaction = exactLinkedTransactions.singleOrNull()
            if (exactLinkedTransaction != null) {
                // The payment ID is the primary link, but validate the row before
                // deleting it so a corrupt/stale cross-invoice link cannot erase
                // an unrelated ledger transaction.
                check(
                    exactLinkedTransaction.referenceInvoiceNumber == invoice.invoiceNumber &&
                        exactLinkedTransaction.type == transactionType &&
                        exactLinkedTransaction.amount == paymentToDelete.amount &&
                        exactLinkedTransaction.paymentMethod == paymentToDelete.method &&
                        exactLinkedTransaction.trackingNumber == paymentToDelete.trackingNumber &&
                        exactLinkedTransaction.bankAccountId == paymentToDelete.bankAccountId &&
                        exactLinkedTransaction.customerId == invoice.customerId.takeIf { it > 0L }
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
            require(transactionToDelete != null) {
                "تراکنش مالی متناظر با این پرداخت پیدا نشد؛ برای جلوگیری از ناهماهنگی دفتر مالی، حذف متوقف شد."
            }
            appendInvoiceTransactionReversal(
                original = transactionToDelete,
                invoice = invoice,
                reason = "حذف ردیف پرداخت شماره ${paymentToDelete.id} از فاکتور"
            )
        }

        invoiceDao.deletePayment(paymentToDelete)

        // معکوس کردن اثر حساب و مشتری در صورت لزوم
        if (invoice != null) {
            val isIncomingSettlement = invoice.type in listOf("فروش", "برگشت_خرید")
            if (paymentToDelete.method in listOf(PaymentMethod.CASH, PaymentMethod.POS, PaymentMethod.TRANSFER)) {
                paymentToDelete.bankAccountId?.let { accId ->
                    val reverseDelta = if (isIncomingSettlement) -paymentToDelete.amount else paymentToDelete.amount
                    adjustAccountBalanceChecked(accId, reverseDelta)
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
                adjustCustomerBalanceChecked(invoice.customerId, reverseCustomerDelta)
            }

            // بازنگری مبالغ
            val allCurrentPayments = invoiceDao.getPaymentsForInvoiceDirect(paymentToDelete.invoiceId)
            val totalPaid = sumLongExact(allCurrentPayments.map { it.amount }, "پرداخت‌های فعلی فاکتور")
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
        @Suppress("UNUSED_PARAMETER") hasItemsInBackup: Boolean = true,
        @Suppress("UNUSED_PARAMETER") hasPaymentsInBackup: Boolean = true
    ): Map<Long, Long> {
        val idMapping = mutableMapOf<Long, Long>()

        // Restore source sales before their return invoices so source IDs can be remapped
        // when the receiving device already has the same invoice under a different local ID.
        for (rawIncoming in invoices.sortedBy { if (it.type == "برگشت_فروش") 1 else 0 }) {
            val incoming = rawIncoming.copy(
                sourceInvoiceId = rawIncoming.sourceInvoiceId?.let { idMapping[it] ?: it }
            )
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

    suspend fun insertTransactionsDirect(transactions: List<FinancialTransaction>) {
        transactionDao.insertTransactions(transactions)
    }

    suspend fun insertChequesDirect(cheques: List<Cheque>) {
        chequeDao.insertCheques(cheques)
    }

    // --- ChequeBooks Operations ---
    suspend fun saveChequeBook(book: ChequeBook): Long = database.withTransaction {
        require(book.seriesNumber.isNotBlank()) { "شناسه یا سری دسته‌چک الزامی است." }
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
        val voidedLeaves = parseVoidedChequeBookLeaves(book.voidedLeafNumbers)
        require(voidedLeaves.all { it in book.startNumber..book.endNumber }) {
            "سوابق برگ‌های باطل‌شده خارج از محدوده دسته‌چک است؛ عملیات متوقف شد."
        }
        require(leafNumber !in voidedLeaves) { "این برگ قبلاً باطل شده است." }
        val linkedCheques = chequeDao.getAllChequesDirect().filter { it.chequeBookId == chequeBookId }
        val issuedLeafNumbers = linkedCheques.mapNotNull { cheque ->
            PersianDateHelper.toEnglishDigits(cheque.chequeNumber).trim().toLongOrNull()
        }
        require(linkedCheques.size == issuedLeafNumbers.size &&
            issuedLeafNumbers.toSet().size == issuedLeafNumbers.size &&
            issuedLeafNumbers.all { it in book.startNumber..book.endNumber } &&
            issuedLeafNumbers.none { it in voidedLeaves } &&
            book.usedLeaves == linkedCheques.size + voidedLeaves.size
        ) {
            "سوابق مصرف برگ‌های این دسته‌چک با شماره‌های ثبت‌شده مطابقت ندارد؛ برای جلوگیری از شمارش اشتباه، ابطال برگ متوقف شد."
        }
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

    // --- Loans & installments ---
    suspend fun saveLoan(loan: Loan): Long = database.withTransaction {
        val isNew = loan.id == 0L
        val savedId = if (isNew) {
            loanDao.insertLoan(loan)
        } else {
            val current = loanDao.getAllLoansDirect().firstOrNull { it.id == loan.id }
                ?: throw IllegalArgumentException("وام موردنظر یافت نشد.")
            loanDao.updateLoan(loan)
            current.id
        }
        insertAuditInCurrentTransaction(
            action = if (isNew) "ثبت وام" else "ویرایش وام",
            entityType = "وام",
            entityId = savedId,
            description = "اطلاعات وام ${loan.loanName} ذخیره شد"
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
        validatedNote.customerId?.let { customerId ->
            require(customerDao.getCustomerByIdDirect(customerId) != null) {
                "طرف حساب انتخاب‌شده برای یادداشت یافت نشد."
            }
        }
        validatedNote.invoiceId?.let { invoiceId ->
            require(invoiceDao.getInvoiceByIdDirect(invoiceId) != null) {
                "فاکتور انتخاب‌شده برای یادداشت یافت نشد."
            }
        }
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
    suspend fun insertNegativeStockShortageLayersDirect(items: List<NegativeStockShortageLayerEntity>) {
        if (items.isNotEmpty()) database.negativeStockCostDao().insertShortageLayers(items)
    }
    suspend fun insertNegativeStockCostAllocationsDirect(items: List<NegativeStockCostAllocationEntity>) {
        if (items.isNotEmpty()) database.negativeStockCostDao().insertCostAllocations(items)
    }

    suspend fun insertInventoryValuationEntriesDirect(items: List<InventoryValuationEntry>) {
        if (items.isNotEmpty()) database.inventoryValuationDao().insertAll(items)
    }

    suspend fun getAllDataForBackup(): Map<String, Any> =
        database.withTransaction { getAllDataForBackupSnapshot() }

    /**
     * Reads all backup tables without opening a new transaction.
     * Call only from an existing database transaction (for example during restore).
     */
    internal suspend fun getAllDataForBackupSnapshot(): Map<String, Any> {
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
            "negative_stock_shortage_layers" to database.negativeStockCostDao().getAllShortageLayersDirect(),
            "negative_stock_cost_allocations" to database.negativeStockCostDao().getAllCostAllocationsDirect(),
            "inventory_valuation_entries" to database.inventoryValuationDao().getAllDirect(),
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

        /**
         * Returns immutable cheque settlement/reversal events for an invoice.
         * These are history only: current invoice balances remain based on payment rows.
         */
        /** Returns append-only financial reversal rows linked to this invoice. */
        fun filterInvoiceReversalTransactions(
            transactions: List<FinancialTransaction>
        ): List<FinancialTransaction> =
            transactions
                .filter { it.reversalOfTransactionId != null }
                .sortedWith(compareBy<FinancialTransaction> { it.timestamp }.thenBy { it.id })

        fun filterInvoiceChequeHistoryTransactions(
            transactions: List<FinancialTransaction>
        ): List<FinancialTransaction> {
            val chequeEventTypes = setOf(
                "دریافت_از_مشتری",
                "دریافت_از_تأمین_کننده",
                "پرداخت_به_تأمین_کننده",
                "پرداخت_به_مشتری",
                "برگشت_وصول_چک",
                "برگشت_پرداخت_چک",
                "برگشت_چک_وصول_نشده",
                "استرداد_چک_وصول_نشده",
                "ابطال_چک_وصول_نشده",
                "واگذاری_چک_دریافتی"
            )
            return transactions
                .filter {
                    it.paymentMethod in listOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) &&
                        it.type in chequeEventTypes
                }
                .sortedWith(compareBy<FinancialTransaction> { it.timestamp }.thenBy { it.id })
        }
    }
}