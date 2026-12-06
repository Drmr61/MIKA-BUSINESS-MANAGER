package com.example.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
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

data class PersianDateRange(
    val startDate: String,
    val endDate: String
) {
    fun contains(canonicalDate: String): Boolean =
        canonicalDate >= startDate && canonicalDate <= endDate
}

enum class DateFilter(val title: String) {
    TODAY("روز جاری"),
    THIS_WEEK("۷ روز اخیر"),
    THIS_MONTH("ماه جاری"),
    THIS_YEAR("سال جاری"),
    CUSTOM("بازه دلخواه"),
    ALL("همه زمان‌ها");

    /** Legacy timestamp-only matcher retained for non-report callers. */
    fun includes(timestampMillis: Long, nowMillis: Long = System.currentTimeMillis()): Boolean =
        when (this) {
            TODAY -> PersianDateHelper.isToday(timestampMillis)
            THIS_WEEK -> nowMillis >= timestampMillis &&
                nowMillis - timestampMillis <= 7L * 24L * 60L * 60L * 1000L
            THIS_MONTH -> PersianDateHelper.isThisMonth(timestampMillis)
            THIS_YEAR -> PersianDateHelper.isThisYear(timestampMillis)
            CUSTOM -> false
            ALL -> true
        }

    /**
     * Financial reports use the document's Jalali date, not the creation timestamp.
     * Timestamp is a compatibility fallback only for legacy rows with missing/invalid dates.
     */
    fun includes(
        dateShamsi: String,
        timestampMillis: Long,
        nowMillis: Long = System.currentTimeMillis(),
        customRange: PersianDateRange? = null
    ): Boolean {
        val reportDate = runCatching {
            PersianDateHelper.normalizeAndValidateDate(dateShamsi)
        }.getOrNull() ?: PersianDateHelper.formatTimestampToPersian(timestampMillis)
        val today = PersianDateHelper.getTodayPersianString()
        return when (this) {
            TODAY -> reportDate == today
            THIS_WEEK -> {
                val firstDayMillis = Calendar.getInstance().apply {
                    timeInMillis = nowMillis
                    add(Calendar.DAY_OF_YEAR, -6)
                }.timeInMillis
                val firstDay = PersianDateHelper.formatTimestampToPersian(firstDayMillis)
                reportDate >= firstDay && reportDate <= today
            }
            THIS_MONTH -> reportDate.take(7) == today.take(7)
            THIS_YEAR -> reportDate.take(4) == today.take(4)
            CUSTOM -> customRange?.contains(reportDate) == true
            ALL -> true
        }
    }
}

internal data class SafeLongAmount(
    val value: Long,
    val overflowed: Boolean
)

private val BIG_LONG_MIN: java.math.BigInteger = java.math.BigInteger.valueOf(Long.MIN_VALUE)
private val BIG_LONG_MAX: java.math.BigInteger = java.math.BigInteger.valueOf(Long.MAX_VALUE)
private val BIG_ZERO: java.math.BigInteger = java.math.BigInteger.ZERO

private fun java.math.BigInteger.toSafeLongAmount(): SafeLongAmount = when {
    this > BIG_LONG_MAX -> SafeLongAmount(Long.MAX_VALUE, true)
    this < BIG_LONG_MIN -> SafeLongAmount(Long.MIN_VALUE, true)
    else -> SafeLongAmount(longValueExact(), false)
}

internal fun calculateSafeLongSum(values: Iterable<Long>): SafeLongAmount {
    val total = values.fold(BIG_ZERO) { acc, value ->
        acc.add(java.math.BigInteger.valueOf(value))
    }
    return total.toSafeLongAmount()
}

private fun invoiceNetAmountBeforeTaxExact(invoice: Invoice): java.math.BigInteger {
    val hasBreakdown = invoice.subtotal != 0L ||
        invoice.discountAmount != 0L ||
        invoice.taxAmount != 0L
    return if (hasBreakdown) {
        java.math.BigInteger.valueOf(invoice.subtotal)
            .subtract(java.math.BigInteger.valueOf(invoice.discountAmount))
            .max(BIG_ZERO)
    } else {
        java.math.BigInteger.valueOf(invoice.finalTotal)
    }
}

internal fun invoiceNetAmountBeforeTax(invoice: Invoice): Long =
    invoiceNetAmountBeforeTaxExact(invoice).toSafeLongAmount().value

