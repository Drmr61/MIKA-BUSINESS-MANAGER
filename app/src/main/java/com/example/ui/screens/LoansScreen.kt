package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.Loan
import com.example.data.local.LoanInstallment
import com.example.ui.viewmodel.BusinessViewModel
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoansScreen(viewModel: BusinessViewModel) {
    val loans by viewModel.loans.collectAsStateWithLifecycle()
    val installments by viewModel.loanInstallments.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"
    var showLoanDialog by remember { mutableStateOf(false) }
    var editingLoan by remember { mutableStateOf<Loan?>(null) }
    var selectedLoanForInstallment by remember { mutableStateOf<Loan?>(null) }
    var editingInstallment by remember { mutableStateOf<LoanInstallment?>(null) }
    var loanToDelete by remember { mutableStateOf<Loan?>(null) }

    Scaffold(floatingActionButton = {
        FloatingActionButton(onClick = { showLoanDialog = true }) { Icon(Icons.Default.Add, contentDescription = "افزودن وام") }
    }) { padding ->
        if (loans.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                Text("هنوز وامی ثبت نشده است. برای شروع، وام جدید اضافه کنید.", style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(loans, key = { it.id }) { loan ->
                    val rows = installments.filter { it.loanId == loan.id }
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AccountBalance, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(loan.loanName, style = MaterialTheme.typography.titleMedium)
                                    Text(loan.bankName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { editingLoan = loan }) { Icon(Icons.Default.Edit, contentDescription = "ویرایش وام") }
                                IconButton(onClick = { loanToDelete = loan }) { Icon(Icons.Default.Delete, contentDescription = "حذف وام") }
                            }
                            Text("مبلغ کل: ${CurrencyFormatter.formatAmount(loan.totalAmount, currency)}")
                            Text("اقساط ثبت‌شده: ${CurrencyFormatter.formatInput(rows.size.toString())}  |  پرداخت‌شده: ${CurrencyFormatter.formatInput(rows.count { it.isPaid }.toString())}", style = MaterialTheme.typography.bodySmall)
                            rows.forEach { item ->
                                Divider()
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("${PersianDateHelper.toPersianDigits(item.dueDateShamsi)}  •  ${CurrencyFormatter.formatAmount(item.amount, currency)}")
                                        Text(if (item.isPaid) "پرداخت شده" else "در انتظار پرداخت", style = MaterialTheme.typography.labelSmall, color = if (item.isPaid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                    }
                                    Checkbox(checked = item.isPaid, onCheckedChange = { viewModel.setLoanInstallmentPaid(item, it) })
                                    IconButton(enabled = !item.isPaid, onClick = { editingInstallment = item }) { Icon(Icons.Default.Edit, contentDescription = "ویرایش قسط") }
                                    IconButton(enabled = !item.isPaid, onClick = { viewModel.deleteLoanInstallment(item) }) { Icon(Icons.Default.Delete, contentDescription = "حذف قسط") }
                                }
                            }
                            OutlinedButton(onClick = { selectedLoanForInstallment = loan }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("ثبت قسط جدید")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLoanDialog || editingLoan != null) LoanCreateDialog(initial = editingLoan, onDismiss = { showLoanDialog = false; editingLoan = null }, onSave = { name, bank, total, notes ->
        val old = editingLoan
        viewModel.saveLoan(Loan(id = old?.id ?: 0L, loanName = name, bankName = bank, totalAmount = total, notes = notes, createdAt = old?.createdAt ?: System.currentTimeMillis(), createdDateShamsi = old?.createdDateShamsi ?: PersianDateHelper.getTodayPersianString()))
        showLoanDialog = false; editingLoan = null
    })
    selectedLoanForInstallment?.let { loan ->
        InstallmentCreateDialog(initial = null, onDismiss = { selectedLoanForInstallment = null }, onSave = { date, amount, notes ->
            viewModel.addLoanInstallment(loan.id, date, amount, notes); selectedLoanForInstallment = null
        })
    }
    editingInstallment?.let { item ->
        InstallmentCreateDialog(initial = item, onDismiss = { editingInstallment = null }, onSave = { date, amount, notes ->
            viewModel.saveLoanInstallment(item.copy(dueDateShamsi = date, amount = amount, notes = notes)); editingInstallment = null
        })
    }
    loanToDelete?.let { loan ->
        AlertDialog(onDismissRequest = { loanToDelete = null }, title = { Text("حذف وام") }, text = { Text("برای حفظ سابقه مالی، وامی که قسط ثبت‌شده دارد قابل حذف نیست. همچنین قسط پرداخت‌شده حذف نمی‌شود؛ فقط وامِ بدون قسط را می‌توان حذف کرد.") },
            confirmButton = { TextButton(onClick = { viewModel.deleteLoan(loan); loanToDelete = null }) { Text("حذف") } },
            dismissButton = { TextButton(onClick = { loanToDelete = null }) { Text("انصراف") } })
    }
}

@Composable
private fun LoanCreateDialog(initial: Loan?, onDismiss: () -> Unit, onSave: (String, String, Long, String) -> Unit) {
    var name by remember(initial) { mutableStateOf(initial?.loanName ?: "") }; var bank by remember(initial) { mutableStateOf(initial?.bankName ?: "") }
    var total by remember(initial) { mutableStateOf(TextFieldValue(initial?.totalAmount?.let { CurrencyFormatter.formatInput(it.toString()) } ?: "")) }; var notes by remember(initial) { mutableStateOf(initial?.notes ?: "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "ثبت وام جدید" else "ویرایش وام") }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text("نام وام") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(bank, { bank = it }, label = { Text("نام بانک") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                value = total,
                onValueChange = { edited ->
                    if (edited.composition != null) {
                        total = edited
                    } else {
                        val (formatted, cursor) = CurrencyFormatter.formatInputWithCursor(
                            edited.text, edited.selection.start
                        )
                        total = TextFieldValue(formatted, selection = TextRange(cursor))
                    }
                },
                label = { Text("مبلغ کل وام") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(notes, { notes = it }, label = { Text("توضیحات (اختیاری)") }, modifier = Modifier.fillMaxWidth())
        }
    }, confirmButton = { TextButton(enabled = name.isNotBlank() && bank.isNotBlank() && (CurrencyFormatter.parseLongInput(total.text) ?: 0L) > 0L, onClick = { onSave(name.trim(), bank.trim(), CurrencyFormatter.parseLongInput(total.text) ?: 0L, notes.trim()) }) { Text("ذخیره") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } })
}

@Composable
private fun InstallmentCreateDialog(initial: LoanInstallment?, onDismiss: () -> Unit, onSave: (String, Long, String) -> Unit) {
    var date by remember(initial) {
        mutableStateOf(
            TextFieldValue(initial?.dueDateShamsi?.let(PersianDateHelper::toPersianDigits) ?: "")
        )
    }
    var amount by remember(initial) { mutableStateOf(TextFieldValue(initial?.amount?.let { CurrencyFormatter.formatInput(it.toString()) } ?: "")) }
    var notes by remember(initial) { mutableStateOf(initial?.notes ?: "") }
    val normalizedDate = remember(date.text) {
        runCatching { PersianDateHelper.normalizeAndValidateDate(date.text) }.getOrNull()
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (initial == null) "ثبت قسط با تاریخ و مبلغ مستقل" else "ویرایش قسط") }, text = {
        Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = date,
                onValueChange = { edited ->
                    if (edited.composition != null) {
                        // Do not rewrite text while the IME is composing; that can reset
                        // the numeric keyboard when the year separator is inserted.
                        date = edited
                    } else {
                        val (formatted, selectionStart) =
                            PersianDateHelper.formatDateInputWithCursor(edited.text, edited.selection.start)
                        val (_, selectionEnd) =
                            PersianDateHelper.formatDateInputWithCursor(edited.text, edited.selection.end)
                        date = TextFieldValue(
                            formatted,
                            selection = TextRange(selectionStart, selectionEnd)
                        )
                    }
                },
                label = { Text("تاریخ سررسید شمسی (سال/ماه/روز)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                placeholder = { Text(PersianDateHelper.getTodayPersianDisplay()) },
                trailingIcon = {
                    TextButton(onClick = {
                        val today = PersianDateHelper.toPersianDigits(PersianDateHelper.getTodayPersianString())
                        date = TextFieldValue(today, selection = TextRange(today.length))
                    }) { Text("امروز") }
                }
            )
            OutlinedTextField(
                value = amount,
                onValueChange = { edited ->
                    if (edited.composition != null) {
                        amount = edited
                    } else {
                        val (formatted, cursor) = CurrencyFormatter.formatInputWithCursor(
                            edited.text, edited.selection.start
                        )
                        amount = TextFieldValue(formatted, selection = TextRange(cursor))
                    }
                },
                label = { Text("مبلغ قسط") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
            )
            OutlinedTextField(notes, { notes = it }, label = { Text("توضیحات (اختیاری)") }, modifier = Modifier.fillMaxWidth())
        }
    }, confirmButton = { TextButton(enabled = normalizedDate != null && (CurrencyFormatter.parseLongInput(amount.text) ?: 0L) > 0, onClick = { onSave(normalizedDate!!, CurrencyFormatter.parseLongInput(amount.text) ?: 0L, notes.trim()) }) { Text("ثبت قسط") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } })
}

@Composable
fun AuditHistoryScreen(viewModel: BusinessViewModel) {
    val logs by viewModel.auditLogs.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (logs.isEmpty()) item { Text("هنوز رویدادی در تاریخچه ثبت نشده است.", modifier = Modifier.padding(24.dp)) }
        items(logs, key = { it.id }) { log ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(log.action, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Text(PersianDateHelper.toPersianDigits(log.dateShamsi), style = MaterialTheme.typography.labelSmall)
                    }
                    Text(log.description, style = MaterialTheme.typography.bodyMedium)
                    Text("بخش: ${log.entityType}  •  ${PersianDateHelper.toPersianDigits(PersianDateHelper.formatTimestampToPersian(log.timestamp))}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
