package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.DateFilter
import com.example.ui.viewmodel.calculateSafeLongSum
import com.example.ui.viewmodel.calculateSafeLongDifference
import com.example.ui.viewmodel.calculateSafeProductValue
import com.example.ui.viewmodel.calculateProductShortfallValuation
import com.example.ui.viewmodel.calculateInvoiceGrossProfit
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@Composable
fun ReportsScreen(viewModel: BusinessViewModel) {
    val dateFilter by viewModel.dateFilter.collectAsStateWithLifecycle()
    val customDateRange by viewModel.customDateRange.collectAsStateWithLifecycle()
    val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
    val invoices by viewModel.invoices.collectAsStateWithLifecycle()
    val invoiceItems by viewModel.invoiceItems.collectAsStateWithLifecycle()
    val costAllocations by viewModel.negativeStockCostAllocations.collectAsStateWithLifecycle()
    val openShortageLayers by viewModel.openNegativeStockShortageLayers.collectAsStateWithLifecycle()
    val stockMovements by viewModel.stockMovements.collectAsStateWithLifecycle()
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val products by viewModel.products.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"
    var customStartDate by remember(customDateRange.startDate) {
        mutableStateOf(PersianDateHelper.toPersianDigits(customDateRange.startDate))
    }
    var customEndDate by remember(customDateRange.endDate) {
        mutableStateOf(PersianDateHelper.toPersianDigits(customDateRange.endDate))
    }
    var customRangeError by remember { mutableStateOf<String?>(null) }

    val invoiceProfitRows = remember(
        invoices, invoiceItems, products, costAllocations, dateFilter, customDateRange
    ) {
        val now = System.currentTimeMillis()
        invoices.asSequence()
            .filter {
                it.status == "قطعی" &&
                    it.type in listOf("فروش", "برگشت_فروش") &&
                    dateFilter.includes(it.dateShamsi, it.timestamp, now, customDateRange)
            }
            .sortedByDescending { invoice ->
                runCatching { PersianDateHelper.normalizeAndValidateDate(invoice.dateShamsi) }
                    .getOrElse { PersianDateHelper.formatTimestampToPersian(invoice.timestamp) }
            }
            .map { invoice ->
                invoice to calculateInvoiceGrossProfit(
                    invoice = invoice,
                    invoiceItems = invoiceItems,
                    products = products,
                    costAllocations = costAllocations
                )
            }
            .toList()
    }

    val reportRangeTitle = if (dateFilter == DateFilter.CUSTOM) {
        "${PersianDateHelper.toPersianDigits(customDateRange.startDate)} تا ${PersianDateHelper.toPersianDigits(customDateRange.endDate)}"
    } else dateFilter.title

    val debtors = remember(customers) {
        customers.filter { it.currentBalance > 0 }.sortedByDescending { it.currentBalance }
    }

    val expenseTransactions = remember(transactions, dateFilter, customDateRange) {
        val now = System.currentTimeMillis()
        transactions.filter { tx ->
            tx.type == "هزینه" &&
                dateFilter.includes(tx.dateShamsi, tx.timestamp, now, customDateRange)
        }
    }
    val negativeStockProducts = remember(products) {
        products.filter { !it.isService && it.currentStock < 0.0 }
            .sortedBy { it.currentStock }
    }
    val legacyCostSnapshotCount = remember(invoices, invoiceItems, dateFilter, customDateRange) {
        val now = System.currentTimeMillis()
        val reportInvoiceIds = invoices.asSequence()
            .filter {
                it.status == "قطعی" &&
                    it.type in listOf("فروش", "برگشت_فروش") &&
                    dateFilter.includes(it.dateShamsi, it.timestamp, now, customDateRange)
            }
            .map { it.id }
            .toSet()
        invoiceItems.count { it.invoiceId in reportInvoiceIds && it.purchaseUnitCost == null }
    }
    val negativeStockSaleMovementCount = remember(stockMovements, dateFilter, customDateRange) {
        val now = System.currentTimeMillis()
        stockMovements.count {
            it.type == "خروج_فروش" && it.newStock < 0.0 &&
                dateFilter.includes(it.dateShamsi, it.timestamp, now, customDateRange)
        }
    }

    val expenseCategoryTotals = remember(expenseTransactions) {
        expenseTransactions.groupBy { it.category.ifBlank { "متفرقه" } }
            .mapValues { (_, txs) -> calculateSafeLongSum(txs.map { it.amount }) }
            .toList()
            .sortedByDescending { it.second.value }
    }
    val expensesByCategoryOverflowed = expenseCategoryTotals.any { it.second.overflowed }
    val expensesByCategory = expenseCategoryTotals.map { it.first to it.second.value }

    val netPartyPosition = remember(metrics.totalReceivables, metrics.totalPayables) {
        calculateSafeLongDifference(metrics.totalReceivables, metrics.totalPayables)
    }
    val negativeStockValuations = remember(negativeStockProducts, openShortageLayers) {
        negativeStockProducts.associate { product ->
            product.id to calculateProductShortfallValuation(
                product = product,
                shortageLayers = openShortageLayers.filter { it.productId == product.id }
            )
        }
    }
    val negativeStockCostOverflowed = remember(negativeStockValuations) {
        negativeStockValuations.values.any { it.amount.overflowed }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 80.dp)
    ) {
        // Date Filter
        item {
            Text("بازه زمانی گزارش:", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DateFilter.values()) { filter ->
                    FilterChip(
                        selected = dateFilter == filter,
                        onClick = {
                            customRangeError = null
                            viewModel.setDateFilter(filter)
                        },
                        label = { Text(filter.title) }
                    )
                }
            }
            if (dateFilter == DateFilter.CUSTOM) {
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "بازه دلخواه شمسی",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = customStartDate,
                            onValueChange = {
                                customStartDate = PersianDateHelper.formatDateInput(it)
                                customRangeError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("از تاریخ (شمسی)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        OutlinedTextField(
                            value = customEndDate,
                            onValueChange = {
                                customEndDate = PersianDateHelper.formatDateInput(it)
                                customRangeError = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("تا تاریخ (شمسی)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        Button(
                            onClick = {
                                val result = viewModel.setCustomDateRange(customStartDate, customEndDate)
                                customRangeError = if (result.first) null else result.second
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("اعمال بازه گزارش")
                        }
                        Text(
                            "برای سود یک روز، تاریخ شروع و پایان را یکسان وارد کنید؛ برای یک ماه یا سال مشخص، ابتدا و انتهای همان دوره را وارد کنید.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        customRangeError?.let {
                            Text(it, color = RoseExpense, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }

        // 1. Comprehensive Profit & Loss Statement (صورت سود و زیان)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "صورت سود و زیان بر اساس بهای خرید کالا ($reportRangeTitle)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(Icons.Default.Assessment, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (metrics.hasFinancialOverflow) {
                        Text(
                            "هشدار: یکی از جمع‌های مالی این گزارش از محدوده عددی قابل نمایش خارج شده است. ارقام اشباع‌شده‌اند و برای تصمیم‌گیری مالی کافی نیستند؛ جزئیات را با اسناد منبع تطبیق دهید.",
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseExpense
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                    }

                    ReportLine(label = "۱. درآمد کل حاصل از فروش", value = CurrencyFormatter.formatAmount(metrics.totalSales, currency), color = EmeraldSuccess)
                    ReportLine(label = "۲. بهای تمام‌شده کالای فروش‌رفته", value = CurrencyFormatter.formatAmount(metrics.totalCostOfGoodsSold, currency))
                    Divider(modifier = Modifier.padding(vertical = 8.dp))
                    ReportLine(label = "سود ناخالص بر اساس بهای خرید اقلام", value = CurrencyFormatter.formatAmount(metrics.grossProfit, currency), isBold = true, color = MaterialTheme.colorScheme.primary)
                    Text("برای فاکتورهای جدید، بهای خرید هر کالا در زمان ثبت فاکتور نگهداری می‌شود؛ برای فاکتورهای قدیمی فاقد این سابقه، قیمت خرید فعلی کالا مبنای برآورد است.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (legacyCostSnapshotCount > 0 || negativeStockSaleMovementCount > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val warnings = buildList {
                            if (legacyCostSnapshotCount > 0) {
                                add("$legacyCostSnapshotCount ردیف فروش قدیمی snapshot بهای خرید ندارد و با قیمت فعلی برآورد شده است")
                            }
                            if (negativeStockSaleMovementCount > 0) {
                                add("$negativeStockSaleMovementCount گردش فروش در این بازه به موجودی منفی رسیده؛ بهای این بخش ممکن است نیازمند تعدیل خریدهای بعدی باشد")
                            }
                        }
                        Text(
                            text = "هشدار کیفیت بهای تمام‌شده: " + warnings.joinToString("؛ ") + ". سود این بازه را تخمینی در نظر بگیرید.",
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseExpense
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    ReportLine(label = "درآمدهای متفرقه", value = "+ " + CurrencyFormatter.formatAmount(metrics.totalOtherIncome, currency), color = EmeraldSuccess)
                    ReportLine(label = "۳. مجموع هزینه‌های جاری و عملیاتی", value = "- " + CurrencyFormatter.formatAmount(metrics.totalExpenses, currency), color = RoseExpense)
                    ReportLine(label = "مجموع خرید ثبت‌شده", value = CurrencyFormatter.formatAmount(metrics.totalPurchases, currency))
                    Divider(modifier = Modifier.padding(vertical = 8.dp))
                    ReportLine(
                        label = "سود خالص تخمینی",
                        value = CurrencyFormatter.formatAmount(metrics.netProfit, currency),
                        isBold = true,
                        color = if (metrics.netProfit >= 0) EmeraldSuccess else RoseExpense
                    )
                }
            }
        }

        // Profit contribution from each finalized sales invoice and sales return.
        if (invoiceProfitRows.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "سود ناخالص هر فاکتور در بازه انتخابی",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "سود هر فاکتور از مبلغ فروش بدون مالیات، پس از کسر بهای تمام‌شده و تعدیلات FIFO محاسبه می‌شود. اثر برگشت از فروش بر اساس بهای تاریخی و معکوس‌سازی تعدیلات FIFO محاسبه می‌شود و بسته به حاشیه سود فاکتور اصلی می‌تواند مثبت یا منفی باشد. هزینه‌های عمومی فقط در سود خالص دوره محاسبه می‌شوند و به فاکتور خاصی تخصیص نمی‌یابند.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            "تعداد اسناد فروش و برگشت: ${invoiceProfitRows.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        invoiceProfitRows.take(100).forEachIndexed { index, (invoice, profit) ->
                            val invoiceReportDate = runCatching {
                                PersianDateHelper.normalizeAndValidateDate(invoice.dateShamsi)
                            }.getOrElse {
                                PersianDateHelper.formatTimestampToPersian(invoice.timestamp)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 7.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "فاکتور ${invoice.invoiceNumber}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "${if (invoice.type == "برگشت_فروش") "برگشت از فروش" else "فروش"} • ${PersianDateHelper.toPersianDigits(invoiceReportDate)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    CurrencyFormatter.formatAmount(profit.value, currency),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        profit.overflowed -> RoseExpense
                                        profit.value >= 0L -> EmeraldSuccess
                                        else -> RoseExpense
                                    }
                                )
                            }
                            if (index < minOf(invoiceProfitRows.size, 100) - 1) {
                                Divider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                        if (invoiceProfitRows.size > 100) {
                            Text(
                                "برای خوانایی، ۱۰۰ سند آخر نمایش داده شده‌اند.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (invoiceProfitRows.any { it.second.overflowed }) {
                            Text(
                                "هشدار: سود حداقل یک فاکتور از محدوده عددی قابل نمایش خارج شده است.",
                                style = MaterialTheme.typography.labelSmall,
                                color = RoseExpense
                            )
                        }
                    }
                }
            }
        }

        // 2. Receivables & Payables Summary (بدهکاران و بستانکاران)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "وضعیت مطالبات و بدهی‌ها",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "این بخش مانده فعلی طرف‌های حساب را نشان می‌دهد و با فیلتر بازه زمانی گزارش تغییر نمی‌کند.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    ReportLine(label = "مطالبات فعلی از طرف‌حساب‌های بدهکار", value = CurrencyFormatter.formatAmount(metrics.totalReceivables, currency), isBold = true, color = MaterialTheme.colorScheme.primary)
                    ReportLine(label = "بدهی فعلی به طرف‌حساب‌های بستانکار", value = CurrencyFormatter.formatAmount(metrics.totalPayables, currency), isBold = true, color = RoseExpense)
                    Divider(modifier = Modifier.padding(vertical = 8.dp))
                    ReportLine(
                        label = "تراز اعتباری خالص",
                        value = CurrencyFormatter.formatAmount(netPartyPosition.value, currency),
                        isBold = true,
                        color = if (netPartyPosition.value >= 0) EmeraldSuccess else RoseExpense
                    )
                    if (netPartyPosition.overflowed) {
                        Text(
                            "هشدار: تراز خالص طرف‌حساب‌ها از محدوده عددی قابل نمایش خارج شده است.",
                            style = MaterialTheme.typography.labelSmall,
                            color = RoseExpense
                        )
                    }
                }
            }
        }

        // 3. Top Debtors (بزرگترین بدهکاران)
        if (debtors.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "لیست بدهکاران (پیگیری مطالبات)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        for (d in debtors.take(5)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${d.name} (${d.phone.ifBlank { "بدون شماره" }})", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    CurrencyFormatter.formatAmount(d.currentBalance, currency),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = RoseExpense
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Expense Breakdown by Category
        if (expensesByCategory.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "تفکیک هزینه‌ها بر اساس دسته‌بندی",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        if (expensesByCategoryOverflowed) {
                            Text(
                                "هشدار: جمع هزینه یکی از دسته‌بندی‌ها از محدوده عددی قابل نمایش خارج شده است.",
                                style = MaterialTheme.typography.labelSmall,
                                color = RoseExpense
                            )
                        }
                        for ((cat, total) in expensesByCategory) {
                            ReportLine(label = cat, value = CurrencyFormatter.formatAmount(total, currency))
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("وضعیت فعلی کسب‌وکار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "این اعداد وضعیت لحظه‌ای هستند و به بازه زمانی انتخاب‌شده محدود نمی‌شوند.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    ReportLine(
                        label = "موجودی نقد و بانک",
                        value = CurrencyFormatter.formatAmount(metrics.totalCashAndBank, currency),
                        isBold = metrics.totalCashAndBank < 0L,
                        color = if (metrics.totalCashAndBank < 0L) RoseExpense else MaterialTheme.colorScheme.onSurface
                    )
                    ReportLine(
                        label = "ارزش تقریبی موجودی مثبت انبار",
                        value = CurrencyFormatter.formatAmount(metrics.inventoryValue, currency)
                    )
                    ReportLine(
                        label = "بهای تمام‌شده برآوردی کسری موجودی",
                        value = CurrencyFormatter.formatAmount(metrics.inventoryShortfallCost, currency),
                        color = if (metrics.inventoryShortfallCost > 0L) RoseExpense else MaterialTheme.colorScheme.onSurface
                    )
                    ReportLine(
                        label = "کالاهای دارای موجودی منفی",
                        value = CurrencyFormatter.formatInput(metrics.negativeStockProductCount.toString())
                    )
                    ReportLine(
                        label = "کالاهای کسری نیازمند تطبیق دفتر FIFO",
                        value = CurrencyFormatter.formatInput(metrics.unreconciledShortageProductCount.toString()),
                        color = if (metrics.unreconciledShortageProductCount > 0) RoseExpense else MaterialTheme.colorScheme.onSurface
                    )
                    ReportLine(label = "تعداد فاکتورهای تسویه‌نشده فعلی", value = CurrencyFormatter.formatInput(metrics.unpaidInvoiceCount.toString()))
                    ReportLine(label = "چک‌های دریافتی فعلی در انتظار وصول", value = CurrencyFormatter.formatInput(metrics.pendingChequeCount.toString()))
                }
            }
        }

        if (negativeStockProducts.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "فهرست کسری‌های موجودی",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "اگر مقدار لایه‌های باز FIFO با کسری واقعی انبار برابر باشد، بهای هر لایه بر اساس بهای موقت همان فروش محاسبه می‌شود؛ در سوابق قدیمی یا ناسازگار، برآورد قیمت خرید فعلی نمایش داده می‌شود.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (negativeStockCostOverflowed) {
                            Text(
                                "هشدار: بهای برآوردی حداقل یکی از کسری‌ها از محدوده عددی قابل نمایش خارج شده است.",
                                style = MaterialTheme.typography.labelSmall,
                                color = RoseExpense
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        negativeStockProducts.forEach { product ->
                            val shortageQuantity = -product.currentStock
                            val valuation = negativeStockValuations[product.id]
                            val estimatedCost = valuation?.amount?.value
                                ?: calculateSafeProductValue(shortageQuantity, product.purchasePrice).value
                            val valuationLabel = if (valuation?.hasMatchingFifoLayers == true) {
                                " (بر اساس لایه FIFO)"
                            } else {
                                " (برآورد)"
                            }
                            ReportLine(
                                label = "${product.name}: کسری ${CurrencyFormatter.formatQuantity(shortageQuantity, product.unit)}$valuationLabel",
                                value = CurrencyFormatter.formatAmount(estimatedCost, currency),
                                color = RoseExpense
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ReportLine(
    label: String,
    value: String,
    isBold: Boolean = false,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = if (isBold) MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.bodyMedium,
            color = if (isBold) color else MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = value,
            style = if (isBold) MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold) else MaterialTheme.typography.bodyMedium,
            color = color
        )
    }
}