private fun calculateNetSalesAndPurchasesExact(
    invoices: List<Invoice>
): Pair<java.math.BigInteger, java.math.BigInteger> {
    var netSales = BIG_ZERO
    var netPurchases = BIG_ZERO
    invoices.filter { it.status == "قطعی" }.forEach { invoice ->
        val netAmount = invoiceNetAmountBeforeTaxExact(invoice)
        when (invoice.type) {
            "فروش" -> netSales = netSales.add(netAmount)
            "برگشت_فروش" -> netSales = netSales.subtract(netAmount)
            "خرید" -> netPurchases = netPurchases.add(netAmount)
            "برگشت_خرید" -> netPurchases = netPurchases.subtract(netAmount)
        }
    }
    return netSales to netPurchases
}

internal fun calculateNetSalesAndPurchases(invoices: List<Invoice>): Pair<Long, Long> {
    val (sales, purchases) = calculateNetSalesAndPurchasesExact(invoices)
    return sales.toSafeLongAmount().value to purchases.toSafeLongAmount().value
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
        .mapValues { (_, rows) -> rows.sumOf { it.quantity } }

    return invoiceItems.groupBy { it.productId }.mapNotNull { (productId, rows) ->
        val product = productsById[productId] ?: return@mapNotNull null
        if (product.isService) return@mapNotNull null
        val requested = rows.sumOf { it.quantity }
        val available = product.currentStock + (previousQuantities[productId] ?: 0.0)
        if (requested > available + 1e-9) {
            ProductStockShortage(product.name, product.unit, requested, available)
        } else null
    }
}

internal data class PartyBalanceTotals(
    val receivables: Long,
    val payables: Long,
    val overflowed: Boolean = false
)

private fun calculatePartyBalanceTotalsExact(
    customers: List<Customer>
): Pair<java.math.BigInteger, java.math.BigInteger> {
    var receivables = BIG_ZERO
    var payables = BIG_ZERO
    customers.forEach { customer ->
        val balance = java.math.BigInteger.valueOf(customer.currentBalance)
        when {
            customer.currentBalance > 0L -> receivables = receivables.add(balance)
            customer.currentBalance < 0L -> payables = payables.add(balance.negate())
        }
    }
    return receivables to payables
}

internal fun calculatePartyBalanceTotals(customers: List<Customer>): PartyBalanceTotals {
    val (receivables, payables) = calculatePartyBalanceTotalsExact(customers)
    val safeReceivables = receivables.toSafeLongAmount()
    val safePayables = payables.toSafeLongAmount()
    return PartyBalanceTotals(
        receivables = safeReceivables.value,
        payables = safePayables.value,
        overflowed = safeReceivables.overflowed || safePayables.overflowed
    )
}

internal data class InventoryValuation(
    val positiveStockValue: Long,
    val shortfallCost: Long,
    val negativeStockProductCount: Int,
    val unreconciledShortageProductCount: Int = 0,
    val overflowed: Boolean = false
)

internal data class ProductShortfallValuation(
    val amount: SafeLongAmount,
    val hasMatchingFifoLayers: Boolean
)

private data class ExactProductShortfallValuation(
    val amount: java.math.BigInteger,
    val hasMatchingFifoLayers: Boolean
)

private data class ExactInventoryValuation(
    val positiveStockValue: java.math.BigInteger,
    val shortfallCost: java.math.BigInteger,
    val negativeStockProductCount: Int,
    val unreconciledShortageProductCount: Int
)

private val INVENTORY_QUANTITY_TOLERANCE = java.math.BigDecimal("0.00000001")

private fun inventoryProductValueExact(quantity: Double, purchasePrice: Long): java.math.BigInteger {
    if (!quantity.isFinite() || quantity <= 0.0 || purchasePrice <= 0L) return BIG_ZERO
    return java.math.BigDecimal.valueOf(quantity)
        .multiply(java.math.BigDecimal.valueOf(purchasePrice))
        .setScale(0, java.math.RoundingMode.DOWN)
        .toBigInteger()
}

/**
 * When open FIFO shortage layers exactly match the negative physical stock,
 * value each outstanding sale layer at its own provisional cost snapshot.
 * Legacy or mismatched stock falls back to the current product cost and is
 * explicitly marked as unreconciled instead of being presented as exact.
 */
