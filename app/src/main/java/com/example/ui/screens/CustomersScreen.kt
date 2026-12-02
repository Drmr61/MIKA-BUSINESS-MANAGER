package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.Customer
import com.example.data.local.FinancialTransaction
import com.example.data.local.Invoice
import com.example.data.local.PaymentMethod
import com.example.data.repository.BusinessRepository
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.calculatePartyBalanceTotals
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@Composable
fun CustomersScreen(viewModel: BusinessViewModel) {
    val context = LocalContext.current
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("همه") } // همه, مشتریان, تأمین‌کنندگان, بدهکاران, بستانکاران

    val editingCustomer by viewModel.editingCustomer.collectAsStateWithLifecycle()
    var viewLedgerCustomer by remember { mutableStateOf<Customer?>(null) }
    var customerPendingDelete by remember { mutableStateOf<Customer?>(null) }

    val filteredCustomers = remember(customers, searchQuery, selectedFilter) {
        customers.filter { c ->
            val matchesFilter = when (selectedFilter) {
                "همه" -> true
                "مشتریان" -> c.type == "مشتری" || c.type == "هر دو"
                "تأمین‌کنندگان" -> c.type == "تأمین‌کننده" || c.type == "هر دو"
                "بدهکاران" -> c.currentBalance > 0
                "بستانکاران" -> c.currentBalance < 0
                else -> true
            }
            val matchesSearch = if (searchQuery.isBlank()) true else {
                c.name.contains(searchQuery, ignoreCase = true) ||
                        c.phone.contains(searchQuery) ||
                        c.code.contains(searchQuery)
            }
            matchesFilter && matchesSearch
        }
    }

    val partyBalances = remember(customers) {
        calculatePartyBalanceTotals(customers)
    }
    val totalReceivables = partyBalances.receivables
    val totalPayables = partyBalances.payables

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = { viewModel.openCustomerDialog() },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("add_customer_fab")
            ) {
                Icon(Icons.Default.PersonAdd, contentDescription = "Add Customer")
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            // Debt / Credit Summary Header
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text("مجموع مطالبات ما از طرف‌حساب‌ها", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = CurrencyFormatter.formatAmount(totalReceivables, currency),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("مجموع بدهی ما به طرف‌حساب‌ها", style = MaterialTheme.typography.labelMedium)
                        Text(
                            text = CurrencyFormatter.formatAmount(totalPayables, currency),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = RoseExpense
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("customer_search_input"),
                placeholder = { Text("جستجوی نام شخص، شماره تلفن یا کد...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Filter Chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("همه", "مشتریان", "تأمین‌کنندگان", "بدهکاران", "بستانکاران")) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // List of Customers
            if (filteredCustomers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.PeopleOutline,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "شخصی با این مشخصات یافت نشد.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 80.dp)
                ) {
                    items(filteredCustomers) { customer ->
                        CustomerCard(
                            customer = customer,
                            currency = currency,
                            onCall = {
                                if (customer.phone.isNotBlank()) {
                                    val intent = Intent(Intent.ACTION_DIAL).apply {
                                        data = Uri.parse("tel:${customer.phone}")
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            onSms = {
                                if (customer.phone.isNotBlank()) {
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        data = Uri.parse("smsto:${customer.phone}")
                                    }
                                    context.startActivity(intent)
                                }
                            },
                            onViewLedger = { viewLedgerCustomer = customer },
                            onEdit = { viewModel.openCustomerDialog(customer) },
                            onDelete = { customerPendingDelete = customer }
                        )
                    }
                }
            }
        }
    }

    // Customer Add / Edit Dialog
    if (editingCustomer != null) {
        CustomerEditDialog(
            initialCustomer = editingCustomer!!,
            onDismiss = { viewModel.closeCustomerDialog() },
            onSave = { updated -> viewModel.saveCustomer(updated) }
        )
    }

    // Confirm before deleting a customer; historical invoices retain their saved customer name.
    customerPendingDelete?.let { customer ->
        AlertDialog(
            onDismissRequest = { customerPendingDelete = null },
            title = { Text("تأیید حذف طرف حساب") },
            text = {
                Text("آیا مطمئن هستید «${customer.name}» حذف شود؟ اگر مانده یا سابقه فاکتور، تراکنش یا چک داشته باشد، حذف برای حفظ سوابق مالی انجام نمی‌شود.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteCustomer(customer)
                        customerPendingDelete = null
                    }
                ) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { customerPendingDelete = null }) { Text("انصراف") }
            }
        )
    }

    // Customer Account Ledger Dialog
    if (viewLedgerCustomer != null) {
        CustomerLedgerDialog(
            customer = viewLedgerCustomer!!,
            currency = currency,
            viewModel = viewModel,
            onDismiss = { viewLedgerCustomer = null }
        )
    }
}

@Composable
fun CustomerCard(
    customer: Customer,
    currency: String,
    onCall: () -> Unit,
    onSms: () -> Unit,
    onViewLedger: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = customer.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                text = customer.type,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    if (customer.phone.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "تلفن: ${PersianDateHelper.toPersianDigits(customer.phone)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (customer.address.isNotBlank()) {
                        Text(
                            text = "آدرس: ${customer.address.take(40)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Balance Badge
                val (balText, balColor) = when {
                    customer.currentBalance > 0 -> "بدهکار: ${CurrencyFormatter.formatAmount(customer.currentBalance, currency)}" to RoseExpense
                    customer.currentBalance < 0 -> "بستانکار: ${CurrencyFormatter.formatAmount(-customer.currentBalance, currency)}" to MaterialTheme.colorScheme.primary
                    else -> "تسویه شده" to EmeraldSuccess
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = balColor.copy(alpha = 0.15f)
                ) {
                    Text(
                        text = balText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = balColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Divider()
            Spacer(modifier = Modifier.height(6.dp))

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Call / SMS
                Row {
                    if (customer.phone.isNotBlank()) {
                        IconButton(onClick = onCall, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Phone, contentDescription = "Call", tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = onSms, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Default.Chat, contentDescription = "SMS", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                // Ledger, Edit, Delete
                Row {
                    OutlinedButton(
                        onClick = onViewLedger,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Default.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("گردش حساب", fontSize = 11.sp)
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    }

                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = RoseExpense, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun CustomerEditDialog(
    initialCustomer: Customer,
    onDismiss: () -> Unit,
    onSave: (Customer) -> Unit
) {
    var name by remember { mutableStateOf(initialCustomer.name) }
    var code by remember { mutableStateOf(initialCustomer.code) }
    var phone by remember { mutableStateOf(initialCustomer.phone) }
    var altPhone by remember { mutableStateOf(initialCustomer.altPhone) }
    var address by remember { mutableStateOf(initialCustomer.address) }
    var type by remember { mutableStateOf(initialCustomer.type) } // مشتری, تأمین‌کننده, هر دو
    var creditLimit by remember { mutableStateOf(CurrencyFormatter.formatInput(initialCustomer.creditLimit.toString())) }
    var notes by remember { mutableStateOf(initialCustomer.notes) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialCustomer.id == 0L) "تعریف طرف حساب جدید" else "ویرایش طرف حساب") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text("نوع طرف حساب:", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("مشتری", "تأمین‌کننده", "هر دو").forEach { t ->
                            FilterChip(
                                selected = type == t,
                                onClick = { type = t },
                                label = { Text(t) }
                            )
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("نام شخص یا شرکت *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = phone,
                            onValueChange = { phone = it },
                            label = { Text("شماره همراه") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text("کد حساب") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = altPhone,
                        onValueChange = { altPhone = it },
                        label = { Text("شماره تماس جایگزین / ثابت") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                item {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("آدرس") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )
                }
                item {
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("توضیحات و یادداشت‌ها") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onSave(
                            initialCustomer.copy(
                                name = name.trim(),
                                code = code.trim(),
                                phone = phone.trim(),
                                altPhone = altPhone.trim(),
                                address = address.trim(),
                                type = type,
                                creditLimit = CurrencyFormatter.parseLongInput(creditLimit) ?: 0L,
                                notes = notes.trim()
                            )
                        )
                    }
                }
            ) {
                Text("ذخیره")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )
}

@Composable
private fun CustomerInvoiceLedgerItem(invoice: Invoice, currency: String, viewModel: BusinessViewModel) {
    val items by remember(invoice.id) { viewModel.repository.getItemsForInvoice(invoice.id) }.collectAsState(initial = emptyList())
    val payments by remember(invoice.id) { viewModel.repository.getPaymentsForInvoice(invoice.id) }.collectAsState(initial = emptyList())
    val invoiceTransactions by remember(invoice.id, invoice.invoiceNumber) {
        viewModel.repository.getTransactionsForInvoice(invoice.invoiceNumber)
    }.collectAsState(initial = emptyList())
    val chequeHistory = remember(invoiceTransactions) {
        BusinessRepository.filterInvoiceChequeHistoryTransactions(invoiceTransactions)
    }
    val reversalHistory = remember(invoiceTransactions) {
        BusinessRepository.filterInvoiceReversalTransactions(invoiceTransactions)
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("${invoice.type} #${PersianDateHelper.toPersianDigits(invoice.invoiceNumber)}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text(PersianDateHelper.toPersianDigits(invoice.dateShamsi), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("جمع: ${CurrencyFormatter.formatAmount(invoice.finalTotal, currency)}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    if (invoice.paidAmount > 0L) {
                        Text("پرداخت‌شده: ${CurrencyFormatter.formatAmount(invoice.paidAmount, currency)}", fontSize = 10.sp, color = EmeraldSuccess)
                    }
                    if (invoice.remainingBalance > 0) {
                        Text("مانده: ${CurrencyFormatter.formatAmount(invoice.remainingBalance, currency)}", fontSize = 11.sp, color = RoseExpense)
                    } else if (invoice.status == "قطعی") {
                        Text("تسویه کامل", fontSize = 10.sp, color = EmeraldSuccess)
                    }
                }
            }
            if (items.isNotEmpty()) {
                Divider()
                Text("ریز اقلام:", fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                items.forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${line.productName}  (${CurrencyFormatter.formatQuantity(line.quantity, line.unit)} × ${CurrencyFormatter.formatAmount(line.unitPrice, currency)})", fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text(CurrencyFormatter.formatAmount(line.totalPrice, currency), fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (payments.isNotEmpty()) {
                Divider()
                Text("پرداخت‌های ثبت‌شده برای این فاکتور:", fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                payments.forEach { payment ->
                    val method = when (payment.method) {
                        "کارتخوان" -> "کارتخوان ${payment.bankAccountTitle}"
                        "حواله_بانکی" -> "حواله بانکی ${payment.bankAccountTitle}"
                        "چک" -> "چک ${PersianDateHelper.toPersianDigits(payment.trackingNumber)}"
                        PaymentMethod.RECEIVED_CHEQUE -> "چک دریافتی"
                        else -> payment.method
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(method, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        Text(CurrencyFormatter.formatAmount(payment.amount, currency), fontSize = 10.sp, color = EmeraldSuccess)
                    }
                }
            } else if (invoice.paidAmount > 0L) {
                Divider()
                Text("پرداخت ثبت‌شده برای این فاکتور:", fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("تسویه (${invoice.paymentMethod})", fontSize = 10.sp, modifier = Modifier.weight(1f))
                    Text(CurrencyFormatter.formatAmount(invoice.paidAmount, currency), fontSize = 10.sp, color = EmeraldSuccess)
                }
            }
            if (chequeHistory.isNotEmpty()) {
                Divider()
                Text(
                    "تاریخچه رویدادهای چرخه چک (وصول، برگشت، استرداد و ابطال):",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp
                )
                chequeHistory.forEach { event ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(Modifier.weight(1f)) {
                            val eventTitle = when (event.type) {
                                "برگشت_چک_وصول_نشده" -> "برگشت چک پیش از وصول بانکی"
                                "استرداد_چک_وصول_نشده" -> "استرداد چک پیش از وصول بانکی"
                                "ابطال_چک_وصول_نشده" -> "ابطال چک پیش از وصول بانکی"
                                "واگذاری_چک_دریافتی" -> "واگذاری فیزیکی چک به شخص ثالث"
                                else -> event.type.replace("_", " ")
                            }
                            Text(eventTitle, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "${PersianDateHelper.toPersianDigits(event.dateShamsi)} • ${event.description}",
                                fontSize = 9.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            CurrencyFormatter.formatAmount(event.amount, currency),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            if (reversalHistory.isNotEmpty()) {
                Divider()
                Text(
                    "تاریخچه برگشت‌های مالی و اصلاح پرداخت‌ها:",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp
                )
                reversalHistory.forEach { event ->
                    val originalEvent = event.reversalOfTransactionId?.let { originalId ->
                        invoiceTransactions.firstOrNull { it.id == originalId }
                    }
                    val (title, sign, color) = when (event.type) {
                        "برگشت_دریافت_از_مشتری" ->
                            Triple("برگشت دریافت از مشتری", "− ", RoseExpense)
                        "برگشت_دریافت_از_تأمین_کننده" ->
                            Triple("برگشت دریافت از تأمین‌کننده", "− ", RoseExpense)
                        "برگشت_پرداخت_به_تأمین_کننده" ->
                            Triple("برگشت پرداخت به تأمین‌کننده", "+ ", EmeraldSuccess)
                        "برگشت_پرداخت_به_مشتری" ->
                            Triple("برگشت پرداخت به مشتری", "+ ", EmeraldSuccess)
                        "ابطال_دریافت_چک_از_مشتری" ->
                            Triple("ابطال رویداد دریافت چک", "", MaterialTheme.colorScheme.onSurface)
                        else -> Triple(event.type.replace("_", " "), "", MaterialTheme.colorScheme.onSurface)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(title, fontSize = 10.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Text(
                                sign + CurrencyFormatter.formatAmount(event.amount, currency),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = color
                            )
                        }
                        Text(
                            "${PersianDateHelper.toPersianDigits(event.dateShamsi)} • اصل تراکنش: ${event.reversalOfTransactionId} • ${event.description}",
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            originalEvent?.let { original ->
                                "تراکنش اصلی: ${original.type.replace("_", " ")} • ${CurrencyFormatter.formatAmount(original.amount, currency)} • ${PersianDateHelper.toPersianDigits(original.dateShamsi)}"
                            } ?: "تراکنش اصلی در سوابق این فاکتور پیدا نشد.",
                            fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CustomerLedgerDialog(
    customer: Customer,
    currency: String,
    viewModel: BusinessViewModel,
    onDismiss: () -> Unit
) {
    val customerInvoicesFlow = remember(customer.id) {
        viewModel.repository.getInvoicesByCustomer(customer.id)
    }
    val customerTxsFlow = remember(customer.id) {
        viewModel.repository.getTransactionsForCustomer(customer.id)
    }

    val invoices by customerInvoicesFlow.collectAsState(initial = emptyList())
    val transactions by customerTxsFlow.collectAsState(initial = emptyList())
    val directTransactions = remember(invoices, transactions) {
        BusinessRepository.filterDirectCustomerTransactions(invoices, transactions)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("پرونده و صورت‌حساب: ${customer.name}")
                val balLabel = when {
                    customer.currentBalance > 0 -> "بدهکار به ما: ${CurrencyFormatter.formatAmount(customer.currentBalance, currency)}"
                    customer.currentBalance < 0 -> "بستانکار از ما: ${CurrencyFormatter.formatAmount(-customer.currentBalance, currency)}"
                    else -> "تسویه حساب شده"
                }
                Text(
                    text = balLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (customer.currentBalance > 0) RoseExpense else MaterialTheme.colorScheme.primary
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text("فاکتورهای صادر شده:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                if (invoices.isEmpty()) {
                    item {
                        Text("فاکتوری ثبت نشده است.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    items(invoices, key = { it.id }) { inv ->
                        CustomerInvoiceLedgerItem(invoice = inv, currency = currency, viewModel = viewModel)
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("تراکنش‌های مستقیم طرف حساب:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                if (directTransactions.isEmpty()) {
                    item {
                        Text("تراکنش مستقیم مستقلی ثبت نشده است.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    items(directTransactions, key = { it.id }) { tx ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val transactionTitle = when (tx.type) {
                                        "مانده_افتتاحیه_طرف_حساب" -> "مانده افتتاحیه طرف حساب"
                                        "دریافت_چک_از_مشتری" -> "دریافت چک از مشتری (در انتظار وصول)"
                                        "وصول_چک_دریافتی" -> "واریز چک دریافتی به بانک (بدون تغییر دوباره مانده مشتری)"
                                        "برگشت_وصول_چک" -> "برگشت وجه چک از حساب بانکی"
                                        "برگشت_دریافت_چک_از_مشتری" -> "برگشت اثر رسید چک در حساب مشتری"
                                        "واگذاری_چک_دریافتی" -> "واگذاری فیزیکی چک به شخص ثالث"
                                        "برگشت_چک_وصول_نشده" -> "برگشت چک پیش از وصول بانکی"
                                        "استرداد_چک_وصول_نشده" -> "استرداد چک پیش از وصول بانکی"
                                        "ابطال_چک_وصول_نشده" -> "ابطال چک پیش از وصول بانکی"
                                        else -> tx.type.replace("_", " ")
                                    }
                                    Text(transactionTitle, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text("${PersianDateHelper.toPersianDigits(tx.dateShamsi)} • ${tx.description}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val amountPrefix = when {
                                    tx.type == "مانده_افتتاحیه_طرف_حساب" &&
                                        tx.description.contains("بستانکار از ما") -> "- "
                                    tx.type == "مانده_افتتاحیه_طرف_حساب" &&
                                        tx.description.contains("بدهکار به ما") -> "+ "
                                    tx.type.startsWith("دریافت") -> "+ "
                                    tx.type in setOf(
                                        "وصول_چک_دریافتی",
                                        "واگذاری_چک_دریافتی",
                                        "برگشت_چک_وصول_نشده",
                                        "استرداد_چک_وصول_نشده",
                                        "ابطال_چک_وصول_نشده"
                                    ) -> ""
                                    else -> "- "
                                }
                                Text(
                                    amountPrefix + CurrencyFormatter.formatAmount(tx.amount, currency),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = when {
                                        tx.type.startsWith("دریافت") -> EmeraldSuccess
                                        tx.type == "مانده_افتتاحیه_طرف_حساب" &&
                                            tx.description.contains("بدهکار به ما") -> EmeraldSuccess
                                        tx.type in setOf(
                                            "وصول_چک_دریافتی",
                                            "واگذاری_چک_دریافتی",
                                            "برگشت_چک_وصول_نشده",
                                            "استرداد_چک_وصول_نشده",
                                            "ابطال_چک_وصول_نشده"
                                        ) -> MaterialTheme.colorScheme.primary
                                        else -> RoseExpense
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("بستن")
            }
        }
    )
}
