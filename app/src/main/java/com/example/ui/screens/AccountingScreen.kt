package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.BankAccount
import com.example.data.local.Cheque
import com.example.data.local.ChequeBook
import com.example.data.local.ChequeStatus
import com.example.data.local.ChequeType
import com.example.data.local.Customer
import com.example.data.local.FinancialTransaction
import com.example.data.local.PaymentMethod
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NavyLight
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.calculateSafeLongSum
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@Composable
fun AccountingScreen(viewModel: BusinessViewModel) {
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val cheques by viewModel.cheques.collectAsStateWithLifecycle()
    val receivableCheques by viewModel.receivableCheques.collectAsStateWithLifecycle()
    val payableCheques by viewModel.payableCheques.collectAsStateWithLifecycle()
    val pendingChequeCount by viewModel.pendingChequeCount.collectAsStateWithLifecycle()
    val totalPendingAmount by viewModel.totalPendingAmount.collectAsStateWithLifecycle()
    val pendingPayableChequeCount by viewModel.pendingPayableChequeCount.collectAsStateWithLifecycle()
    val totalPendingPayableAmount by viewModel.totalPendingPayableAmount.collectAsStateWithLifecycle()
    val chequeBooks by viewModel.chequeBooks.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    var selectedTab by remember { mutableStateOf(0) } // 0: تراکنش‌ها, 1: حساب‌ها, 2: چک‌های دریافتی, 3: چک‌های پرداختی, 4: دسته‌چک‌ها
    var circulationType by remember { mutableStateOf("همه") }
    var circulationStatus by remember { mutableStateOf("همه") }
    var circulationSearch by remember { mutableStateOf("") }
    var selectedCirculationBookId by remember { mutableStateOf<Long?>(null) }
    var chequeFilter by remember { mutableStateOf("همه") }
    var payableChequeFilter by remember { mutableStateOf("همه") }
    var transferTargetCheque by remember { mutableStateOf<Cheque?>(null) }
    var transferRecipient by remember { mutableStateOf("") }
    var transferDate by remember { mutableStateOf(PersianDateHelper.getTodayPersianString()) }
    var transferNotes by remember { mutableStateOf("") }
    var transferAsExpense by remember { mutableStateOf(false) }
    var transferExpenseCategory by remember { mutableStateOf("متفرقه") }
    var accountPendingDelete by remember { mutableStateOf<BankAccount?>(null) }
    var statementAccount by remember { mutableStateOf<BankAccount?>(null) }
    var statementTransactions by remember { mutableStateOf<List<FinancialTransaction>>(emptyList()) }

    LaunchedEffect(statementAccount?.id, transactions) {
        val selectedAccount = statementAccount
        statementTransactions = if (selectedAccount == null) emptyList()
        else viewModel.repository.getTransactionsForAccountDirect(selectedAccount.id)
    }
    var chequePendingDelete by remember { mutableStateOf<Cheque?>(null) }
    var chequePendingVoid by remember { mutableStateOf<Cheque?>(null) }
    var pendingBookLeafVoid by remember { mutableStateOf<Pair<ChequeBook, Long>?>(null) }

    val showTransactionDialog by viewModel.showTransactionDialog.collectAsStateWithLifecycle()
    val transactionDialogType by viewModel.transactionDialogType.collectAsStateWithLifecycle()
    val showTransferDialog by viewModel.showTransferDialog.collectAsStateWithLifecycle()
    val editingAccount by viewModel.editingAccount.collectAsStateWithLifecycle()
    val editingCheque by viewModel.editingCheque.collectAsStateWithLifecycle()
    val clearingCheque by viewModel.clearingCheque.collectAsStateWithLifecycle()
    val bouncingCheque by viewModel.bouncingCheque.collectAsStateWithLifecycle()
    val editingChequeBook by viewModel.editingChequeBook.collectAsStateWithLifecycle()

    val totalCashAndBankResult = remember(accounts) {
        calculateSafeLongSum(accounts.map { it.currentBalance })
    }
    val totalCashAndBank = totalCashAndBankResult.value

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        // Total Balances Banner
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "مجموع موجودی نقد و بانک‌ها",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = CurrencyFormatter.formatAmount(totalCashAndBank, currency),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                if (totalCashAndBankResult.overflowed) {
                    Text(
                        "هشدار: جمع مانده حساب‌ها از محدوده عددی قابل نمایش خارج شده است.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Action Buttons Grid
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { viewModel.openTransactionDialog("هزینه") },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseExpense),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).testTag("record_expense_button")
                ) {
                    Icon(Icons.Default.MoneyOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("ثبت هزینه", fontSize = 12.sp)
                }

                Button(
                    onClick = { viewModel.openTransactionDialog("دریافت_از_مشتری") },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("دریافت وجه", fontSize = 12.sp)
                }
            }

            Button(
                onClick = { viewModel.openTransactionDialog("پرداخت_به_تأمین_کننده") },
                colors = ButtonDefaults.buttonColors(containerColor = RoseExpense),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().testTag("record_supplier_payment_button")
            ) {
                Icon(Icons.Default.Payments, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("پرداخت مستقیم به تأمین‌کننده", fontSize = 12.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.openTransferDialog() },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.SyncAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("انتقال وجه", fontSize = 12.sp)
                }

                Button(
                    onClick = { viewModel.openAccountDialog(null) },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f).testTag("add_bank_account_button")
                ) {
                    Icon(Icons.Default.AccountBalance, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("+ حساب / بانک جدید", fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Tab Selector: Transactions, Accounts, Receivable Cheques, Payable Cheques
        ScrollableTabRow(selectedTabIndex = selectedTab) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("تراکنش‌ها") }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("صندوق و بانک‌ها") }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("چک‌های دریافتی")
                        if (pendingChequeCount > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Badge(containerColor = Color(0xFFD97706)) {
                                Text(CurrencyFormatter.formatInput(pendingChequeCount.toString()))
                            }
                        }
                    }
                }
            )
            Tab(
                selected = selectedTab == 3,
                onClick = { selectedTab = 3 },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("چک‌های پرداختی")
                        if (pendingPayableChequeCount > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Badge(containerColor = RoseExpense) {
                                Text(CurrencyFormatter.formatInput(pendingPayableChequeCount.toString()))
                            }
                        }
                    }
                }
            )
            Tab(
                selected = selectedTab == 4,
                onClick = { selectedTab = 4 },
                text = { Text("دسته‌چک‌ها") }
            )
            Tab(
                selected = selectedTab == 5,
                onClick = { selectedTab = 5 },
                text = { Text("گردش چک‌ها") }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (selectedTab) {
            0 -> {
                // Transactions List
                if (transactions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("هیچ تراکنش مالی ثبت نشده است.", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(bottom = 80.dp)
                    ) {
                        items(transactions) { tx ->
                            TransactionItemCard(tx = tx, currency = currency)
                        }
                    }
                }
            }
            1 -> {
                // Bank Accounts & Cash Drawer
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("حساب‌های بانکی، کارتخوان‌ها و صندوق‌ها", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        val activeCount = accounts.count { it.isActive }
                        Text(
                            "${CurrencyFormatter.formatInput(activeCount.toString())} حساب فعال از مجموع ${CurrencyFormatter.formatInput(accounts.size.toString())} حساب",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = { viewModel.openAccountDialog(null) },
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("افزودن حساب / بانک", fontSize = 11.sp)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (accounts.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("هیچ حساب بانکی یا صندوقی ثبت نشده است.", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 80.dp)
                    ) {
                        items(accounts) { account ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (account.isActive) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            val icon = when (account.type) {
                                                "صندوق" -> Icons.Default.Savings
                                                "کارتخوان" -> Icons.Default.CreditCard
                                                else -> Icons.Default.AccountBalance
                                            }
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = account.type,
                                                tint = if (account.isActive) MaterialTheme.colorScheme.primary else Color.Gray,
                                                modifier = Modifier.size(24.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text(
                                                        text = account.title,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.Bold,
                                                        color = if (account.isActive) MaterialTheme.colorScheme.onSurface else Color.Gray
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    // Active / Inactive Badge
                                                    Surface(
                                                        shape = RoundedCornerShape(6.dp),
                                                        color = if (account.isActive) EmeraldSuccess.copy(alpha = 0.15f) else Color.Gray.copy(alpha = 0.2f)
                                                    ) {
                                                        Text(
                                                            text = if (account.isActive) "فعال" else "غیرفعال",
                                                            color = if (account.isActive) EmeraldSuccess else Color.Gray,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                                if (account.bankName.isNotBlank()) {
                                                    Text(
                                                        text = "بانک: ${account.bankName} (${account.type})",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                } else {
                                                    Text(
                                                        text = "نوع: ${account.type}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }

                                        Text(
                                            text = CurrencyFormatter.formatAmount(account.currentBalance, currency),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = when {
                                                !account.isActive -> Color.Gray
                                                account.currentBalance < 0L -> RoseExpense
                                                else -> MaterialTheme.colorScheme.primary
                                            }
                                        )
                                    }

                                    // Account Numbers & Details if present
                                    if (account.accountNumber.isNotBlank() || account.cardNumber.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Divider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            if (account.accountNumber.isNotBlank()) {
                                                Text(
                                                    text = "حساب: ${PersianDateHelper.toPersianDigits(account.accountNumber)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (account.cardNumber.isNotBlank()) {
                                                Text(
                                                    text = "کارت: ${PersianDateHelper.toPersianDigits(account.cardNumber)}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Actions: Active Switch + Edit + Delete
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(
                                                checked = account.isActive,
                                                onCheckedChange = { viewModel.toggleAccountActiveStatus(account) },
                                                modifier = Modifier.height(28.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = if (account.isActive) "حساب فعال است" else "حساب غیرفعال است",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (account.isActive) EmeraldSuccess else Color.Gray
                                            )
                                        }

                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            TextButton(onClick = { statementAccount = account }) {
                                                Text("گردش حساب", fontSize = 11.sp)
                                            }
                                            IconButton(
                                                onClick = { viewModel.openAccountDialog(account) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(Icons.Default.Edit, contentDescription = "Edit Account", modifier = Modifier.size(18.dp))
                                            }
                                            if (accounts.size > 1) {
                                                IconButton(
                                                    onClick = { accountPendingDelete = account },
                                                    modifier = Modifier.size(32.dp)
                                                ) {
                                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete Account", tint = RoseExpense, modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            2 -> {
                // Cheque Management Cartable
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Pending Summary Banner
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF3C7)) // Light Amber
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "مجموع چک‌های در انتظار وصول",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF92400E)
                                )
                                Text(
                                    text = "${CurrencyFormatter.formatAmount(totalPendingAmount, currency)} (${CurrencyFormatter.formatInput(pendingChequeCount.toString())} فقره)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF92400E)
                                )
                            }
                            Button(
                                onClick = { viewModel.openChequeDialog(null) },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("ثبت چک جدید", fontSize = 11.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Status Filters
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            Pair("همه", "همه"),
                            Pair("در_انتظار_وصول", "در انتظار وصول"),
                            Pair("وصول_شده", "وصول شده"),
                            Pair("برگشتی", "برگشتی"),
                            Pair(ChequeStatus.TRANSFERRED, "خرج‌شده / واگذارشده")
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = chequeFilter == key,
                                onClick = { chequeFilter = key },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    val filteredCheques = remember(receivableCheques, chequeFilter) {
                        if (chequeFilter == "همه") receivableCheques else receivableCheques.filter { it.status == chequeFilter }
                    }

                    if (filteredCheques.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("هیچ چکی در این وضعیت ثبت نشده است.", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 80.dp)
                        ) {
                            items(filteredCheques) { ch ->
                                ChequeCard(
                                    cheque = ch,
                                    currency = currency,
                                    onClear = { viewModel.openClearChequeDialog(ch) },
                                    onBounce = { viewModel.openBounceChequeDialog(ch) },
                                    onDelete = { chequePendingDelete = ch },
                                    onTransfer = {
                                        transferTargetCheque = ch
                                        transferRecipient = ""
                                        transferDate = PersianDateHelper.getTodayPersianString()
                                        transferNotes = ""
                                        transferAsExpense = false
                                        transferExpenseCategory = "متفرقه"
                                    }
                                )
                            }
                        }
                    }
                }
            }
            3 -> {
                // Payable Cheques: outgoing cheques issued to suppliers
                Column(modifier = Modifier.fillMaxWidth()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = RoseExpense.copy(alpha = 0.10f))
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "مجموع چک‌های پرداختی در انتظار کسر از حساب",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RoseExpense
                                )
                                Text(
                                    text = "${CurrencyFormatter.formatAmount(totalPendingPayableAmount, currency)} (${CurrencyFormatter.formatInput(pendingPayableChequeCount.toString())} فقره)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = RoseExpense
                                )
                            }
                            Button(
                                onClick = { viewModel.openChequeDialog(null, defaultType = ChequeType.PAYABLE) },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = RoseExpense),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("ثبت چک پرداختی", fontSize = 11.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            Pair("همه", "همه"),
                            Pair(ChequeStatus.PENDING, "در انتظار"),
                            Pair(ChequeStatus.CLEARED, "وصول شده"),
                            Pair(ChequeStatus.BOUNCED, "برگشتی"),
                            Pair(ChequeStatus.VOIDED, "باطل")
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = payableChequeFilter == key,
                                onClick = { payableChequeFilter = key },
                                label = { Text(label, fontSize = 10.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    val filteredPayableCheques = remember(payableCheques, payableChequeFilter) {
                        if (payableChequeFilter == "همه") payableCheques
                        else payableCheques.filter { it.status == payableChequeFilter }
                    }
                    if (filteredPayableCheques.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("چک پرداختی در این وضعیت ثبت نشده است.", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 80.dp)
                        ) {
                            items(filteredPayableCheques) { ch ->
                                ChequeCard(
                                    cheque = ch,
                                    currency = currency,
                                    onClear = { viewModel.openClearChequeDialog(ch) },
                                    onBounce = { viewModel.openBounceChequeDialog(ch) },
                                    onDelete = { viewModel.deleteCheque(ch) },
                                    onVoid = { viewModel.voidCheque(ch.id, "ابطال چک صادره توسط کاربر") }
                                )
                            }
                        }
                    }
                }
            }
            4 -> {
                // Cheque Books (دسته‌چک‌ها)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "مدیریت و کنترل برگه‌های دسته‌چک صیادی",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                val activeChequeBooks = chequeBooks.count { it.isActive }
                                Text(
                                    text = "${CurrencyFormatter.formatInput(activeChequeBooks.toString())} دسته‌چک فعال (${CurrencyFormatter.formatInput(chequeBooks.size.toString())} کل)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Button(
                                onClick = { viewModel.openChequeBookDialog(null) },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("افزودن دسته‌چک", fontSize = 11.sp)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (chequeBooks.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("هیچ دسته‌چکی تعریف نشده است.", style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 80.dp)
                        ) {
                            items(chequeBooks) { cb ->
                                ChequeBookCard(
                                    chequeBook = cb,
                                    issuedCheques = payableCheques.filter { it.chequeBookId == cb.id },
                                    onEdit = { viewModel.openChequeBookDialog(cb) },
                                    onDelete = { viewModel.deleteChequeBook(cb) }
                                )
                            }
                        }
                    }
                }
            }
            5 -> {
                val today = remember { PersianDateHelper.getTodayPersianString() }
                val filteredCirculationCheques = remember(cheques, circulationType, circulationStatus, circulationSearch, today) {
                    cheques.filter { cheque ->
                        val typeMatches = when (circulationType) {
                            "دریافتی" -> cheque.type == ChequeType.RECEIVABLE
                            "پرداختی" -> cheque.type == ChequeType.PAYABLE
                            else -> true
                        }
                        val dueDate = PersianDateHelper.toEnglishDigits(cheque.dueDateShamsi)
                        val dueState = when {
                            cheque.status != ChequeStatus.PENDING -> ""
                            dueDate.isBlank() -> "سررسید نامشخص"
                            dueDate > today -> "قبل از سررسید"
                            else -> "سررسید گذشته"
                        }
                        val statusMatches = when (circulationStatus) {
                            "همه" -> true
                            "قبل از سررسید" -> dueState == "قبل از سررسید"
                            "سررسید گذشته" -> dueState == "سررسید گذشته"
                            "سررسید نامشخص" -> dueState == "سررسید نامشخص"
                            "پاس‌شده" -> cheque.status == ChequeStatus.CLEARED
                            "برگشتی" -> cheque.status == ChequeStatus.BOUNCED
                            "باطل‌شده" -> cheque.status == ChequeStatus.VOIDED
                            "واگذارشده" -> cheque.status == ChequeStatus.TRANSFERRED
                            "مستردشده" -> cheque.status == ChequeStatus.REFUNDED
                            else -> true
                        }
                        val query = circulationSearch.trim()
                        val normalizedQuery = PersianDateHelper.toEnglishDigits(query)
                        val searchMatches = query.isBlank() ||
                            PersianDateHelper.toEnglishDigits(cheque.chequeNumber).contains(normalizedQuery, ignoreCase = true) ||
                            cheque.bankName.contains(query, ignoreCase = true) ||
                            cheque.customerName.contains(query, ignoreCase = true) ||
                            cheque.drawerName.contains(query, ignoreCase = true) ||
                            PersianDateHelper.toEnglishDigits(cheque.invoiceNumber).contains(normalizedQuery, ignoreCase = true)
                        typeMatches && statusMatches && searchMatches
                    }.sortedWith(compareBy<Cheque> { PersianDateHelper.toEnglishDigits(it.dueDateShamsi) }.thenBy { it.id })
                }

                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("نمای کلی چک‌های دریافتی، پرداختی و برگ‌های دسته‌چک", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("همه", "دریافتی", "پرداختی", "برگ‌های دسته‌چک").forEach { type ->
                            FilterChip(
                                selected = circulationType == type,
                                onClick = { circulationType = type; circulationStatus = "همه" },
                                label = { Text(type, fontSize = 11.sp) }
                            )
                        }
                    }

                    if (circulationType == "برگ‌های دسته‌چک") {
                        if (chequeBooks.isEmpty()) {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Text("هنوز دسته‌چکی ثبت نشده است.")
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                chequeBooks.forEach { book ->
                                    FilterChip(
                                        selected = (selectedCirculationBookId ?: chequeBooks.first().id) == book.id,
                                        onClick = { selectedCirculationBookId = book.id },
                                        label = { Text("${book.bankTitle} • ${book.seriesNumber}", fontSize = 10.sp) }
                                    )
                                }
                            }
                            val selectedBook = chequeBooks.firstOrNull { it.id == selectedCirculationBookId } ?: chequeBooks.first()
                            val issuedForBook = payableCheques.filter { it.chequeBookId == selectedBook.id }
                            val leafCount = (selectedBook.endNumber - selectedBook.startNumber + 1L).coerceAtLeast(0L)
                            val visibleLeafCount = minOf(leafCount, 5000L).toInt()
                            val issuedByLeafNumber = issuedForBook.mapNotNull { cheque ->
                                PersianDateHelper.toEnglishDigits(cheque.chequeNumber).toLongOrNull()
                                    ?.takeIf { it in selectedBook.startNumber..selectedBook.endNumber }
                                    ?.let { it to cheque }
                            }.toMap()
                            val rawVoidedLeafTokens = remember(selectedBook.id, selectedBook.voidedLeafNumbers) {
                                selectedBook.voidedLeafNumbers.split(',').filter { it.isNotBlank() }
                            }
                            val parsedVoidedLeafNumbers = rawVoidedLeafTokens.mapNotNull { it.trim().toLongOrNull() }
                            val voidedLeafNumbers = parsedVoidedLeafNumbers.toSet()
                            val unusedCount = (
                                leafCount - issuedByLeafNumber.size - voidedLeafNumbers.size
                            ).coerceAtLeast(0L)
                            val hasLeafRegisterMismatch =
                                selectedBook.totalLeaves.toLong() != leafCount ||
                                    issuedForBook.size != issuedByLeafNumber.size ||
                                    rawVoidedLeafTokens.size != parsedVoidedLeafNumbers.size ||
                                    parsedVoidedLeafNumbers.size != voidedLeafNumbers.size ||
                                    voidedLeafNumbers.any { it !in selectedBook.startNumber..selectedBook.endNumber } ||
                                    issuedByLeafNumber.keys.any { it in voidedLeafNumbers } ||
                                    selectedBook.usedLeaves != issuedForBook.size + voidedLeafNumbers.size
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))) {
                                Column(Modifier.fillMaxWidth().padding(10.dp)) {
                                    Text(selectedBook.bankTitle, fontWeight = FontWeight.Bold)
                                    Text("سری دسته‌چک: ${selectedBook.seriesNumber}")
                                    Text("کل برگ‌های بازه: ${CurrencyFormatter.formatInput(leafCount.toString())}")
                                    if (!hasLeafRegisterMismatch) {
                                        Text("استفاده‌نشده: ${CurrencyFormatter.formatInput(unusedCount.toString())}")
                                    } else {
                                        Text(
                                            "تعداد استفاده‌نشده نیازمند بررسی سوابق است؛ تعداد چک‌های ثبت‌شده: ${issuedForBook.size}",
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                            if (hasLeafRegisterMismatch) {
                                Text(
                                    "هشدار: اطلاعات تعداد برگ‌ها یا شماره چک‌های ثبت‌شده با سوابق دسته‌چک مطابقت کامل ندارد. تا رفع مغایرت، تعداد استفاده‌نشده قطعی نمایش داده نمی‌شود.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            if (leafCount > 5000L) {
                                Text("برای جلوگیری از کندی، در این صفحه حداکثر ۵۰۰۰ برگ نخست نمایش داده می‌شود.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                            }
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 80.dp)) {
                                items(visibleLeafCount) { index ->
                                    val leafNumber = selectedBook.startNumber + index
                                    val linkedCheque = issuedByLeafNumber[leafNumber]
                                    val leafVoided = leafNumber in voidedLeafNumbers
                                    val leafStatus = when {
                                        linkedCheque != null && linkedCheque.status == ChequeStatus.CLEARED -> "پاس‌شده"
                                        linkedCheque != null && linkedCheque.status == ChequeStatus.BOUNCED -> "برگشتی"
                                        linkedCheque != null && linkedCheque.status == ChequeStatus.VOIDED -> "باطل‌شده"
                                        linkedCheque != null && linkedCheque.status == ChequeStatus.TRANSFERRED -> "واگذارشده"
                                        linkedCheque != null && linkedCheque.status == ChequeStatus.REFUNDED -> "مستردشده"
                                        linkedCheque != null && PersianDateHelper.toEnglishDigits(linkedCheque.dueDateShamsi).isBlank() -> "صادرشده • سررسید نامشخص"
                                        linkedCheque != null && PersianDateHelper.toEnglishDigits(linkedCheque.dueDateShamsi) > today -> "صادرشده • قبل از سررسید"
                                        linkedCheque != null -> "صادرشده • سررسید گذشته"
                                        leafVoided -> "باطل‌شده • برگ سفید"
                                        else -> "استفاده‌نشده"
                                    }
                                    val leafColor = when {
                                        linkedCheque?.status == ChequeStatus.CLEARED -> EmeraldSuccess
                                        linkedCheque?.status == ChequeStatus.BOUNCED -> RoseExpense
                                        linkedCheque?.status == ChequeStatus.VOIDED || leafVoided -> Color.Gray
                                        linkedCheque == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                        else -> MaterialTheme.colorScheme.primary
                                    }
                                    Card {
                                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Column {
                                                Text("برگ شماره ${PersianDateHelper.toPersianDigits(leafNumber.toString())}", fontWeight = FontWeight.Bold)
                                                if (linkedCheque != null) Text(CurrencyFormatter.formatAmount(linkedCheque.amount, currency), style = MaterialTheme.typography.labelSmall)
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(leafStatus, color = leafColor, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                                if (linkedCheque == null && !leafVoided) {
                                                    TextButton(
                                                        onClick = { pendingBookLeafVoid = selectedBook to leafNumber },
                                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                                    ) {
                                                        Text("ابطال برگ", color = RoseExpense, fontSize = 10.sp)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = circulationSearch,
                            onValueChange = { circulationSearch = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("جست‌وجو: شماره چک، بانک یا طرف حساب") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                        )
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("همه", "قبل از سررسید", "سررسید گذشته", "سررسید نامشخص", "پاس‌شده", "برگشتی", "باطل‌شده", "واگذارشده", "مستردشده").forEach { status ->
                                FilterChip(selected = circulationStatus == status, onClick = { circulationStatus = status }, label = { Text(status, fontSize = 10.sp) })
                            }
                        }
                        Text("${CurrencyFormatter.formatInput(filteredCirculationCheques.size.toString())} چک", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (filteredCirculationCheques.isEmpty()) {
                            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { Text("چکی با این مشخصات پیدا نشد.") }
                        } else {
                            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 80.dp)) {
                                items(filteredCirculationCheques) { cheque ->
                                    if (cheque.status == ChequeStatus.PENDING) {
                                        val dueDate = PersianDateHelper.toEnglishDigits(cheque.dueDateShamsi)
                                        Text(
                                            if (dueDate > today) "هنوز موعد سررسید نرسیده است" else "موعد سررسید رسیده یا گذشته؛ وضعیت وصول را ثبت کنید",
                                            color = if (dueDate > today) MaterialTheme.colorScheme.primary else Color(0xFFD97706),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                    ChequeCard(
                                        cheque = cheque,
                                        currency = currency,
                                        onClear = { viewModel.openClearChequeDialog(cheque) },
                                        onBounce = { viewModel.openBounceChequeDialog(cheque) },
                                        onDelete = null,
                                        onVoid = if (cheque.status in listOf(ChequeStatus.PENDING, ChequeStatus.CLEARED)) ({ chequePendingVoid = cheque }) else null,
                                        onTransfer = if (cheque.type == ChequeType.RECEIVABLE && cheque.status == ChequeStatus.PENDING) ({
                                            transferTargetCheque = cheque
                                            transferRecipient = ""
                                            transferDate = PersianDateHelper.getTodayPersianString()
                                            transferNotes = ""
                                            transferAsExpense = false
                                            transferExpenseCategory = "متفرقه"
                                        }) else null
                                    )
                                }
                            }
                        }
                    }
                }
            }

        }
    }


    if (statementAccount != null) {
        val account = accounts.firstOrNull { it.id == statementAccount!!.id } ?: statementAccount!!
        AlertDialog(
            onDismissRequest = { statementAccount = null },
            title = { Text("گردش حساب: ${account.title}") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("موجودی فعلی: ${CurrencyFormatter.formatAmount(account.currentBalance, currency)}", fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    if (statementTransactions.isEmpty()) {
                        Text("برای این حساب هنوز تراکنشی ثبت نشده است.")
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(statementTransactions) { tx ->
                                TransactionItemCard(tx = tx, currency = currency, accountId = account.id, accountTitle = account.title)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { statementAccount = null }) { Text("بستن") }
            }
        )
    }

    // Confirm destructive financial-record actions before touching stored history.
    accountPendingDelete?.let { account ->
        AlertDialog(
            onDismissRequest = { accountPendingDelete = null },
            title = { Text("تأیید حذف حساب بانکی") },
            text = {
                Text(
                    "حساب «${account.title}» با موجودی ${CurrencyFormatter.formatAmount(account.currentBalance, currency)} انتخاب شده است. حذف حسابی که گردش مالی، چک یا سابقه دارد ممکن است پیوند سوابق را مختل کند. اگر حساب سابقه دارد، آن را غیرفعال کنید؛ فقط حساب آزمایشی و بدون سابقه را حذف کنید."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteAccount(account)
                        accountPendingDelete = null
                    }
                ) { Text("حذف حساب", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { accountPendingDelete = null }) { Text("انصراف") }
            }
        )
    }

    chequePendingDelete?.let { cheque ->
        AlertDialog(
            onDismissRequest = { chequePendingDelete = null },
            title = { Text("تأیید حذف چک") },
            text = {
                Text(
                    "چک شماره ${PersianDateHelper.toPersianDigits(cheque.chequeNumber)} به مبلغ ${CurrencyFormatter.formatAmount(cheque.amount, currency)} حذف شود؟ فقط چکی را حذف کنید که اشتباهی ثبت شده و هنوز وصول، واگذاری یا عملیات مالی مرتبط ندارد."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteCheque(cheque)
                        chequePendingDelete = null
                    }
                ) { Text("حذف چک", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { chequePendingDelete = null }) { Text("انصراف") }
            }
        )
    }


    pendingBookLeafVoid?.let { pending ->
        val (book, leafNumber) = pending
        AlertDialog(
            onDismissRequest = { pendingBookLeafVoid = null },
            title = { Text("ابطال برگ استفاده‌نشده") },
            text = {
                Text(
                    "برگ شماره ${PersianDateHelper.toPersianDigits(leafNumber.toString())} از دسته‌چک «${book.seriesNumber}» باطل شود؟ این کار فقط برگ را از چرخه استفاده خارج می‌کند و هیچ تغییری در موجودی حساب‌های بانکی ایجاد نمی‌کند. این ثبت در سوابق باقی می‌ماند."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.voidChequeBookLeaf(book.id, leafNumber)
                        pendingBookLeafVoid = null
                    }
                ) { Text("تأیید ابطال برگ", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingBookLeafVoid = null }) { Text("انصراف") }
            }
        )
    }

    chequePendingVoid?.let { cheque ->
        AlertDialog(
            onDismissRequest = { chequePendingVoid = null },
            title = { Text("تأیید ابطال چک") },
            text = {
                Text(
                    "چک شماره ${PersianDateHelper.toPersianDigits(cheque.chequeNumber)} به مبلغ ${CurrencyFormatter.formatAmount(cheque.amount, currency)} باطل شود؟ سابقه چک حفظ می‌شود و اثر پرداخت یا دریافت مرتبط، طبق وضعیت مالی آن اصلاح خواهد شد."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.voidCheque(cheque.id, "ابطال از بخش گردش چک‌ها")
                        chequePendingVoid = null
                    }
                ) { Text("تأیید ابطال", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { chequePendingVoid = null }) { Text("انصراف") }
            }
        )
    }

    transferTargetCheque?.let { selectedCheque ->
        AlertDialog(
            onDismissRequest = { transferTargetCheque = null },
            title = { Text(if (transferAsExpense) "ثبت هزینه با چک دریافتی" else "واگذاری چک به شخص دیگر") },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("چک ${PersianDateHelper.toPersianDigits(selectedCheque.chequeNumber)} • ${CurrencyFormatter.formatAmount(selectedCheque.amount, currency)}")
                    Text("واگذارکننده: ${selectedCheque.customerName}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = !transferAsExpense, onClick = { transferAsExpense = false }, label = { Text("واگذاری به شخص") })
                        FilterChip(selected = transferAsExpense, onClick = { transferAsExpense = true }, label = { Text("ثبت هزینه") })
                    }
                    if (transferAsExpense) {
                        Text("دسته‌بندی هزینه:", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("اجاره", "حقوق و دستمزد", "قبوض آب/برق/گاز", "تبلیغات و بازاریابی", "حمل و نقل", "تعمیرات", "متفرقه").forEach { category ->
                                FilterChip(selected = transferExpenseCategory == category, onClick = { transferExpenseCategory = category }, label = { Text(category, fontSize = 10.sp) })
                            }
                        }
                    }
                    OutlinedTextField(
                        transferRecipient,
                        { transferRecipient = it },
                        label = { Text(if (transferAsExpense) "نام دریافت‌کننده چک (اختیاری)" else "نام شخص دریافت‌کننده *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(transferDate, { transferDate = PersianDateHelper.formatDateInput(it) }, label = { Text(if (transferAsExpense) "تاریخ پرداخت هزینه شمسی" else "تاریخ واگذاری شمسی") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(transferNotes, { transferNotes = it }, label = { Text("توضیحات (اختیاری)") }, modifier = Modifier.fillMaxWidth())
                    Text(
                        if (transferAsExpense) "مبلغ کامل چک به‌عنوان هزینه ثبت می‌شود و از موجودی بانک کم نخواهد شد."
                        else "چک در سوابق دریافتی باقی می‌ماند و وضعیت آن «خرج‌شده / واگذارشده» می‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = transferDate.isNotBlank() && (transferAsExpense || transferRecipient.isNotBlank()),
                    onClick = {
                        if (transferAsExpense) {
                            viewModel.spendReceivableChequeForExpense(
                                selectedCheque, transferExpenseCategory, transferDate, transferRecipient, transferNotes
                            )
                        } else {
                            viewModel.transferReceivableCheque(selectedCheque, transferRecipient, transferDate, transferNotes)
                        }
                        transferTargetCheque = null
                    }
                ) { Text(if (transferAsExpense) "ثبت هزینه و خرج چک" else "ثبت واگذاری") }
            },
            dismissButton = { TextButton(onClick = { transferTargetCheque = null }) { Text("انصراف") } }
        )
    }

    // Record Transaction Dialog
    if (showTransactionDialog) {
        RecordTransactionDialog(
            type = transactionDialogType,
            accounts = accounts,
            customers = customers,
            currency = currency,
            onDismiss = { viewModel.closeTransactionDialog() },
            onSave = { tx -> viewModel.saveTransaction(tx) }
        )
    }

    // Transfer Dialog
    if (showTransferDialog) {
        TransferDialog(
            accounts = accounts,
            currency = currency,
            onDismiss = { viewModel.closeTransferDialog() },
            onTransfer = { fromId, toId, amount, desc ->
                viewModel.transferBetweenAccounts(fromId, toId, amount, desc)
            }
        )
    }

    // Unified Bank Account Add / Edit Dialog
    if (editingAccount != null) {
        val acc = editingAccount!!
        var title by remember(acc) { mutableStateOf(acc.title) }
        var type by remember(acc) { mutableStateOf(acc.type) }
        var bankName by remember(acc) { mutableStateOf(acc.bankName) }
        var accountNumber by remember(acc) { mutableStateOf(acc.accountNumber) }
        var cardNumber by remember(acc) { mutableStateOf(acc.cardNumber) }
        var balanceInput by remember(acc) { mutableStateOf(CurrencyFormatter.formatInput(acc.currentBalance.toString())) }
        var isActive by remember(acc) { mutableStateOf(acc.isActive) }

        AlertDialog(
            onDismissRequest = { viewModel.closeAccountDialog() },
            title = { Text(if (acc.id == 0L) "افزودن حساب یا بانک جدید" else "ویرایش اطلاعات حساب") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(androidx.compose.foundation.rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("صندوق", "بانک", "کارتخوان").forEach { t ->
                            FilterChip(
                                selected = type == t,
                                onClick = { type = t },
                                label = { Text(t) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("عنوان حساب / صندوق (مثال: حساب جاری ملت، صندوق مرکزی) *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    if (type != "صندوق") {
                        OutlinedTextField(
                            value = bankName,
                            onValueChange = { bankName = it },
                            label = { Text("نام بانک (مثال: بانک ملت، ملی، صادرات، سامان)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = accountNumber,
                            onValueChange = { accountNumber = it },
                            label = { Text("شماره حساب") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = cardNumber,
                            onValueChange = { cardNumber = it },
                            label = { Text("شماره ۱۶ رقمی کارت") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }

                    if (acc.id == 0L) {
                        OutlinedTextField(
                            value = balanceInput,
                            onValueChange = { balanceInput = CurrencyFormatter.formatInput(it) },
                            label = { Text("موجودی افتتاحیه ($currency)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    } else {
                        Text(
                            "مانده فعلی: ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}",
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "مانده حساب از ثبت دریافت، برداشت، انتقال و وصول/پاس چک تغییر می‌کند و در این فرم قابل ویرایش نیست.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    // Active / Inactive Switch
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isActive) "وضعیت حساب: فعال" else "وضعیت حساب: غیرفعال",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isActive) EmeraldSuccess else RoseExpense
                        )
                        Switch(
                            checked = isActive,
                            onCheckedChange = { isActive = it }
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (title.isNotBlank()) {
                        viewModel.saveAccount(
                            acc.copy(
                                title = title.trim(),
                                type = type,
                                bankName = bankName.trim(),
                                accountNumber = accountNumber.trim(),
                                cardNumber = cardNumber.trim(),
                                currentBalance = if (acc.id == 0L) {
                                    CurrencyFormatter.parseLongInput(balanceInput) ?: 0L
                                } else acc.currentBalance,
                                isActive = isActive
                            )
                        )
                    }
                }) {
                    Text("ذخیره حساب")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeAccountDialog() }) {
                    Text("انصراف")
                }
            }
        )
    }

    // Clear Cheque Dialog (Deposits or Deducts according to ChequeType)
    if (clearingCheque != null) {
        val ch = clearingCheque!!
        val isPayable = ch.type == ChequeType.PAYABLE
        var selectedBankId by remember { mutableStateOf(ch.depositedBankAccountId ?: accounts.firstOrNull()?.id ?: 0L) }
        var clearDateShamsi by remember { mutableStateOf(PersianDateHelper.getTodayPersianString()) }
        var showOverdraftConfirmation by remember(ch.id) { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { viewModel.closeClearChequeDialog() },
            title = { Text(if (isPayable) "وصول چک پرداختی (کسر از حساب)" else "وصول چک دریافتی (واریز به حساب)") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "مبلغ چک: ${CurrencyFormatter.formatAmount(ch.amount, currency)}",
                        fontWeight = FontWeight.Bold,
                        color = if (isPayable) RoseExpense else MaterialTheme.colorScheme.primary
                    )
                    Text("شماره چک: ${ch.chequeNumber} (${ch.bankName})", style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (isPayable) "صادرکننده: ${ch.drawerName} • در وجه: ${ch.customerName}"
                        else "صاحب چک: ${ch.drawerName}",
                        style = MaterialTheme.typography.bodySmall
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        if (isPayable) "وجه از کدام حساب بانکی کسر شود؟"
                        else "واریز به کدام حساب / بانک انجام شود؟",
                        style = MaterialTheme.typography.labelMedium
                    )
                    accounts.forEach { acc ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedBankId = acc.id }
                                .padding(vertical = 4.dp)
                        ) {
                            RadioButton(selected = selectedBankId == acc.id, onClick = { selectedBankId = acc.id })
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("${acc.title} (${acc.type}) • موجودی: ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    OutlinedTextField(
                        value = clearDateShamsi,
                        onValueChange = { clearDateShamsi = PersianDateHelper.formatDateInput(it) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("تاریخ وصول شمسی") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (selectedBankId > 0) {
                            val selectedAccount = accounts.firstOrNull { it.id == selectedBankId }
                            if (isPayable && selectedAccount != null && ch.amount > selectedAccount.currentBalance) {
                                showOverdraftConfirmation = true
                            } else {
                                viewModel.clearCheque(ch.id, selectedBankId, clearDateShamsi)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (isPayable) RoseExpense else EmeraldSuccess)
                ) {
                    Text(if (isPayable) "تأیید وصول و کسر از موجودی" else "تأیید وصول و افزایش موجودی")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeClearChequeDialog() }) {
                    Text("انصراف")
                }
            }
        )

        if (showOverdraftConfirmation) {
            val selectedAccount = accounts.firstOrNull { it.id == selectedBankId }
            val shortage = ch.amount - (selectedAccount?.currentBalance ?: 0L)
            AlertDialog(
                onDismissRequest = { showOverdraftConfirmation = false },
                title = { Text("هشدار کسری موجودی") },
                text = {
                    Text(
                        "موجودی حساب «${selectedAccount?.title ?: "حساب انتخاب‌شده"}» برای وصول چک پرداختی کافی نیست. " +
                            "کسری موجودی: ${CurrencyFormatter.formatAmount(shortage, currency)}. " +
                            "با تأیید شما چک وصول می‌شود و مانده حساب منفی خواهد شد."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.clearCheque(ch.id, selectedBankId, clearDateShamsi)
                        showOverdraftConfirmation = false
                    }) { Text("تأیید وصول چک") }
                },
                dismissButton = {
                    TextButton(onClick = { showOverdraftConfirmation = false }) { Text("بازگشت") }
                }
            )
        }
    }

    // Bounce Cheque Dialog
    if (bouncingCheque != null) {
        val ch = bouncingCheque!!
        var reasonInput by remember(ch.id) { mutableStateOf("کسری موجودی در حساب صادرکننده") }
        var showOverdraftConfirmation by remember(ch.id) { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { viewModel.closeBounceChequeDialog() },
            title = { Text("برگشت زدن چک") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "شماره چک: ${ch.chequeNumber} - مبلغ: ${CurrencyFormatter.formatAmount(ch.amount, currency)}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = reasonInput,
                        onValueChange = { reasonInput = it },
                        label = { Text("علت برگشت چک") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val linkedAccount = ch.depositedBankAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
                        if (ch.type == ChequeType.RECEIVABLE &&
                            ch.status == ChequeStatus.CLEARED &&
                            linkedAccount != null &&
                            ch.amount > linkedAccount.currentBalance
                        ) {
                            showOverdraftConfirmation = true
                        } else {
                            viewModel.bounceCheque(ch.id, reasonInput)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseExpense)
                ) {
                    Text("تأیید برگشت چک")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeBounceChequeDialog() }) {
                    Text("انصراف")
                }
            }
        )

        if (showOverdraftConfirmation) {
            val linkedAccount = ch.depositedBankAccountId?.let { id -> accounts.firstOrNull { it.id == id } }
            val shortage = ch.amount - (linkedAccount?.currentBalance ?: 0L)
            AlertDialog(
                onDismissRequest = { showOverdraftConfirmation = false },
                title = { Text("هشدار کسری موجودی") },
                text = {
                    Text(
                        "برگشت این چک دریافتی، مبلغ آن را از حساب «${linkedAccount?.title ?: "حساب بانکی"}» کسر می‌کند. " +
                            "کسری موجودی پس از برگشت: ${CurrencyFormatter.formatAmount(shortage, currency)}. " +
                            "با تأیید شما، مانده حساب منفی خواهد شد."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.bounceCheque(ch.id, reasonInput)
                        showOverdraftConfirmation = false
                    }) { Text("تأیید برگشت چک") }
                },
                dismissButton = {
                    TextButton(onClick = { showOverdraftConfirmation = false }) { Text("بازگشت") }
                }
            )
        }
    }

    // Add / Edit Manual Cheque Dialog
    if (editingCheque != null) {
        val ch = editingCheque!!
        var chequeNumber by remember(ch) { mutableStateOf(ch.chequeNumber) }
        var amountInput by remember(ch) { mutableStateOf(if (ch.amount > 0) CurrencyFormatter.formatInput(ch.amount.toString()) else "") }
        var bankName by remember(ch) { mutableStateOf(ch.bankName) }
        var branchName by remember(ch) { mutableStateOf(ch.branchName) }
        var drawerName by remember(ch) { mutableStateOf(ch.drawerName) }
        var selectedChequeCustomerId by remember(ch) { mutableStateOf(ch.customerId) }
        var chequeCustomerMenuExpanded by remember(ch) { mutableStateOf(false) }
        val chequeCustomerOptions = remember(customers) {
            customers.filter { it.type == "مشتری" || it.type == "هر دو" }.sortedBy { it.name }
        }
        val selectedChequeCustomer = chequeCustomerOptions.firstOrNull {
            it.id == selectedChequeCustomerId
        }
        var dueDateShamsi by remember(ch) { mutableStateOf(ch.dueDateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }) }
        var notes by remember(ch) { mutableStateOf(ch.notes) }
        var selectedChequeBookId by remember(ch) { mutableStateOf(ch.chequeBookId) }
        val selectableBooks = remember(chequeBooks) {
            chequeBooks.filter { it.isActive && it.usedLeaves < it.totalLeaves }
        }

        AlertDialog(
            onDismissRequest = { viewModel.closeChequeDialog() },
            title = {
                Text(
                    if (ch.id == 0L) {
                        if (ch.type == ChequeType.PAYABLE) "ثبت چک پرداختی جدید" else "ثبت چک دریافتی جدید"
                    } else {
                        if (ch.type == ChequeType.PAYABLE) "ویرایش چک پرداختی" else "ویرایش چک دریافتی"
                    }
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (ch.id == 0L && ch.type == ChequeType.PAYABLE && selectableBooks.isNotEmpty()) {
                        Text("صدور از دسته‌چک (اختیاری):", style = MaterialTheme.typography.labelSmall)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedChequeBookId == null,
                                onClick = { selectedChequeBookId = null },
                                label = { Text("ثبت آزاد", fontSize = 11.sp) }
                            )
                            selectableBooks.forEach { book ->
                                FilterChip(
                                    selected = selectedChequeBookId == book.id,
                                    onClick = {
                                        selectedChequeBookId = book.id
                                        if (bankName.isBlank()) bankName = book.bankTitle
                                        if (chequeNumber.isBlank()) {
                                            chequeNumber = (book.startNumber + book.usedLeaves)
                                                .coerceAtMost(book.endNumber)
                                                .toString()
                                        }
                                    },
                                    label = {
                                        Text(
                                            "${book.bankTitle} (${CurrencyFormatter.formatInput(book.remainingLeaves.toString())} برگ)",
                                            fontSize = 11.sp
                                        )
                                    }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = chequeNumber,
                        onValueChange = { chequeNumber = it },
                        label = { Text("شماره چک / شناسه صیادی *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = CurrencyFormatter.formatInput(it) },
                        label = { Text("مبلغ چک ($currency) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = bankName,
                        onValueChange = { bankName = it },
                        label = { Text(if (ch.type == ChequeType.PAYABLE) "نام بانک حساب جاری *" else "نام بانک صادرکننده *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = branchName,
                        onValueChange = { branchName = it },
                        label = { Text("نام یا کد شعبه") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = drawerName,
                        onValueChange = { drawerName = it },
                        label = { Text(if (ch.type == ChequeType.PAYABLE) "نام صادرکننده / امضاکننده" else "نام صاحب چک") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (ch.type == ChequeType.RECEIVABLE) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("اتصال اختیاری به مشتری:", style = MaterialTheme.typography.labelMedium)
                            Box {
                                OutlinedButton(
                                    onClick = {
                                        if (ch.id == 0L || ch.customerId == null) {
                                            chequeCustomerMenuExpanded = true
                                        }
                                    },
                                    enabled = ch.id == 0L || ch.customerId == null,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(selectedChequeCustomer?.name ?: "بدون اتصال به مشتری")
                                }
                                DropdownMenu(
                                    expanded = chequeCustomerMenuExpanded,
                                    onDismissRequest = { chequeCustomerMenuExpanded = false },
                                    modifier = Modifier.heightIn(max = 280.dp)
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("بدون اتصال به مشتری") },
                                        onClick = {
                                            selectedChequeCustomerId = null
                                            chequeCustomerMenuExpanded = false
                                        }
                                    )
                                    chequeCustomerOptions.forEach { party ->
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(party.name)
                                                    if (party.phone.isNotBlank()) {
                                                        Text(party.phone, style = MaterialTheme.typography.labelSmall)
                                                    }
                                                }
                                            },
                                            onClick = {
                                                selectedChequeCustomerId = party.id
                                                chequeCustomerMenuExpanded = false
                                            }
                                        )
                                    }
                                }
                            }
                            Text(
                                if (selectedChequeCustomer != null) {
                                    "با ثبت دریافت چک، طلب این مشتری کاهش می‌یابد؛ وصول فقط موجودی بانک را افزایش می‌دهد و در صورت برگشت، طلب مشتری دوباره باز می‌شود."
                                } else {
                                    "بدون انتخاب مشتری، وصول فقط در حساب بانکی ثبت می‌شود و مانده هیچ مشتری تغییر نمی‌کند."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    OutlinedTextField(
                        value = dueDateShamsi,
                        onValueChange = { dueDateShamsi = PersianDateHelper.formatDateInput(it) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("تاریخ سررسید شمسی *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("توضیحات یا بابت") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val amt = CurrencyFormatter.parseLongInput(amountInput) ?: 0L
                        if (chequeNumber.isNotBlank() && amt > 0) {
                            val bookAccId = chequeBooks.find { it.id == selectedChequeBookId }?.bankAccountId
                            viewModel.saveCheque(
                                ch.copy(
                                    chequeNumber = chequeNumber.trim(),
                                    amount = amt,
                                    bankName = bankName.trim(),
                                    branchName = branchName.trim(),
                                    drawerName = drawerName.trim(),
                                    customerId = if (ch.type == ChequeType.RECEIVABLE) selectedChequeCustomerId else ch.customerId,
                                    customerName = selectedChequeCustomer?.name ?: ch.customerName,
                                    dueDateShamsi = dueDateShamsi.trim(),
                                    notes = notes.trim(),
                                    chequeBookId = selectedChequeBookId,
                                    depositedBankAccountId = ch.depositedBankAccountId ?: bookAccId,
                                    dateShamsi = PersianDateHelper.getTodayPersianString()
                                )
                            )
                        }
                    }
                ) {
                    Text("ذخیره چک")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeChequeDialog() }) {
                    Text("انصراف")
                }
            }
        )
    }

    // Add / Edit ChequeBook Dialog
    if (editingChequeBook != null) {
        val book = editingChequeBook!!
        var bankTitle by remember(book) { mutableStateOf(book.bankTitle) }
        var selectedAccountId by remember(book) { mutableStateOf(book.bankAccountId) }
        var seriesNumber by remember(book) { mutableStateOf(book.seriesNumber) }
        var startNumberInput by remember(book) { mutableStateOf(if (book.startNumber > 0) book.startNumber.toString() else "") }
        var endNumberInput by remember(book) { mutableStateOf(if (book.endNumber > 0) book.endNumber.toString() else "") }
        var totalLeavesInput by remember(book) { mutableStateOf(if (book.totalLeaves > 0) CurrencyFormatter.formatInput(book.totalLeaves.toString()) else "") }
        var issueDateShamsi by remember(book) { mutableStateOf(book.issueDateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }) }
        var notes by remember(book) { mutableStateOf(book.notes) }
        var isActive by remember(book) { mutableStateOf(book.isActive) }

        AlertDialog(
            onDismissRequest = { viewModel.closeChequeBookDialog() },
            title = { Text(if (book.id == 0L) "تعریف دسته‌چک جدید" else "ویرایش دسته‌چک") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = bankTitle,
                        onValueChange = { bankTitle = it },
                        label = { Text("عنوان بانک و حساب جاری *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = seriesNumber,
                        onValueChange = { seriesNumber = it },
                        label = { Text("سریال یا شناسه صیادی دسته‌چک *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = startNumberInput,
                            onValueChange = {
                                startNumberInput = it
                                val s = CurrencyFormatter.parseLongInput(it)
                                val e = CurrencyFormatter.parseLongInput(endNumberInput)
                                if (s != null && e != null && e >= s) {
                                    totalLeavesInput = CurrencyFormatter.formatInput((e - s + 1).toString())
                                }
                            },
                            label = { Text("از شماره *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = endNumberInput,
                            onValueChange = {
                                endNumberInput = it
                                val s = CurrencyFormatter.parseLongInput(startNumberInput)
                                val e = CurrencyFormatter.parseLongInput(it)
                                if (s != null && e != null && e >= s) {
                                    totalLeavesInput = CurrencyFormatter.formatInput((e - s + 1).toString())
                                }
                            },
                            label = { Text("تا شماره *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    OutlinedTextField(
                        value = totalLeavesInput,
                        onValueChange = { totalLeavesInput = CurrencyFormatter.formatInput(it) },
                        label = { Text("تعداد کل برگه‌ها *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = issueDateShamsi,
                        onValueChange = { issueDateShamsi = PersianDateHelper.formatDateInput(it) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("تاریخ دریافت از بانک") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("یادداشت و توضیحات") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (isActive) "وضعیت دسته‌چک: فعال" else "وضعیت دسته‌چک: غیرفعال / بایگانی",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isActive) EmeraldSuccess else RoseExpense
                        )
                        Switch(
                            checked = isActive,
                            onCheckedChange = { isActive = it }
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val sNum = CurrencyFormatter.parseLongInput(startNumberInput) ?: 1L
                        val eNum = CurrencyFormatter.parseLongInput(endNumberInput) ?: sNum
                        val total = CurrencyFormatter.parseLongInput(totalLeavesInput)
                            ?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
                            ?: maxOf(1, (eNum - sNum + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        if (bankTitle.isNotBlank() && seriesNumber.isNotBlank()) {
                            viewModel.saveChequeBook(
                                book.copy(
                                    bankTitle = bankTitle.trim(),
                                    bankAccountId = selectedAccountId,
                                    seriesNumber = seriesNumber.trim(),
                                    startNumber = sNum,
                                    endNumber = eNum,
                                    totalLeaves = total,
                                    issueDateShamsi = issueDateShamsi.trim(),
                                    notes = notes.trim(),
                                    isActive = isActive
                                )
                            )
                        }
                    }
                ) {
                    Text("ذخیره دسته‌چک")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeChequeBookDialog() }) {
                    Text("انصراف")
                }
            }
        )
    }
}

@Composable
fun ChequeBookCard(
    chequeBook: ChequeBook,
    issuedCheques: List<Cheque> = emptyList(),
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (chequeBook.isActive) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Default.MenuBook,
                        contentDescription = null,
                        tint = if (chequeBook.isActive) MaterialTheme.colorScheme.primary else Color.Gray,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = chequeBook.bankTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "سریال/شناسه: ${chequeBook.seriesNumber}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = RoseExpense, modifier = Modifier.size(18.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Leaf numbers range and usage
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "از شماره ${PersianDateHelper.toPersianDigits(chequeBook.startNumber.toString())} تا ${PersianDateHelper.toPersianDigits(chequeBook.endNumber.toString())}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    text = "${CurrencyFormatter.formatInput(chequeBook.usedLeaves.toString())} مصرف‌شده از ${CurrencyFormatter.formatInput(chequeBook.totalLeaves.toString())} برگ",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            val issuedCount = issuedCheques.size
            val clearedCount = issuedCheques.count { it.status == ChequeStatus.CLEARED }
            val pendingCount = issuedCheques.count { it.status == ChequeStatus.PENDING }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("صادرشده: ${CurrencyFormatter.formatInput(issuedCount.toString())}", style = MaterialTheme.typography.labelSmall)
                Text("وصول‌شده: ${CurrencyFormatter.formatInput(clearedCount.toString())}", style = MaterialTheme.typography.labelSmall, color = EmeraldSuccess)
                Text("در انتظار: ${CurrencyFormatter.formatInput(pendingCount.toString())}", style = MaterialTheme.typography.labelSmall, color = RoseExpense)
            }

            val progress = if (chequeBook.totalLeaves > 0) {
                (chequeBook.usedLeaves.toFloat() / chequeBook.totalLeaves.toFloat()).coerceIn(0f, 1f)
            } else 0f
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = if (progress > 0.8f) RoseExpense else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "باقی‌مانده: ${CurrencyFormatter.formatInput(chequeBook.remainingLeaves.toString())} برگ",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (chequeBook.remainingLeaves == 0) RoseExpense else EmeraldSuccess
                )
                if (chequeBook.issueDateShamsi.isNotBlank()) {
                    Text(
                        text = "تاریخ صدور: ${PersianDateHelper.toPersianDigits(chequeBook.issueDateShamsi)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.Gray
                    )
                }
            }
        }
    }
}

@Composable
fun TransactionItemCard(
    tx: FinancialTransaction,
    currency: String,
    accountId: Long? = null,
    accountTitle: String? = null
) {
    val isExpense = tx.type in listOf(
        "هزینه", "پرداخت_به_تأمین_کننده", "پرداخت_به_مشتری", "برگشت_وصول_چک",
        "برگشت_دریافت_از_مشتری", "برگشت_دریافت_از_تأمین_کننده"
    )
    val isIncome = tx.type in listOf(
        "دریافت_از_مشتری", "دریافت_از_تأمین_کننده", "درآمد_متفرقه", "تسویه_فاکتور",
        "برگشت_پرداخت_چک", "وصول_چک_دریافتی",
        "برگشت_پرداخت_به_تأمین_کننده", "برگشت_پرداخت_به_مشتری"
    )
    val isTransfer = tx.type == "انتقال_حساب"
    val isOpeningOutflow = tx.type == "مانده_افتتاحیه_حساب" && tx.description.contains("منفی")
    val isOpeningPartyPayable = tx.type == "مانده_افتتاحیه_طرف_حساب" &&
        tx.description.contains("بستانکار از ما")
    val isNonPostingChequeEvent = tx.type in setOf(
        "دریافت_چک_از_مشتری",
        "واگذاری_چک_دریافتی",
        "برگشت_چک_وصول_نشده",
        "استرداد_چک_وصول_نشده",
        "ابطال_چک_وصول_نشده",
        "ابطال_دریافت_چک_از_مشتری"
    )
    val transferDirection = when {
        !isTransfer || accountId == null -> 0
        tx.bankAccountId == accountId -> -1
        tx.toBankAccountId == accountId -> 1
        else -> 0
    }

    Card(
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
            Column(modifier = Modifier.weight(1f)) {
                val readableType = when (tx.type) {
                    "هزینه" -> "هزینه (${tx.category})"
                    "برگشت_دریافت_از_مشتری" -> "برگشت دریافت از مشتری: ${tx.customerName}"
                    "برگشت_دریافت_از_تأمین_کننده" -> "برگشت دریافت از تأمین‌کننده: ${tx.customerName}"
                    "برگشت_پرداخت_به_تأمین_کننده" -> "برگشت پرداخت به تأمین‌کننده: ${tx.customerName}"
                    "برگشت_پرداخت_به_مشتری" -> "برگشت پرداخت به مشتری: ${tx.customerName}"
                    "ابطال_دریافت_چک_از_مشتری" -> "ابطال رویداد دریافت چک از مشتری"
                    "دریافت_از_مشتری" -> "دریافت از مشتری: ${tx.customerName}"
                    "دریافت_از_تأمین_کننده" -> "دریافت از تأمین‌کننده: ${tx.customerName}"
                    "پرداخت_به_تأمین_کننده" -> "پرداخت به تأمین‌کننده: ${tx.customerName}"
                    "پرداخت_به_مشتری" -> "پرداخت به مشتری: ${tx.customerName}"
                    "درآمد_متفرقه" -> "درآمد متفرقه"
                    "دریافت_چک_از_مشتری" -> "دریافت چک از مشتری (در انتظار وصول)"
                    "وصول_چک_دریافتی" -> "واریز چک دریافتی به بانک"
                    "برگشت_وصول_چک" -> "برگشت چک دریافتی"
                    "برگشت_پرداخت_چک" -> "برگشت چک پرداختی"
                    "انتقال_حساب" -> "انتقال وجه"
                    "دریافت_چک_از_مشتری" -> "دریافت چک مشتری (در انتظار وصول)"
                    "وصول_چک_دریافتی" -> "وصول چک دریافتی به بانک"
                    "واریز_غیرعملیاتی" -> "واریز غیرعملیاتی"
                    "برداشت_غیرعملیاتی" -> "برداشت غیرعملیاتی"
                    "مانده_افتتاحیه_حساب" -> "مانده افتتاحیه حساب"
                    "مانده_افتتاحیه_طرف_حساب" -> "مانده افتتاحیه طرف حساب"
                    "واگذاری_چک_دریافتی" -> "واگذاری فیزیکی چک دریافتی"
                    "برگشت_چک_وصول_نشده" -> "برگشت چک پیش از وصول بانکی"
                    "استرداد_چک_وصول_نشده" -> "استرداد چک پیش از وصول بانکی"
                    "ابطال_چک_وصول_نشده" -> "ابطال چک پیش از وصول بانکی"
                    else -> tx.type.replace("_", " ")
                }
                Text(readableType, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(2.dp))
                val subtitle = buildString {
                    append(PersianDateHelper.toPersianDigits(tx.dateShamsi))
                    if (tx.bankAccountName.isNotBlank()) {
                        val displayedAccount = if (isTransfer && transferDirection > 0) {
                            accountTitle ?: "مقصد"
                        } else {
                            tx.bankAccountName
                        }
                        append(" • حساب: $displayedAccount")
                    }
                    if (tx.description.isNotBlank()) append(" • ${tx.description}")
                }
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Text(
                text = (when {
                    transferDirection < 0 -> "- "
                    transferDirection > 0 -> "+ "
                    isTransfer || isNonPostingChequeEvent -> ""
                    isOpeningOutflow || isOpeningPartyPayable || tx.type == "برداشت_غیرعملیاتی" -> "- "
                    isExpense -> "- "
                    else -> "+ "
                }) + CurrencyFormatter.formatAmount(tx.amount, currency),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = when {
                    isExpense || transferDirection < 0 -> RoseExpense
                    isIncome || transferDirection > 0 -> EmeraldSuccess
                    isTransfer -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.primary
                }
            )
        }
    }
}

@Composable
fun RecordTransactionDialog(
    type: String,
    accounts: List<BankAccount>,
    customers: List<Customer>,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (FinancialTransaction) -> Unit
) {
    var amountInput by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("اجاره") }
    var selectedAccountId by remember { mutableStateOf(accounts.firstOrNull { it.isActive }?.id) }
    var paymentMethod by remember { mutableStateOf(PaymentMethod.CASH) }
    LaunchedEffect(accounts) {
        if (accounts.none { it.id == selectedAccountId && it.isActive }) {
            selectedAccountId = accounts.firstOrNull { it.isActive }?.id
        }
    }
    var description by remember { mutableStateOf("") }
    var pendingTransaction by remember { mutableStateOf<FinancialTransaction?>(null) }
    var selectedPartyId by remember(type) { mutableStateOf<Long?>(null) }
    var customerMenuExpanded by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    val requiresParty = type in listOf("دریافت_از_مشتری", "پرداخت_به_تأمین_کننده")
    val eligibleParties = remember(customers, type) {
        when (type) {
            "دریافت_از_مشتری" -> customers.filter {
                it.type == "مشتری" || it.type == "هر دو"
            }.sortedBy { it.name }
            "پرداخت_به_تأمین_کننده" -> customers.filter {
                it.type == "تأمین‌کننده" || it.type == "هر دو"
            }.sortedBy { it.name }
            else -> emptyList()
        }
    }
    LaunchedEffect(eligibleParties, requiresParty) {
        if (requiresParty && eligibleParties.none { it.id == selectedPartyId }) {
            selectedPartyId = eligibleParties.firstOrNull()?.id
        }
    }

    val expenseCategories = listOf("اجاره", "حقوق و دستمزد", "قبوض آب/برق/گاز", "تبلیغات و بازاریابی", "حمل و نقل", "تعمیرات", "متفرقه")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(when (type) {
            "هزینه" -> "ثبت هزینه جدید"
            "دریافت_از_مشتری" -> "ثبت دریافت وجه"
            "پرداخت_به_تأمین_کننده" -> "ثبت پرداخت وجه"
            else -> "ثبت درآمد متفرقه"
        }) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = amountInput,
                    onValueChange = {
                        amountInput = CurrencyFormatter.formatInput(it)
                        validationError = null
                    },
                    label = { Text("مبلغ ($currency) *") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                if (requiresParty) {
                    val selectedParty = eligibleParties.firstOrNull { it.id == selectedPartyId }
                    val partyRole = if (type == "دریافت_از_مشتری") "مشتری" else "تأمین‌کننده"
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("$partyRole بابت این عملیات:", style = MaterialTheme.typography.labelMedium)
                        Box {
                            OutlinedButton(
                                onClick = { customerMenuExpanded = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(selectedParty?.let { "$partyRole: ${it.name}" } ?: "انتخاب $partyRole")
                            }
                            DropdownMenu(
                                expanded = customerMenuExpanded,
                                onDismissRequest = { customerMenuExpanded = false },
                                modifier = Modifier.heightIn(max = 280.dp)
                            ) {
                                eligibleParties.forEach { party ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(party.name)
                                                if (party.phone.isNotBlank()) {
                                                    Text(party.phone, style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        },
                                        onClick = {
                                            selectedPartyId = party.id
                                            customerMenuExpanded = false
                                            validationError = null
                                        }
                                    )
                                }
                            }
                        }
                        if (eligibleParties.isEmpty()) {
                            val requiredType = if (type == "دریافت_از_مشتری") "مشتری" else "تأمین‌کننده"
                            Text(
                                "ابتدا یک طرف حساب با نوع «$requiredType» یا «هر دو» تعریف کنید.",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                if (validationError != null) {
                    Text(
                        validationError.orEmpty(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text(
                    if (type == "دریافت_از_مشتری") "روش دریافت وجه:" else "روش پرداخت:",
                    style = MaterialTheme.typography.labelMedium
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        PaymentMethod.CASH to "نقدی",
                        PaymentMethod.POS to "کارتخوان",
                        PaymentMethod.TRANSFER to "حواله بانکی"
                    ).forEach { (method, label) ->
                        FilterChip(
                            selected = paymentMethod == method,
                            onClick = { paymentMethod = method },
                            label = { Text(label, fontSize = 11.sp) }
                        )
                    }
                }
                if (type == "دریافت_از_مشتری") {
                    Text(
                        "ثبت دریافت با چک در این فرم هنوز فعال نیست؛ این روش پس از اتصال کامل به گردش واقعی چک اضافه می‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (type == "هزینه") {
                    Text("دسته‌بندی هزینه:", style = MaterialTheme.typography.labelMedium)
                    LazyColumn(modifier = Modifier.heightIn(max = 140.dp)) {
                        items(expenseCategories) { cat ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                RadioButton(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat }
                                )
                                Text(cat, fontSize = 13.sp)
                            }
                        }
                    }
                }

                val activeAccountsList = remember(accounts) { accounts.filter { it.isActive } }
                if (activeAccountsList.isNotEmpty()) {
                    Text("پرداخت از / واریز به حساب:", style = MaterialTheme.typography.labelMedium)
                    activeAccountsList.forEach { acc ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedAccountId = acc.id }
                                .padding(vertical = 3.dp)
                        ) {
                            RadioButton(
                                selected = selectedAccountId == acc.id,
                                onClick = { selectedAccountId = acc.id }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            val bankDetail = if (acc.bankName.isNotBlank()) " - ${acc.bankName}" else " (${acc.type})"
                            Text(
                                text = "${acc.title}$bankDetail • موجودی: ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}",
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    Text(
                        "هیچ حساب فعالی برای ثبت این عملیات وجود ندارد؛ ابتدا حساب صندوق یا بانک را فعال کنید.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات و بابت") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 2
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = CurrencyFormatter.parseLongInput(amountInput) ?: 0L
                val selectedParty = eligibleParties.firstOrNull { it.id == selectedPartyId }
                val partyRole = if (type == "دریافت_از_مشتری") "مشتری" else "تأمین‌کننده"
                validationError = when {
                    amt <= 0L -> "مبلغ باید بزرگ‌تر از صفر باشد."
                    requiresParty && selectedParty == null ->
                        "برای این عملیات، انتخاب یک $partyRole معتبر الزامی است."
                    accounts.none { it.id == selectedAccountId && it.isActive } ->
                        "برای ثبت تراکنش، انتخاب یک حساب فعال صندوق یا بانک الزامی است."
                    else -> null
                }
                if (validationError == null) {
                    val acc = accounts.find { it.id == selectedAccountId }
                    val transaction = FinancialTransaction(
                        type = type,
                        amount = amt,
                        customerId = if (requiresParty) selectedParty?.id else null,
                        customerName = if (requiresParty) selectedParty?.name.orEmpty() else "",
                        bankAccountId = selectedAccountId,
                        bankAccountName = acc?.title ?: "صندوق",
                        category = if (type == "هزینه") selectedCategory else "",
                        paymentMethod = paymentMethod,
                        description = description.trim(),
                        timestamp = System.currentTimeMillis(),
                        dateShamsi = PersianDateHelper.getTodayPersianString()
                    )
                    // Keep this classification aligned with BusinessRepository.recordTransaction.
                    val incomingTypes = setOf("دریافت_از_مشتری", "دریافت_از_تأمین_کننده", "درآمد_متفرقه", "تسویه_فاکتور")
                    if (acc != null && type !in incomingTypes && amt > acc.currentBalance) {
                        pendingTransaction = transaction
                    } else {
                        onSave(transaction)
                    }
                }
            }) {
                Text("ثبت")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )

    pendingTransaction?.let { transaction ->
        val account = accounts.firstOrNull { it.id == transaction.bankAccountId }
        val shortage = transaction.amount - (account?.currentBalance ?: 0L)
        AlertDialog(
            onDismissRequest = { pendingTransaction = null },
            title = { Text("هشدار کسری موجودی") },
            text = {
                Text(
                    "موجودی حساب «${account?.title ?: "حساب انتخاب‌شده"}» کافی نیست. " +
                        "کسری موجودی: ${CurrencyFormatter.formatAmount(shortage, currency)}. " +
                        "با تأیید شما، عملیات ثبت و مانده حساب منفی خواهد شد."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onSave(transaction)
                    pendingTransaction = null
                }) { Text("تأیید و ثبت") }
            },
            dismissButton = {
                TextButton(onClick = { pendingTransaction = null }) { Text("بازگشت") }
            }
        )
    }
}

@Composable
fun TransferDialog(
    accounts: List<BankAccount>,
    currency: String,
    onDismiss: () -> Unit,
    onTransfer: (fromId: Long, toId: Long, amount: Long, description: String) -> Unit
) {
    val activeAccounts = remember(accounts) { accounts.filter { it.isActive } }
    val displayAccounts = if (activeAccounts.isNotEmpty()) activeAccounts else accounts
    var fromAccountId by remember { mutableStateOf(displayAccounts.firstOrNull()?.id ?: 0L) }
    var toAccountId by remember { mutableStateOf(displayAccounts.getOrNull(1)?.id ?: 0L) }
    var amountInput by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var pendingTransfer by remember { mutableStateOf<Triple<Long, Long, String>?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("انتقال وجه بین حساب‌ها") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("از حساب (مبدأ):", style = MaterialTheme.typography.labelMedium)
                displayAccounts.forEach { acc ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { fromAccountId = acc.id }
                            .padding(vertical = 2.dp)
                    ) {
                        RadioButton(selected = fromAccountId == acc.id, onClick = { fromAccountId = acc.id })
                        Spacer(modifier = Modifier.width(4.dp))
                        val bankInfo = if (acc.bankName.isNotBlank()) " (${acc.bankName})" else ""
                        Text("${acc.title}$bankInfo • ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}", fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text("به حساب (مقصد):", style = MaterialTheme.typography.labelMedium)
                displayAccounts.forEach { acc ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { toAccountId = acc.id }
                            .padding(vertical = 2.dp)
                    ) {
                        RadioButton(selected = toAccountId == acc.id, onClick = { toAccountId = acc.id })
                        Spacer(modifier = Modifier.width(4.dp))
                        val bankInfo = if (acc.bankName.isNotBlank()) " (${acc.bankName})" else ""
                        Text("${acc.title}$bankInfo • ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}", fontSize = 12.sp)
                    }
                }

                OutlinedTextField(
                    value = amountInput,
                    onValueChange = { amountInput = CurrencyFormatter.formatInput(it) },
                    label = { Text("مبلغ انتقال ($currency)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("توضیحات انتقال") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = CurrencyFormatter.parseLongInput(amountInput) ?: 0L
                if (amt > 0 && fromAccountId != toAccountId && fromAccountId > 0 && toAccountId > 0) {
                    val source = accounts.firstOrNull { it.id == fromAccountId }
                    if (source != null && amt > source.currentBalance) {
                        pendingTransfer = Triple(fromAccountId, toAccountId, description)
                    } else {
                        onTransfer(fromAccountId, toAccountId, amt, description)
                    }
                }
            }) {
                Text("انتقال")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )

    pendingTransfer?.let { transfer ->
        val source = accounts.firstOrNull { it.id == transfer.first }
        val amount = CurrencyFormatter.parseLongInput(amountInput) ?: 0L
        val shortage = amount - (source?.currentBalance ?: 0L)
        AlertDialog(
            onDismissRequest = { pendingTransfer = null },
            title = { Text("هشدار کسری موجودی") },
            text = {
                Text(
                    "موجودی حساب مبدأ «${source?.title ?: "حساب انتخاب‌شده"}» کافی نیست. " +
                        "کسری موجودی پس از انتقال: ${CurrencyFormatter.formatAmount(shortage, currency)}. " +
                        "با تأیید شما، انتقال انجام می‌شود و مانده حساب مبدأ منفی خواهد شد."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onTransfer(transfer.first, transfer.second, amount, transfer.third)
                    pendingTransfer = null
                }) { Text("تأیید و انتقال") }
            },
            dismissButton = {
                TextButton(onClick = { pendingTransfer = null }) { Text("بازگشت") }
            }
        )
    }
}

@Composable
fun ChequeCard(
    cheque: Cheque,
    currency: String,
    onClear: () -> Unit,
    onBounce: () -> Unit,
    onDelete: (() -> Unit)?,
    onVoid: (() -> Unit)? = null,
    onTransfer: (() -> Unit)? = null
) {
    val isPayable = cheque.type == ChequeType.PAYABLE

    val (statusLabel, statusColor, statusBg) = when (cheque.status) {
        ChequeStatus.PENDING -> Triple("در انتظار وصول", Color(0xFFD97706), Color(0xFFFEF3C7))
        ChequeStatus.CLEARED -> Triple(if (isPayable) "وصول و کسر از حساب" else "وصول و واریز شده", EmeraldSuccess, EmeraldSuccess.copy(alpha = 0.12f))
        ChequeStatus.BOUNCED -> Triple("برگشتی", RoseExpense, RoseExpense.copy(alpha = 0.12f))
        ChequeStatus.REFUNDED -> Triple("مسترد شده", Color(0xFF6B7280), Color(0xFFF3F4F6))
        ChequeStatus.VOIDED -> Triple("باطل شده", Color(0xFF9CA3AF), Color(0xFFF3F4F6))
        ChequeStatus.TRANSFERRED -> Triple("خرج‌شده / واگذارشده", NavyLight, NavyLight.copy(alpha = 0.12f))
        else -> Triple(cheque.status, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.ReceiptLong,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${if (isPayable) "چک صادره" else "چک دریافتی"} ${cheque.bankName} - ${PersianDateHelper.toPersianDigits(cheque.chequeNumber)}",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                Surface(
                    color = statusBg,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = statusLabel,
                        color = statusColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    if (cheque.drawerName.isNotBlank()) {
                        Text(
                            text = if (isPayable) "صادرکننده / امضاکننده: ${cheque.drawerName}" else "صاحب چک: ${cheque.drawerName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (cheque.customerName.isNotBlank()) {
                        Text(
                            text = if (isPayable) "در وجه تأمین‌کننده: ${cheque.customerName}" else "واگذارکننده: ${cheque.customerName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = "سررسید: ${PersianDateHelper.toPersianDigits(cheque.dueDateShamsi)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (cheque.invoiceNumber.isNotBlank()) {
                        Text(
                            text = "مربوط به فاکتور: ${PersianDateHelper.toPersianDigits(cheque.invoiceNumber)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (cheque.transferredToName.isNotBlank()) {
                        Text("خرج / واگذار شده به: ${cheque.transferredToName}", style = MaterialTheme.typography.bodySmall, color = NavyLight)
                        Text("تاریخ واگذاری: ${PersianDateHelper.toPersianDigits(cheque.transferredDateShamsi)}", style = MaterialTheme.typography.labelSmall, color = NavyLight)
                        if (cheque.transferNotes.isNotBlank()) Text(cheque.transferNotes, style = MaterialTheme.typography.labelSmall)
                    }
                    if (cheque.notes.isNotBlank()) {
                        Text(
                            text = cheque.notes,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = CurrencyFormatter.formatAmount(cheque.amount, currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isPayable) RoseExpense else MaterialTheme.colorScheme.primary
                )
            }

            if (cheque.status == ChequeStatus.PENDING) {
                Spacer(modifier = Modifier.height(10.dp))
                Divider()
                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onDelete != null) {
                        IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Default.DeleteOutline,
                                contentDescription = "Delete",
                                tint = RoseExpense,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (!isPayable && onTransfer != null) {
                        OutlinedButton(onClick = onTransfer, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp), shape = RoundedCornerShape(8.dp)) {
                            Text("خرج کردن به شخص دیگر", fontSize = 10.sp)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    if (onVoid != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        OutlinedButton(
                            onClick = onVoid,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Gray),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("ابطال چک", fontSize = 11.sp)
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    OutlinedButton(
                        onClick = onBounce,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseExpense),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("اعلام برگشت", fontSize = 11.sp)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = onClear,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(if (isPayable) "وصول از حساب" else "وصول به حساب", fontSize = 11.sp)
                    }
                }
            } else if (cheque.status == ChequeStatus.CLEARED) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (cheque.clearedDateShamsi.isNotBlank()) {
                        Text(
                            text = "تاریخ وصول: ${PersianDateHelper.toPersianDigits(cheque.clearedDateShamsi)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = EmeraldSuccess
                        )
                    }
                    if (onVoid != null) {
                        OutlinedButton(
                            onClick = onVoid,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseExpense),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("ابطال چک وصول‌شده", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}