private fun calculateProductShortfallExact(
    product: Product,
    shortageLayers: List<NegativeStockShortageLayerEntity>
): ExactProductShortfallValuation {
    if (!product.currentStock.isFinite() || product.currentStock >= 0.0) {
        return ExactProductShortfallValuation(BIG_ZERO, true)
    }

    val layers = shortageLayers.filter {
        it.productId == product.id && it.openQuantity.isNotBlank()
    }
    val parsedLayers = layers.map { layer ->
        val quantity = runCatching { java.math.BigDecimal(layer.openQuantity) }.getOrNull()
        if (quantity == null || quantity.signum() < 0 || layer.provisionalUnitCost < 0L) {
            null
        } else {
            layer to quantity
        }
    }
    val canReconcile = layers.isNotEmpty() && parsedLayers.all { it != null }
    if (canReconcile) {
        val totalLayerQuantity = parsedLayers.filterNotNull().fold(java.math.BigDecimal.ZERO) { total, pair ->
            total.add(pair.second)
        }
        val physicalShortage = java.math.BigDecimal.valueOf(-product.currentStock)
        val quantityDifference = totalLayerQuantity.subtract(physicalShortage).abs()
        if (quantityDifference <= INVENTORY_QUANTITY_TOLERANCE) {
            val exactLayerValue = parsedLayers.filterNotNull().fold(java.math.BigDecimal.ZERO) { total, pair ->
                total.add(
                    pair.second.multiply(java.math.BigDecimal.valueOf(pair.first.provisionalUnitCost))
                )
            }.setScale(0, java.math.RoundingMode.DOWN)
            return ExactProductShortfallValuation(exactLayerValue.toBigInteger(), true)
        }
    }

    return ExactProductShortfallValuation(
        amount = inventoryProductValueExact(-product.currentStock, product.purchasePrice.coerceAtLeast(0L)),
        hasMatchingFifoLayers = false
    )
}

internal fun calculateProductShortfallValuation(
    product: Product,
    shortageLayers: List<NegativeStockShortageLayerEntity>
): ProductShortfallValuation {
    val exact = calculateProductShortfallExact(product, shortageLayers)
    return ProductShortfallValuation(
        amount = exact.amount.toSafeLongAmount(),
        hasMatchingFifoLayers = exact.hasMatchingFifoLayers
    )
}

private fun calculateInventoryValuationExact(
    products: List<Product>,
    shortageLayers: List<NegativeStockShortageLayerEntity> = emptyList()
): ExactInventoryValuation {
    val stockProducts = products.filter { !it.isService }
    val productsById = stockProducts.associateBy { it.id }
    val layersByProduct = shortageLayers.groupBy { it.productId }
    var positiveStockValue = BIG_ZERO
    var shortfallCost = BIG_ZERO
    var negativeStockProductCount = 0
    val unreconciledProductIds = mutableSetOf<Long>()

    stockProducts.forEach { product ->
        when {
            product.currentStock > 0.0 && product.currentStock.isFinite() -> {
                positiveStockValue = positiveStockValue.add(
                    inventoryProductValueExact(product.currentStock, product.purchasePrice.coerceAtLeast(0L))
                )
            }
            product.currentStock < 0.0 && product.currentStock.isFinite() -> {
                negativeStockProductCount++
                val shortfall = calculateProductShortfallExact(
                    product,
                    layersByProduct[product.id].orEmpty()
                )
                shortfallCost = shortfallCost.add(shortfall.amount)
                if (!shortfall.hasMatchingFifoLayers) unreconciledProductIds.add(product.id)
            }
        }
    }

    // An open costing layer without a corresponding negative physical balance is
    // also a reconciliation exception (for example, damaged or legacy stock history).
    layersByProduct.forEach { (productId, layers) ->
        val hasNonZeroOrInvalidQuantity = layers.any { layer ->
            runCatching { java.math.BigDecimal(layer.openQuantity).signum() != 0 }.getOrDefault(true)
        }
        val product = productsById[productId]
        if (hasNonZeroOrInvalidQuantity &&
            (product == null || !product.currentStock.isFinite() || product.currentStock >= 0.0)
        ) {
            unreconciledProductIds.add(productId)
        }
    }

    return ExactInventoryValuation(
        positiveStockValue = positiveStockValue,
        shortfallCost = shortfallCost,
        negativeStockProductCount = negativeStockProductCount,
        unreconciledShortageProductCount = unreconciledProductIds.size
    )
}

