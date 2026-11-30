package com.example.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.Invoice
import com.example.data.local.Note
import com.example.ui.theme.*
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.DateFilter
import com.example.ui.viewmodel.ScreenTab
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@Composable
fun DashboardScreen(viewModel: BusinessViewModel) {
    val metrics by viewModel.dashboardMetrics.collectAsStateWithLifecycle()
    val dateFilter by viewModel.dateFilter.collectAsStateWithLifecycle()
    val customDateRange by viewModel.customDateRange.collectAsStateWithLifecycle()
    val recentInvoices by viewModel.recentInvoices.collectAsStateWithLifecycle()
    val lowStockProducts by viewModel.lowStockProducts.collectAsStateWithLifecycle()
    val allNotes by viewModel.allNotes.collectAsStateWithLifecycle()
    val loans by viewModel.loans.collectAsStateWithLifecycle()
    val loanInstallments by viewModel.loanInstallments.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    val pendingNotes = remember(allNotes) {
        allNotes.filter { !it.isDone }.sortedWith(compareByDescending<Note> { it.isPinned }.thenBy { it.dueDateShamsi })
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 80.dp)
    ) {
        // 1. Welcome & Business Banner
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = settings?.businessName ?: "مدیریت کسب‌وکار من",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "امروز: ${PersianDateHelper.getTodayPersianDate().toFullPersianString()}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Storefront,
                            contentDescription = "Business",
                            tint = Color.White
                        )
                    }
                }
            }
        }

        if (metrics.hasFinancialOverflow) {
            item {
                Text(
                    "هشدار مهم: حداقل یکی از جمع‌های مالی داشبورد از محدوده عددی قابل نمایش خارج شده است؛ ارقام اشباع‌شده‌اند و برای تصمیم‌گیری مالی باید با اسناد منبع تطبیق داده شوند.",
                    style = MaterialTheme.typography.bodySmall,
                    color = RoseExpense,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Upcoming loan installments summary
        val upcomingLoanRows = loanInstallments.filter { !it.isPaid }.sortedBy { it.dueDateShamsi }.take(3)
        if (upcomingLoanRows.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth().clickable { viewModel.selectTab(ScreenTab.LOANS) }, shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("اقساط پرداخت‌نشده و پیشِ‌رو", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        upcomingLoanRows.forEach { installment ->
                            val loan = loans.firstOrNull { it.id == installment.loanId }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(loan?.loanName ?: "وام", style = MaterialTheme.typography.bodyMedium)
                                    Text("${loan?.bankName.orEmpty()} • ${PersianDateHelper.toPersianDigits(installment.dueDateShamsi)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(CurrencyFormatter.formatAmount(installment.amount, currency), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text("مشاهده و مدیریت اقساط", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Pending Cheques Alert Banner
        if (metrics.pendingChequeCount > 0) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.selectTab(ScreenTab.ACCOUNTING) },
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF3C7)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "هشدار: ${CurrencyFormatter.formatInput(metrics.pendingChequeCount.toString())} چک دریافتی در انتظار وصول",
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF92400E),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "مجموع مبلغ: ${CurrencyFormatter.formatAmount(metrics.pendingChequesAmount, currency)} (جهت مشاهده و وصول کلیک کنید)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFB45309)
                                )
                            }
                        }
                        Icon(Icons.Default.ArrowBack, contentDescription = null, tint = Color(0xFFD97706), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // 2. Date Filter Chips
        item {
            Text(
                text = "بازه گزارش‌گیری",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(DateFilter.values()) { filter ->
                    FilterChip(
                        selected = dateFilter == filter,
                        onClick = { viewModel.setDateFilter(filter) },
                        label = { Text(filter.title) },
                        leadingIcon = if (dateFilter == filter) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                }
            }
            if (dateFilter == DateFilter.CUSTOM) {
                Text(
                    text = "بازه فعال: ${PersianDateHelper.toPersianDigits(customDateRange.startDate)} تا ${PersianDateHelper.toPersianDigits(customDateRange.endDate)}؛ برای تغییر تاریخ‌ها به بخش گزارش‌ها بروید.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // 3. Quick Action Buttons
        item {
            Text(
                text = "دسترسی سریع",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { viewModel.openCreateInvoice("فروش") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_new_sale_invoice"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Receipt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("فاکتور فروش", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Button(
                    onClick = { viewModel.openCreateInvoice("خرید") },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quick_new_purchase_invoice"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.ShoppingCart, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("فاکتور خرید", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.openTransactionDialog("هزینه") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.MoneyOff, contentDescription = null, modifier = Modifier.size(18.dp), tint = RoseExpense)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ثبت هزینه", fontSize = 12.sp)
                }

                OutlinedButton(
                    onClick = { viewModel.openTransactionDialog("دریافت_از_مشتری") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(18.dp), tint = EmeraldSuccess)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("دریافت وجه", fontSize = 12.sp)
                }

                OutlinedButton(
                    onClick = { viewModel.openProductDialog() },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.AddBox, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("کالای جدید", fontSize = 12.sp)
                }
            }
        }

        // 4. Period performance metrics followed by current business snapshot.
        item {
            Text(
                text = "عملکرد در بازه: ${dateFilter.title}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "مجموع فروش",
                    amount = CurrencyFormatter.formatAmount(metrics.totalSales, currency),
                    icon = Icons.Default.TrendingUp,
                    accentColor = EmeraldSuccess,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "مجموع خرید",
                    amount = CurrencyFormatter.formatAmount(metrics.totalPurchases, currency),
                    icon = Icons.Default.ShoppingCart,
                    accentColor = NavyLight,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "سود خالص",
                    amount = CurrencyFormatter.formatAmount(metrics.netProfit, currency),
                    icon = Icons.Default.MonetizationOn,
                    accentColor = if (metrics.netProfit >= 0) EmeraldSuccess else RoseExpense,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "مجموع هزینه‌ها",
                    amount = CurrencyFormatter.formatAmount(metrics.totalExpenses, currency),
                    icon = Icons.Default.AccountBalanceWallet,
                    accentColor = RoseExpense,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "وضعیت فعلی کسب‌وکار (مستقل از بازه انتخابی)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "موجودی نقد و بانک",
                    amount = CurrencyFormatter.formatAmount(metrics.totalCashAndBank, currency),
                    icon = Icons.Default.AccountBalance,
                    accentColor = if (metrics.totalCashAndBank < 0L) RoseExpense else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "ارزش موجودی مثبت انبار",
                    amount = CurrencyFormatter.formatAmount(metrics.inventoryValue, currency),
                    icon = Icons.Default.Inventory2,
                    accentColor = CyanAccent,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "بهای برآوردی کسری موجودی",
                    amount = CurrencyFormatter.formatAmount(metrics.inventoryShortfallCost, currency),
                    icon = Icons.Default.Warning,
                    accentColor = if (metrics.negativeStockProductCount > 0) RoseExpense else CyanAccent,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "کالاهای دارای موجودی منفی",
                    amount = CurrencyFormatter.formatInput(metrics.negativeStockProductCount.toString()),
                    icon = Icons.Default.Inventory2,
                    accentColor = if (metrics.negativeStockProductCount > 0) RoseExpense else CyanAccent,
                    modifier = Modifier.weight(1f)
                )
            }
            if (metrics.unreconciledShortageProductCount > 0) {
                Text(
                    text = "${CurrencyFormatter.formatInput(metrics.unreconciledShortageProductCount.toString())} کالا با لایه‌های کسری FIFO تطبیق کامل ندارند؛ ارزش این موارد بر اساس بهای خرید فعلی برآورد شده است.",
                    style = MaterialTheme.typography.labelSmall,
                    color = RoseExpense
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "مطالبات از طرف‌حساب‌ها",
                    amount = CurrencyFormatter.formatAmount(metrics.totalReceivables, currency),
                    icon = Icons.Default.CallReceived,
                    accentColor = AmberWarning,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "بدهی به طرف‌حساب‌ها",
                    amount = CurrencyFormatter.formatAmount(metrics.totalPayables, currency),
                    icon = Icons.Default.CallMade,
                    accentColor = RoseExpense,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard(
                    title = "چک‌های در انتظار وصول",
                    amount = "${CurrencyFormatter.formatAmount(metrics.pendingChequesAmount, currency)} (${CurrencyFormatter.formatInput(metrics.pendingChequeCount.toString())} فقره)",
                    icon = Icons.Default.ReceiptLong,
                    accentColor = AmberWarning,
                    modifier = Modifier.weight(1f)
                )
                MetricCard(
                    title = "فاکتورهای پرداخت‌نشده",
                    amount = "${CurrencyFormatter.formatInput(metrics.unpaidInvoiceCount.toString())} فاکتور",
                    icon = Icons.Default.Receipt,
                    accentColor = RoseExpense,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 5. Visual Comparison Chart
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "نمودار مقایسه فروش و خرید",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    val sales = metrics.totalSales.toFloat()
                    val purchases = metrics.totalPurchases.toFloat()
                    val expenses = metrics.totalExpenses.toFloat()
                    val maxVal = maxOf(sales, purchases, expenses, 1000f)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        ChartBar(label = "فروش", value = sales, maxValue = maxVal, color = EmeraldSuccess)
                        ChartBar(label = "خرید", value = purchases, maxValue = maxVal, color = NavyLight)
                        ChartBar(label = "هزینه", value = expenses, maxValue = maxVal, color = RoseExpense)
                    }
                }
            }
        }

        // 6. Low Stock Warning Alert
        if (lowStockProducts.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AmberWarning.copy(alpha = 0.12f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = AmberWarning)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "هشدار کمبود موجودی (${CurrencyFormatter.formatInput(lowStockProducts.size.toString())} کالا)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AmberWarning
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        lowStockProducts.take(3).forEach { product ->
                            Text(
                                text = "• ${product.name}: موجودی ${CurrencyFormatter.formatQuantity(product.currentStock, product.unit)} (حداقل: ${CurrencyFormatter.formatQuantity(product.minStockAlert)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if (lowStockProducts.size > 3) {
                            TextButton(onClick = { viewModel.selectTab(ScreenTab.PRODUCTS) }) {
                                Text("مشاهده همه کالاها در انبار")
                            }
                        }
                    }
                }
            }
        }

        // 7. Notes & Reminders Alert Card (دفترچه یادداشت و یادآوری)
        if (pendingNotes.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.StickyNote2, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "دفترچه یادداشت و یادآوری‌ها (${CurrencyFormatter.formatInput(pendingNotes.size.toString())})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            TextButton(
                                onClick = { viewModel.selectTab(ScreenTab.NOTES) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("مشاهده همه", fontSize = 11.sp)
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        pendingNotes.take(3).forEach { note ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "• " + (if (note.isPrivateReminder) "یادآوری خصوصی" else note.title) + if (!note.isPrivateReminder && note.isPinned) " 📌" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (note.isPinned) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.weight(1f)
                                )
                                if (note.dueDateShamsi.isNotBlank()) {
                                    Text(
                                        text = PersianDateHelper.toPersianDigits(note.dueDateShamsi),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 8. Recent Invoices
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "آخرین فاکتورهای ثبت شده",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { viewModel.selectTab(ScreenTab.INVOICES) }) {
                    Text("مشاهده همه")
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
        }

        if (recentInvoices.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "هنوز فاکتوری ثبت نشده است.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(recentInvoices.take(5)) { invoice ->
                InvoiceItemCard(
                    invoice = invoice,
                    currency = currency,
                    onClick = { viewModel.openInvoicePreview(invoice.id) }
                )
            }
        }
    }
}

@Composable
fun MetricCard(
    title: String,
    amount: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = amount,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun ChartBar(
    label: String,
    value: Float,
    maxValue: Float,
    color: Color
) {
    val barHeightRatio = (value / maxValue).coerceIn(0.08f, 1f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(60.dp)
    ) {
        Box(
            modifier = Modifier
                .height(80.dp)
                .fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barW = 28.dp.toPx()
                val barH = size.height * barHeightRatio
                val left = (size.width - barW) / 2
                val top = size.height - barH
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, top),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun InvoiceItemCard(
    invoice: Invoice,
    currency: String,
    onClick: () -> Unit
) {
    val isSale = invoice.type == "فروش"
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (isSale) EmeraldSuccess.copy(alpha = 0.15f) else NavyLight.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isSale) Icons.Default.CallMade else Icons.Default.CallReceived,
                        contentDescription = null,
                        tint = if (isSale) EmeraldSuccess else NavyLight,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "${invoice.type} #${PersianDateHelper.toPersianDigits(invoice.invoiceNumber)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${invoice.customerName} • ${PersianDateHelper.toPersianDigits(invoice.dateShamsi)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = CurrencyFormatter.formatAmount(invoice.finalTotal, currency),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isSale) EmeraldSuccess else MaterialTheme.colorScheme.primary
                )
                val statusText = when (invoice.status) {
                    "باطل شده" -> "باطل شده"
                    "پیش‌نویس" -> "پیش‌نویس"
                    else -> if (invoice.remainingBalance > 0) "مانده: ${CurrencyFormatter.formatAmount(invoice.remainingBalance, currency)}" else "تسویه شده"
                }
                val statusColor = when {
                    invoice.status == "باطل شده" -> RoseExpense
                    invoice.remainingBalance > 0 -> AmberWarning
                    else -> EmeraldSuccess
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor
                )
            }
        }
    }
}
