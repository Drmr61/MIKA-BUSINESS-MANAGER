package com.example.ui.screens

import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.DateFilter
import com.example.ui.viewmodel.calculateInvoiceGrossProfits
import com.example.ui.viewmodel.calculateCostOfGoodsSold
import com.example.ui.viewmodel.sumFinancialAmounts
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@Composable
fun ReportsScreen(viewModel: BusinessViewModel) {
    val dateFilter by viewModel.dateFilter.collectAsStateWithLifecycle()
    val customDateStart by viewModel.customDateStart.collectAsStateWithLifecycle()
    val customDateEnd by viewModel.customDateEnd.collectAsStateWithLifecycle()
    val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
    val invoices by viewModel.invoices.collectAsStateWithLifecycle()
    val invoiceItems by viewModel.invoiceItems.collectAsStateWithLifecycle()
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val products by viewModel.products.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    val debtors = remember(customers) {
        customers.filter { it.currentBalance > 0 }.sortedByDescending { it.currentBalance }
    }

    val expenseTransactions = remember(transactions, dateFilter, customDateStart, customDateEnd) {
        transactions.filter { tx ->
            tx.type == "هزینه" && when (dateFilter) {
                DateFilter.TODAY -> com.example.util.PersianDateHelper.isToday(tx.timestamp)
                DateFilter.THIS_WEEK -> System.currentTimeMillis() >= tx.timestamp && System.currentTimeMillis() - tx.timestamp <= 7L * 24L * 60L * 60L * 1000L
                DateFilter.THIS_MONTH -> com.example.util.PersianDateHelper.isThisMonth(tx.timestamp)
                DateFilter.THIS_YEAR -> com.example.util.PersianDateHelper.isThisYear(tx.timestamp)
                DateFilter.ALL -> true
                DateFilter.CUSTOM -> com.example.ui.viewmodel.matchesCustomPersianDateRange(tx.timestamp, customDateStart, customDateEnd)
            }
        }
    }

    val reportCalculations = remember(invoices, invoiceItems, expenseTransactions, dateFilter, customDateStart, customDateEnd) {
        try {
            val profitRows = calculateInvoiceGrossProfits(invoices, invoiceItems).filter { row ->
                when (dateFilter) {
                    DateFilter.TODAY -> PersianDateHelper.isToday(row.timestamp)
                    DateFilter.THIS_WEEK -> System.currentTimeMillis() >= row.timestamp &&
                        System.currentTimeMillis() - row.timestamp <= 7L * 24L * 60L * 60L * 1000L
                    DateFilter.THIS_MONTH -> PersianDateHelper.isThisMonth(row.timestamp)
                    DateFilter.THIS_YEAR -> PersianDateHelper.isThisYear(row.timestamp)
                    DateFilter.ALL -> true
                    DateFilter.CUSTOM -> com.example.ui.viewmodel.matchesCustomPersianDateRange(
                        row.timestamp, customDateStart, customDateEnd
                    )
                }
            }
            val categoryTotals = expenseTransactions.groupBy { it.category.ifBlank { "متفرقه" } }
                .mapValues { (_, txs) -> sumFinancialAmounts(txs.map { it.amount }) }
                .toList()
                .sortedByDescending { it.second }
            Result.success(profitRows to categoryTotals)
        } catch (_: ArithmeticException) {
            Result.failure(IllegalStateException("سرریز عددی در محاسبه گزارش رخ داده است؛ مقادیر مالی این گزارش قابل نمایش نیستند."))
        } catch (_: IllegalArgumentException) {
            Result.failure(IllegalStateException("داده مالی نامعتبر در محاسبه گزارش شناسایی شد؛ اطلاعات ثبت‌شده را بررسی کنید."))
        }
    }
    val costOfGoodsSold = remember(metrics.totalSales, metrics.grossProfit, metrics.profitIsComplete) {
        if (metrics.profitIsComplete) {
            runCatching { calculateCostOfGoodsSold(metrics.totalSales, metrics.grossProfit) }.getOrNull()
        } else null
    }
    val reportCalculationError = metrics.calculationError
        ?: reportCalculations.exceptionOrNull()?.message
        ?: if (metrics.profitIsComplete && costOfGoodsSold == null) {
            "محاسبه بهای تمام‌شده از محدوده عددی مجاز خارج شده است؛ اطلاعات مالی را بررسی کنید."
        } else null
    val invoiceProfitRows = reportCalculations.getOrNull()?.first.orEmpty()
    val expensesByCategory = reportCalculations.getOrNull()?.second.orEmpty()
    // Inventory levels are a current snapshot, independent of the selected profit-report date range.
    val negativeStockProducts = remember(products) {
        products.filter { !it.isService && it.currentStock < -1e-8 }
            .sortedBy { it.currentStock }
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
                        onClick = { viewModel.setDateFilter(filter) },
                        label = { Text(filter.title) }
                    )
                }
            }

            if (dateFilter == DateFilter.CUSTOM) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customDateStart,
                        onValueChange = { viewModel.setCustomDateStart(PersianDateHelper.formatDateInput(it)) },
                        label = { Text("از تاریخ") },
                        placeholder = { Text("۱۴۰۵/۰۹/۰۱") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = customDateEnd,
                        onValueChange = { viewModel.setCustomDateEnd(PersianDateHelper.formatDateInput(it)) },
                        label = { Text("تا تاریخ") },
                        placeholder = { Text("۱۴۰۵/۰۹/۳۰") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                val validRange = runCatching {
                    val start = PersianDateHelper.normalizeAndValidateDate(customDateStart)
                    val end = PersianDateHelper.normalizeAndValidateDate(customDateEnd)
                    start <= end
                }.getOrDefault(false)
                if (!validRange) {
                    Text(
                        "بازه تاریخ معتبر نیست؛ تاریخ شروع و پایان را به‌درستی وارد کنید.",
                        color = RoseExpense,
                        style = MaterialTheme.typography.labelSmall
                    )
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
                            text = "صورت سود و زیان بر اساس بهای خرید کالا (${dateFilter.title})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Icon(Icons.Default.Assessment, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    if (reportCalculationError != null) {
                        Text(reportCalculationError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else {
                        ReportLine(label = "۱. درآمد کل حاصل از فروش", value = CurrencyFormatter.formatAmount(metrics.totalSales, currency), color = EmeraldSuccess)
                        ReportLine(
                            label = "۲. بهای تمام‌شده کالای فروش‌رفته",
                            value = costOfGoodsSold?.let { CurrencyFormatter.formatAmount(it, currency) } ?: if (metrics.profitIsComplete) "نامعتبر" else "نامشخص"
                        )
                        Divider(modifier = Modifier.padding(vertical = 8.dp))
                        ReportLine(
                            label = "سود ناخالص بر اساس بهای تاریخی ثبت‌شده",
                            value = if (metrics.profitIsComplete) CurrencyFormatter.formatAmount(metrics.grossProfit, currency) else "ناقص؛ قابل اتکا نیست",
                            isBold = true,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = if (metrics.profitIsComplete) {
                                "بهای تمام‌شده بر اساس بهای ثبت‌شده در زمان هر فاکتور محاسبه شده است."
                            } else {
                                "برای ${metrics.unknownCostLineCount} ردیف فاکتور، بهای تاریخی ثبت نشده است؛ قیمت خرید فعلی جایگزین نشده و سود نهایی این بازه قابل تعیین دقیق نیست."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        ReportLine(label = "درآمدهای متفرقه", value = "+ " + CurrencyFormatter.formatAmount(metrics.totalOtherIncome, currency), color = EmeraldSuccess)
                        ReportLine(label = "۳. مجموع هزینه‌های جاری و عملیاتی", value = "- " + CurrencyFormatter.formatAmount(metrics.totalExpenses, currency), color = RoseExpense)
                        ReportLine(label = "مجموع خرید ثبت‌شده", value = CurrencyFormatter.formatAmount(metrics.totalPurchases, currency))
                        Divider(modifier = Modifier.padding(vertical = 8.dp))
                        ReportLine(
                            label = if (metrics.profitIsComplete) "سود خالص تخمینی" else "سود خالص؛ اطلاعات بهای تمام‌شده ناقص است",
                            value = if (metrics.profitIsComplete) CurrencyFormatter.formatAmount(metrics.netProfit, currency) else "نامشخص",
                            isBold = true,
                            color = if (metrics.netProfit >= 0) EmeraldSuccess else RoseExpense
                        )
                    }
                }
            }
        }

        // Per-invoice gross profit keeps every invoice and sales return independently traceable.
        item {
            Text(
                "ریز سود ناخالص هر فاکتور",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        if (reportCalculationError != null) {
            item {
                Text(
                    "جزئیات سود فاکتورها به دلیل خطای محاسباتی قابل نمایش نیست.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        } else if (invoiceProfitRows.isEmpty()) {
            item {
                Text(
                    "در این بازه فاکتور فروش یا برگشت فروش قطعی ثبت نشده است.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(
                items = invoiceProfitRows,
                key = { row -> "invoice-profit-${row.invoiceId}" }
            ) { row ->
                val isReturn = row.type == "برگشت_فروش"
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "${row.invoiceNumber} • ${if (isReturn) "برگشت از فروش" else "فروش"} • ${PersianDateHelper.toPersianDigits(PersianDateHelper.formatTimestampToPersian(row.timestamp))}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Divider(modifier = Modifier.padding(vertical = 6.dp))
                        ReportLine(
                            label = if (isReturn) "اثر مبلغ برگشت" else "فروش خالص بدون مالیات",
                            value = CurrencyFormatter.formatAmount(row.netRevenue, currency),
                            color = if (isReturn) RoseExpense else EmeraldSuccess
                        )
                        ReportLine(
                            label = "بهای تمام‌شده (با اثر برگشت)",
                            value = row.costOfGoodsSold?.let { CurrencyFormatter.formatAmount(it, currency) } ?: "نامشخص"
                        )
                        ReportLine(
                            label = "سود ناخالص فاکتور",
                            value = row.grossProfit?.let { CurrencyFormatter.formatAmount(it, currency) } ?: "نامشخص؛ بهای تاریخی ناقص",
                            isBold = true,
                            color = row.grossProfit?.let { if (it >= 0L) EmeraldSuccess else RoseExpense }
                                ?: MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                    if (reportCalculationError != null) {
                        Text(reportCalculationError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else {
                        ReportLine(label = "مطالبات فعلی از مشتریان بدهکار", value = CurrencyFormatter.formatAmount(metrics.totalReceivables, currency), isBold = true, color = MaterialTheme.colorScheme.primary)
                        ReportLine(label = "بدهی فعلی به تأمین‌کنندگان", value = CurrencyFormatter.formatAmount(metrics.totalPayables, currency), isBold = true, color = RoseExpense)
                        Divider(modifier = Modifier.padding(vertical = 8.dp))
                        val netPosition = runCatching { Math.subtractExact(metrics.totalReceivables, metrics.totalPayables) }.getOrNull()
                        ReportLine(
                            label = "تراز اعتباری خالص",
                            value = netPosition?.let { CurrencyFormatter.formatAmount(it, currency) } ?: "نامعتبر",
                            isBold = true,
                            color = netPosition?.let { if (it >= 0) EmeraldSuccess else RoseExpense } ?: MaterialTheme.colorScheme.error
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
        if (reportCalculationError == null && expensesByCategory.isNotEmpty()) {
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
                        for ((cat, total) in expensesByCategory) {
                            ReportLine(label = cat, value = CurrencyFormatter.formatAmount(total, currency))
                        }
                    }
                }
            }
        }

        // Current negative inventory is shown independently from the selected financial date range.
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("موجودی منفی فعلی انبار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "این فهرست وضعیت فعلی انبار را نشان می‌دهد و با بازه زمانی سود و زیان تغییر نمی‌کند.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    if (negativeStockProducts.isEmpty()) {
                        Text("در حال حاضر کالایی با موجودی منفی ثبت نشده است.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        ReportLine(
                            label = "تعداد کالاهای دارای موجودی منفی",
                            value = CurrencyFormatter.formatInput(negativeStockProducts.size.toString()),
                            isBold = true,
                            color = RoseExpense
                        )
                        negativeStockProducts.take(10).forEach { product ->
                            ReportLine(
                                label = product.name,
                                value = CurrencyFormatter.formatQuantity(product.currentStock, product.unit),
                                color = RoseExpense
                            )
                        }
                        if (negativeStockProducts.size > 10) {
                            Text(
                                "نمایش ۱۰ مورد از ${negativeStockProducts.size} کالا؛ برای مشاهده همه موارد به صفحه کالا و انبار بروید.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("خلاصه وضعیت کسب‌وکار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    if (reportCalculationError != null) {
                        Text(reportCalculationError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else {
                        ReportLine(
                            label = "موجودی نقد و بانک",
                            value = CurrencyFormatter.formatAmount(metrics.totalCashAndBank, currency),
                            isBold = metrics.totalCashAndBank < 0L,
                            color = if (metrics.totalCashAndBank < 0L) RoseExpense else MaterialTheme.colorScheme.onSurface
                        )
                        ReportLine(label = "ارزش دفتری موجودی انبار", value = CurrencyFormatter.formatAmount(metrics.inventoryValue, currency))
                    }
                    if (reportCalculationError == null) {
                        if (metrics.unknownCostProductCount > 0) ReportLine(label = "کالاهای دارای بهای نامشخص", value = CurrencyFormatter.formatInput(metrics.unknownCostProductCount.toString()))
                        ReportLine(label = "تعداد فاکتورهای تسویه‌نشده", value = CurrencyFormatter.formatInput(metrics.unpaidInvoiceCount.toString()))
                        ReportLine(label = "چک‌های دریافتی در انتظار وصول", value = CurrencyFormatter.formatInput(metrics.pendingChequeCount.toString()))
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