internal fun calculateInventoryValuation(
    products: List<Product>,
    shortageLayers: List<NegativeStockShortageLayerEntity> = emptyList()
): InventoryValuation {
    val exact = calculateInventoryValuationExact(products, shortageLayers)
    val safePositive = exact.positiveStockValue.toSafeLongAmount()
    val safeShortfall = exact.shortfallCost.toSafeLongAmount()
    return InventoryValuation(
        positiveStockValue = safePositive.value,
        shortfallCost = safeShortfall.value,
        negativeStockProductCount = exact.negativeStockProductCount,
        unreconciledShortageProductCount = exact.unreconciledShortageProductCount,
        overflowed = safePositive.overflowed || safeShortfall.overflowed
    )
}

internal data class ProductValueTotals(
    val purchaseValue: SafeLongAmount,
    val saleValue: SafeLongAmount
) {
    val overflowed: Boolean get() = purchaseValue.overflowed || saleValue.overflowed
}

internal fun calculateProductValueTotals(products: List<Product>): ProductValueTotals {
    var purchaseValue = BIG_ZERO
    var saleValue = BIG_ZERO
    products.filter { !it.isService && it.currentStock > 0.0 && it.currentStock.isFinite() }
        .forEach { product ->
            purchaseValue = purchaseValue.add(
                inventoryProductValueExact(product.currentStock, product.purchasePrice.coerceAtLeast(0L))
            )
            saleValue = saleValue.add(
                inventoryProductValueExact(product.currentStock, product.salePrice.coerceAtLeast(0L))
            )
        }
    return ProductValueTotals(
        purchaseValue = purchaseValue.toSafeLongAmount(),
        saleValue = saleValue.toSafeLongAmount()
    )
}

internal fun calculateSafeProductValue(quantity: Double, unitPrice: Long): SafeLongAmount =
    inventoryProductValueExact(quantity, unitPrice.coerceAtLeast(0L)).toSafeLongAmount()

internal fun calculateSafeLongDifference(minuend: Long, subtrahend: Long): SafeLongAmount =
    java.math.BigInteger.valueOf(minuend)
        .subtract(java.math.BigInteger.valueOf(subtrahend))
        .toSafeLongAmount()

internal fun calculateNetProfit(grossProfit: Long, totalExpenses: Long, otherIncome: Long): Long {
    val exact = java.math.BigInteger.valueOf(grossProfit)
        .add(java.math.BigInteger.valueOf(otherIncome))
        .subtract(java.math.BigInteger.valueOf(totalExpenses))
    return exact.toSafeLongAmount().value
}

private fun invoiceItemCostExact(
    item: InvoiceItem,
    productsById: Map<Long, Product>
): java.math.BigInteger {
    if (!item.quantity.isFinite() || item.quantity <= 0.0) return BIG_ZERO
    val unitCost = (
        item.purchaseUnitCost ?: productsById[item.productId]?.purchasePrice ?: 0L
    ).coerceAtLeast(0L)
    if (unitCost == 0L) return BIG_ZERO
    return java.math.BigDecimal.valueOf(item.quantity)
        .multiply(java.math.BigDecimal.valueOf(unitCost))
        .setScale(0, java.math.RoundingMode.DOWN)
        .toBigInteger()
}

private fun calculateCostOfGoodsSoldExact(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    costAllocations: List<NegativeStockCostAllocationEntity> = emptyList()
): java.math.BigInteger {
    val itemsByInvoice = invoiceItems.groupBy { it.invoiceId }
    val productsById = products.associateBy { it.id }
    var netCost = BIG_ZERO
    invoices.asSequence()
        .filter { it.status == "قطعی" && it.type in listOf("فروش", "برگشت_فروش") }
        .forEach { invoice ->
            val invoiceCost = (itemsByInvoice[invoice.id] ?: emptyList()).fold(BIG_ZERO) { acc, item ->
                acc.add(invoiceItemCostExact(item, productsById))
            }
            netCost = if (invoice.type == "برگشت_فروش") {
                netCost.subtract(invoiceCost)
            } else {
                netCost.add(invoiceCost)
            }
        }
    val includedInvoiceIds = invoices.asSequence()
        .filter { it.status == "قطعی" && it.type in listOf("فروش", "برگشت_فروش") }
        .mapTo(HashSet()) { it.id }
    val costAdjustments = costAllocations.asSequence().filter { entry ->
        when (entry.entryType) {
            "ALLOCATION" -> entry.sourceInvoiceId in includedInvoiceIds
            "REVERSAL" -> entry.sourceReturnInvoiceId in includedInvoiceIds
            else -> false
        }
    }.fold(BIG_ZERO) { total, entry ->
        total.add(java.math.BigInteger.valueOf(entry.adjustmentAmount))
    }
    return netCost.add(costAdjustments)
}

private fun calculateGrossProfitExact(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    costAllocations: List<NegativeStockCostAllocationEntity> = emptyList()
): java.math.BigInteger {
    val (netSales, _) = calculateNetSalesAndPurchasesExact(invoices)
    val netCostOfGoodsSold = calculateCostOfGoodsSoldExact(invoices, invoiceItems, products, costAllocations)
    return netSales.subtract(netCostOfGoodsSold)
}

internal fun calculateGrossProfit(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    costAllocations: List<NegativeStockCostAllocationEntity> = emptyList()
): Long = calculateGrossProfitExact(invoices, invoiceItems, products, costAllocations).toSafeLongAmount().value

/**
 * Calculates the gross-profit contribution of exactly one finalized sales or sales-return
 * invoice. Later FIFO allocations remain attached to their source sale; return reversals
 * remain attached to the return document, matching the period-report policy.
 */
internal fun calculateInvoiceGrossProfit(
    invoice: Invoice,
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    costAllocations: List<NegativeStockCostAllocationEntity> = emptyList()
): SafeLongAmount {
    if (invoice.status != "قطعی" || invoice.type !in listOf("فروش", "برگشت_فروش")) {
        return SafeLongAmount(0L, false)
    }
    val ownItems = invoiceItems.filter { it.invoiceId == invoice.id }
    return calculateGrossProfitExact(
        invoices = listOf(invoice),
        invoiceItems = ownItems,
        products = products,
        costAllocations = costAllocations
    ).toSafeLongAmount()
}

private fun sumTransactionAmountsExact(
    transactions: List<FinancialTransaction>,
    type: String
): java.math.BigInteger = transactions.asSequence()
    .filter { it.type == type }
    .fold(BIG_ZERO) { total, tx -> total.add(java.math.BigInteger.valueOf(tx.amount)) }

private data class ExactDashboardMoney(
    val totalSales: java.math.BigInteger,
    val totalPurchases: java.math.BigInteger,
    val totalCostOfGoodsSold: java.math.BigInteger,
    val grossProfit: java.math.BigInteger,
    val totalExpenses: java.math.BigInteger,
    val totalOtherIncome: java.math.BigInteger,
    val netProfit: java.math.BigInteger,
    val totalCashAndBank: java.math.BigInteger,
    val totalReceivables: java.math.BigInteger,
    val totalPayables: java.math.BigInteger,
    val inventoryValue: java.math.BigInteger,
    val inventoryShortfallCost: java.math.BigInteger,
    val pendingChequesAmount: java.math.BigInteger,
    val negativeStockProductCount: Int,
    val unreconciledShortageProductCount: Int
)

private fun calculateExactDashboardMoney(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    transactions: List<FinancialTransaction>,
    accounts: List<BankAccount>,
    customers: List<Customer>,
    cheques: List<Cheque>,
    costAllocations: List<NegativeStockCostAllocationEntity> = emptyList(),
    shortageLayers: List<NegativeStockShortageLayerEntity> = emptyList()
): ExactDashboardMoney {
    val (totalSales, totalPurchases) = calculateNetSalesAndPurchasesExact(invoices)
    val totalCostOfGoodsSold = calculateCostOfGoodsSoldExact(invoices, invoiceItems, products, costAllocations)
    val grossProfit = totalSales.subtract(totalCostOfGoodsSold)
    val totalExpenses = sumTransactionAmountsExact(transactions, "هزینه")
    val totalOtherIncome = sumTransactionAmountsExact(transactions, "درآمد_متفرقه")
    val netProfit = grossProfit.add(totalOtherIncome).subtract(totalExpenses)
    val totalCashAndBank = accounts.fold(BIG_ZERO) { total, account ->
        total.add(java.math.BigInteger.valueOf(account.currentBalance))
    }
    val (totalReceivables, totalPayables) = calculatePartyBalanceTotalsExact(customers)
    val inventory = calculateInventoryValuationExact(products, shortageLayers)
    val inventoryValue = inventory.positiveStockValue
    val inventoryShortfallCost = inventory.shortfallCost
    val negativeStockProductCount = inventory.negativeStockProductCount
    val pendingChequesAmount = cheques.asSequence()
        .filter { it.type == ChequeType.RECEIVABLE && it.status == ChequeStatus.PENDING }
        .fold(BIG_ZERO) { total, cheque ->
            total.add(java.math.BigInteger.valueOf(cheque.amount))
        }

    return ExactDashboardMoney(
        totalSales = totalSales,
        totalPurchases = totalPurchases,
        totalCostOfGoodsSold = totalCostOfGoodsSold,
        grossProfit = grossProfit,
        totalExpenses = totalExpenses,
        totalOtherIncome = totalOtherIncome,
        netProfit = netProfit,
        totalCashAndBank = totalCashAndBank,
        totalReceivables = totalReceivables,
        totalPayables = totalPayables,
        inventoryValue = inventoryValue,
        inventoryShortfallCost = inventoryShortfallCost,
        pendingChequesAmount = pendingChequesAmount,
        negativeStockProductCount = negativeStockProductCount,
        unreconciledShortageProductCount = inventory.unreconciledShortageProductCount
    )
}

private fun ExactDashboardMoney.toDashboardMetrics(): DashboardMetrics {
    val amounts = listOf(
        totalSales, totalPurchases, totalCostOfGoodsSold, grossProfit,
        totalExpenses, totalOtherIncome, netProfit, totalCashAndBank,
        totalReceivables, totalPayables, inventoryValue, inventoryShortfallCost,
        pendingChequesAmount
    ).map { it.toSafeLongAmount() }
    return DashboardMetrics(
        totalSales = totalSales.toSafeLongAmount().value,
        totalPurchases = totalPurchases.toSafeLongAmount().value,
        totalCostOfGoodsSold = totalCostOfGoodsSold.toSafeLongAmount().value,
        totalExpenses = totalExpenses.toSafeLongAmount().value,
        totalOtherIncome = totalOtherIncome.toSafeLongAmount().value,
        grossProfit = grossProfit.toSafeLongAmount().value,
        netProfit = netProfit.toSafeLongAmount().value,
        totalCashAndBank = totalCashAndBank.toSafeLongAmount().value,
        totalReceivables = totalReceivables.toSafeLongAmount().value,
        totalPayables = totalPayables.toSafeLongAmount().value,
        inventoryValue = inventoryValue.toSafeLongAmount().value,
        inventoryShortfallCost = inventoryShortfallCost.toSafeLongAmount().value,
        negativeStockProductCount = negativeStockProductCount,
        unreconciledShortageProductCount = unreconciledShortageProductCount,
        pendingChequesAmount = pendingChequesAmount.toSafeLongAmount().value,
        hasFinancialOverflow = amounts.any { it.overflowed }
    )
}

internal fun calculateDashboardFinancialMetrics(
    invoices: List<Invoice>,
    invoiceItems: List<InvoiceItem>,
    products: List<Product>,
    transactions: List<FinancialTransaction>,
    accounts: List<BankAccount>,
    customers: List<Customer>,
    cheques: List<Cheque>,
    costAllocations: List<NegativeStockCostAllocationEntity> = emptyList(),
    shortageLayers: List<NegativeStockShortageLayerEntity> = emptyList()
): DashboardMetrics = calculateExactDashboardMoney(
    invoices = invoices,
    invoiceItems = invoiceItems,
    products = products,
    transactions = transactions,
    accounts = accounts,
    customers = customers,
    cheques = cheques,
    costAllocations = costAllocations,
    shortageLayers = shortageLayers
).toDashboardMetrics()

data class DashboardMetrics(
    val totalSales: Long = 0L,
    val totalPurchases: Long = 0L,
    val totalCostOfGoodsSold: Long = 0L,
    val totalExpenses: Long = 0L,
    val totalOtherIncome: Long = 0L,
    val grossProfit: Long = 0L,
    val netProfit: Long = 0L,
    val totalCashAndBank: Long = 0L,
    val totalReceivables: Long = 0L, // مطالبات از مشتریان
    val totalPayables: Long = 0L,    // بدهی به تأمین‌کنندگان
    val inventoryValue: Long = 0L,   // ارزش موجودی مثبت انبار
    val inventoryShortfallCost: Long = 0L,
    val negativeStockProductCount: Int = 0,
    val unreconciledShortageProductCount: Int = 0,
    val lowStockCount: Int = 0,
    val unpaidInvoiceCount: Int = 0,
    val pendingChequeCount: Int = 0,
    val pendingChequesAmount: Long = 0L,
    val hasFinancialOverflow: Boolean = false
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
    private val _customDateRange = MutableStateFlow(
        PersianDateRange(
            startDate = PersianDateHelper.getTodayPersianString(),
            endDate = PersianDateHelper.getTodayPersianString()
        )
    )
    val customDateRange: StateFlow<PersianDateRange> = _customDateRange.asStateFlow()

    fun setDateFilter(filter: DateFilter) {
        _dateFilter.value = filter
    }

    /** Applies a validated inclusive Jalali date range for custom profit reports. */
    fun setCustomDateRange(startDate: String, endDate: String): Pair<Boolean, String> {
        return try {
            val start = PersianDateHelper.normalizeAndValidateDate(startDate)
            val end = PersianDateHelper.normalizeAndValidateDate(endDate)
            require(start <= end) { "تاریخ شروع نباید بعد از تاریخ پایان باشد." }
            _customDateRange.value = PersianDateRange(start, end)
            true to "بازه گزارش از $start تا $end اعمال شد."
        } catch (error: IllegalArgumentException) {
            false to (error.message ?: "تاریخ‌های بازه گزارش معتبر نیستند.")
        }
    }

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
    private var isStockAdjustmentInProgress = false

    private val _showCreateInvoice = MutableStateFlow(false)
    val showCreateInvoice: StateFlow<Boolean> = _showCreateInvoice.asStateFlow()

    private val _createInvoiceType = MutableStateFlow("فروش")
    val createInvoiceType: StateFlow<String> = _createInvoiceType.asStateFlow()

    private val _showTransactionDialog = MutableStateFlow(false)
    val showTransactionDialog: StateFlow<Boolean> = _showTransactionDialog.asStateFlow()
    private var isTransactionSaveInProgress = false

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
    val lowStockProducts = repository.lowStockProducts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val invoices = repository.allInvoices.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val invoiceItems = repository.allInvoiceItems.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val negativeStockCostAllocations = repository.allNegativeStockCostAllocations
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val openNegativeStockShortageLayers = repository.allOpenNegativeStockShortageLayers
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val recentInvoices = repository.recentInvoices.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val unpaidInvoices = repository.unpaidInvoices.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val transactions = repository.allTransactions.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val recentTransactions = repository.recentTransactions.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val accounts = repository.allAccounts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val activeAccounts = repository.activeAccounts.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
    val settings = repository.businessSettings.stateIn(viewModelScope, SharingStarted.Lazily, BusinessSettings())
    private val _stockMovementsLoaded = MutableStateFlow(false)
    val stockMovementsLoaded = _stockMovementsLoaded.asStateFlow()
    val stockMovements = repository.allStockMovements
        .onEach { _stockMovementsLoaded.value = true }
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())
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
        if (SecurityHelper.isLockedOut(getApplication())) {
            val sec = SecurityHelper.getRemainingLockoutSeconds(getApplication())
            return false to "به دلیل تلاش‌های ناموفق مکرر، ورود مسدود است. لطفاً $sec ثانیه دیگر شکیبا باشید."
        }
        val s = settings.value ?: return false to "تنظیمات در دسترس نیست."
        val isValid = SecurityHelper.verifyPassword(password, s.passwordHash, s.pinCode)
        return if (isValid) {
            SecurityHelper.recordSuccessfulAttempt(getApplication())
            if (s.passwordHash.isBlank() && s.pinCode.isNotBlank()) {
                val newHash = SecurityHelper.hashPassword(password)
                viewModelScope.launch {
                    repository.updateSecuritySettings(passwordHash = newHash, pinCode = "", isSecuritySetupCompleted = true)
                }
            }
            _isUnlocked.value = true
            true to null
        } else {
            val lockout = SecurityHelper.recordFailedAttempt(getApplication())
            if (lockout > 0) {
                false to "تعداد دفعات اشتباه بیش از حد مجاز. ورود برای ۳۰ ثانیه مسدود شد."
            } else {
                val left = 5 - SecurityHelper.getFailedAttempts(getApplication())
                false to "رمز عبور اشتباه است ($left تلاش باقیمانده)."
            }
        }
    }

    fun unlockWithBiometric(): Boolean {
        SecurityHelper.recordSuccessfulAttempt(getApplication())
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
            repository.updateSecuritySettings(
                isSecuritySetupCompleted = true,
                isPinLockEnabled = true,
                passwordHash = hash,
                pinCode = ""
            )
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
            repository.updateSecuritySettings(passwordHash = hash, pinCode = "")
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
            repository.updateSecuritySettings(isBiometricEnabled = enabled)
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
            repository.updateSecuritySettings(isPinLockEnabled = enabled)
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
        combine(customers, products) { cust, prod -> Pair(cust, prod) },
        accounts,
        cheques,
        combine(
            combine(
                repository.allInvoiceItems,
                repository.allNegativeStockCostAllocations,
                repository.allOpenNegativeStockShortageLayers
            ) { items, entries, layers -> Triple(items, entries, layers) },
            combine(dateFilter, customDateRange) { filter, range -> filter to range }
        ) { inventoryData, selection ->
            inventoryData to selection
        }
    ) { (invList, txList), (custList, prodList), accList, chList, (inventoryData, selection) ->
        val (allItemList, costEntries, openShortageLayers) = inventoryData
        val (filter, customRange) = selection
        val now = System.currentTimeMillis()
        val filteredInvoices = invList.filter {
            filter.includes(it.dateShamsi, it.timestamp, now, customRange)
        }
        val filteredTransactions = txList.filter {
            filter.includes(it.dateShamsi, it.timestamp, now, customRange)
        }
        val filteredInvoiceIds = filteredInvoices.mapTo(HashSet()) { it.id }
        val filteredItems = allItemList.filter { it.invoiceId in filteredInvoiceIds }

        val moneyMetrics = calculateDashboardFinancialMetrics(
            invoices = filteredInvoices,
            invoiceItems = filteredItems,
            products = prodList,
            transactions = filteredTransactions,
            accounts = accList,
            customers = custList,
            cheques = chList,
            costAllocations = costEntries,
            shortageLayers = openShortageLayers
        )
        val lowStockCount = prodList.count { it.isLowStock }
        val unpaidCount = invList.count { it.status == "قطعی" && it.remainingBalance > 0 }
        val pendingChequeCount = chList.count {
            it.type == ChequeType.RECEIVABLE && it.status == ChequeStatus.PENDING
        }

        moneyMetrics.copy(
            lowStockCount = lowStockCount,
            unpaidInvoiceCount = unpaidCount,
            pendingChequeCount = pendingChequeCount
        )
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
        if (isStockAdjustmentInProgress) return
        isStockAdjustmentInProgress = true
        viewModelScope.launch {
            try {
                repository.recordManualStockAdjustment(prod.id, quantityDelta, type, reason)
                _statusMessage.value = "موجودی انبار به‌روزرسانی شد."
                closeStockAdjustDialog()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "ثبت عملیات انبار انجام نشد."
            } finally {
                isStockAdjustmentInProgress = false
            }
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
        if (isTransactionSaveInProgress) return
        isTransactionSaveInProgress = true
        viewModelScope.launch {
            try {
                repository.recordTransaction(tx)
                _statusMessage.value = "تراکنش مالی ثبت گردید."
                closeTransactionDialog()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "خطا در ثبت تراکنش مالی."
            } finally {
                isTransactionSaveInProgress = false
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

    fun updateBusinessProfileSettings(newSettings: BusinessSettings) {
        viewModelScope.launch {
            try {
                repository.updateBusinessProfileSettings(newSettings)
                _statusMessage.value = "تنظیمات عمومی کسب‌وکار ذخیره شد."
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _statusMessage.value = error.message ?: "ذخیره تنظیمات کسب‌وکار انجام نشد."
            }
        }
    }

    fun updateSettings(newSettings: BusinessSettings) {
        // The general settings path must never update authentication credentials.
        updateBusinessProfileSettings(newSettings)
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
            repository.saveLoan(loan.copy(createdDateShamsi = loan.createdDateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }))
            _statusMessage.value = "اطلاعات وام ذخیره شد."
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
            repository.addLoanInstallment(LoanInstallment(loanId = loanId, dueDateShamsi = dueDateShamsi.trim(), amount = amount, notes = notes.trim()))
            _statusMessage.value = "قسط ثبت شد."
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
            repository.setLoanInstallmentPaid(item, paid)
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
