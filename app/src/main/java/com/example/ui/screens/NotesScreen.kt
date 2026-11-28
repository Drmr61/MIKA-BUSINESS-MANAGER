package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.Customer
import com.example.data.local.Invoice
import com.example.data.local.Note
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.util.PersianDateHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotesScreen(viewModel: BusinessViewModel) {
    val notes by viewModel.notes.collectAsStateWithLifecycle()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val invoices by viewModel.invoices.collectAsStateWithLifecycle()
    val customerNames = remember(customers) { customers.associate { it.id to it.name } }
    val invoiceNumbers = remember(invoices) { invoices.associate { it.id to it.invoiceNumber } }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("همه") } // همه, در انتظار, انجام‌شده, مهم و فوری, سنجاق‌شده
    var showAddDialog by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<Note?>(null) }
    var noteToDelete by remember { mutableStateOf<Note?>(null) }

    val filterOptions = listOf("همه", "در انتظار", "انجام‌شده", "مهم و فوری", "سنجاق‌شده")

    val filteredNotes = remember(notes, searchQuery, selectedFilter) {
        notes.filter { note ->
            val matchesFilter = when (selectedFilter) {
                "همه" -> true
                "در انتظار" -> !note.isDone
                "انجام‌شده" -> note.isDone
                "مهم و فوری" -> note.priority == "فوری" || note.priority == "مهم"
                "سنجاق‌شده" -> note.isPinned
                else -> true
            }
            val matchesSearch = if (searchQuery.isBlank()) true else {
                note.title.contains(searchQuery, ignoreCase = true) ||
                        note.content.contains(searchQuery, ignoreCase = true)
            }
            matchesFilter && matchesSearch
        }
    }

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingNote = null
                    showAddDialog = true
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_note_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "افزودن یادداشت")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("note_search_input"),
                placeholder = { Text("جست‌وجو در عنوان یا متن یادداشت‌ها...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Filters
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(filterOptions) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter, fontSize = 12.sp) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (filteredNotes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.EditNote,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = if (searchQuery.isNotBlank()) "یادداشتی با این عبارت یافت نشد." else "دفتر یادداشت شما خالی است.",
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
                    items(filteredNotes, key = { it.id }) { note ->
                        NoteCard(
                            note = note,
                            linkedCustomerName = note.customerId?.let { customerNames[it] },
                            linkedInvoiceNumber = note.invoiceId?.let { invoiceNumbers[it] },
                            onToggleDone = { viewModel.toggleNoteStatus(note) },
                            onTogglePin = { viewModel.toggleNotePinned(note) },
                            onEdit = {
                                editingNote = note
                                showAddDialog = true
                            },
                            onDelete = { noteToDelete = note }
                        )
                    }
                }
            }
        }
    }

    // Add / Edit Dialog
    if (showAddDialog) {
        NoteEditDialog(
            initialNote = editingNote,
            customers = customers,
            invoices = invoices,
            onDismiss = {
                showAddDialog = false
                editingNote = null
            },
            onSave = { noteToSave ->
                viewModel.saveNote(noteToSave)
                showAddDialog = false
                editingNote = null
            }
        )
    }

    // Delete Confirmation Dialog
    noteToDelete?.let { note ->
        AlertDialog(
            onDismissRequest = { noteToDelete = null },
            title = { Text("حذف یادداشت") },
            text = { Text("آیا از حذف یادداشت «${note.title}» اطمینان دارید؟") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteNote(note)
                        noteToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseExpense)
                ) {
                    Text("بله، حذف شود")
                }
            },
            dismissButton = {
                TextButton(onClick = { noteToDelete = null }) {
                    Text("انصراف")
                }
            }
        )
    }
}

@Composable
fun NoteCard(
    note: Note,
    linkedCustomerName: String? = null,
    linkedInvoiceNumber: String? = null,
    onToggleDone: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEdit() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (note.isDone) {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (note.isPinned) 3.dp else 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            // Header Row: Pin, Title, Priority, Actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Checkbox(
                        checked = note.isDone,
                        onCheckedChange = { onToggleDone() },
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = note.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textDecoration = if (note.isDone) TextDecoration.LineThrough else TextDecoration.None,
                        color = if (note.isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Priority Badge
                    val (badgeBg, badgeText, badgeColor) = when (note.priority) {
                        "فوری" -> Triple(RoseExpense.copy(alpha = 0.15f), "فوری", RoseExpense)
                        "مهم" -> Triple(Color(0xFFFFA000).copy(alpha = 0.15f), "مهم", Color(0xFFE65100))
                        else -> Triple(MaterialTheme.colorScheme.primaryContainer, "عادی", MaterialTheme.colorScheme.primary)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(badgeBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(text = badgeText, fontSize = 10.sp, color = badgeColor, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Pin Icon
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (note.isPinned) Icons.Default.PushPin else Icons.Default.OutlinedFlag,
                            contentDescription = "Pin",
                            tint = if (note.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Delete Icon
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete",
                            tint = RoseExpense.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (note.content.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = note.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3
                )
            }

            if (!linkedCustomerName.isNullOrBlank() || !linkedInvoiceNumber.isNullOrBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    linkedCustomerName?.let { name ->
                        Text(
                            text = "طرف حساب: $name",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    linkedInvoiceNumber?.let { number ->
                        Text(
                            text = "فاکتور مرتبط: $number",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Footer info: Dates
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "تاریخ: ${PersianDateHelper.toPersianDigits(note.dateShamsi)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                )

                if (note.dueDateShamsi.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Alarm,
                            contentDescription = null,
                            tint = if (!note.isDone) Color(0xFFE65100) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "سررسید: ${PersianDateHelper.toPersianDigits(note.dueDateShamsi)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (!note.isDone) Color(0xFFE65100) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NoteEditDialog(
    initialNote: Note?,
    customers: List<Customer>,
    invoices: List<Invoice>,
    onDismiss: () -> Unit,
    onSave: (Note) -> Unit
) {
    var selectedCustomerId by remember(initialNote) { mutableStateOf(initialNote?.customerId) }
    var selectedInvoiceId by remember(initialNote) { mutableStateOf(initialNote?.invoiceId) }
    var customerMenuExpanded by remember { mutableStateOf(false) }
    var invoiceMenuExpanded by remember { mutableStateOf(false) }
    val sortedCustomers = remember(customers) { customers.sortedBy { it.name } }
    val sortedInvoices = remember(invoices) { invoices.sortedByDescending { it.timestamp } }
    var title by remember { mutableStateOf(initialNote?.title ?: "") }
    var content by remember { mutableStateOf(initialNote?.content ?: "") }
    var noteDateShamsi by remember { mutableStateOf(PersianDateHelper.toPersianDigits(initialNote?.dateShamsi ?: PersianDateHelper.getTodayPersianString())) }
    var dueDateShamsi by remember { mutableStateOf(initialNote?.dueDateShamsi ?: "") }
    var priority by remember { mutableStateOf(initialNote?.priority ?: "عادی") }
    var isPinned by remember { mutableStateOf(initialNote?.isPinned ?: false) }
    var isPrivateReminder by remember { mutableStateOf(initialNote?.isPrivateReminder ?: false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialNote == null) "افزودن یادداشت جدید" else "ویرایش یادداشت")
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        errorMessage = null
                    },
                    label = { Text("عنوان یادداشت *") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = errorMessage != null
                )

                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("متن یادداشت") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    maxLines = 5
                )

                OutlinedTextField(
                    value = noteDateShamsi,
                    onValueChange = {
                        noteDateShamsi = PersianDateHelper.formatDateInput(it)
                        errorMessage = null
                    },
                    label = { Text("تاریخ ثبت یادداشت شمسی *") },
                    modifier = Modifier.fillMaxWidth().testTag("note_date_input"),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = { Text(PersianDateHelper.getTodayPersianDisplay()) },
                    trailingIcon = {
                        TextButton(onClick = {
                            noteDateShamsi = PersianDateHelper.toPersianDigits(PersianDateHelper.getTodayPersianString())
                        }) { Text("امروز") }
                    }
                )

                OutlinedTextField(
                    value = dueDateShamsi,
                    onValueChange = { dueDateShamsi = PersianDateHelper.formatDateInput(it) },
                    label = { Text("تاریخ سررسید یا یادآوری شمسی (سال/ماه/روز)") },
                    modifier = Modifier.fillMaxWidth().testTag("note_reminder_date"),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = { Text(PersianDateHelper.getTodayPersianDisplay()) },
                    trailingIcon = {
                        Row {
                            TextButton(onClick = { dueDateShamsi = PersianDateHelper.toPersianDigits(PersianDateHelper.getTodayPersianString()) }) { Text("امروز") }
                            TextButton(onClick = { dueDateShamsi = "" }) { Text("پاک") }
                        }
                    }
                )

                Text("پیوند اختیاری به طرف حساب:", style = MaterialTheme.typography.labelMedium)
                Box {
                    OutlinedButton(
                        onClick = { customerMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val selectedCustomerName = sortedCustomers.firstOrNull { it.id == selectedCustomerId }?.name
                        Text(selectedCustomerName?.let { "طرف حساب: $it" } ?: "بدون اتصال به طرف حساب")
                    }
                    DropdownMenu(
                        expanded = customerMenuExpanded,
                        onDismissRequest = { customerMenuExpanded = false },
                        modifier = Modifier.heightIn(max = 240.dp)
                    ) {
                        DropdownMenuItem(
                            text = { Text("بدون اتصال به طرف حساب") },
                            onClick = {
                                selectedCustomerId = null
                                customerMenuExpanded = false
                            }
                        )
                        sortedCustomers.forEach { customer ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(customer.name)
                                        Text(customer.type, style = MaterialTheme.typography.labelSmall)
                                    }
                                },
                                onClick = {
                                    selectedCustomerId = customer.id
                                    customerMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                Text("پیوند اختیاری به فاکتور:", style = MaterialTheme.typography.labelMedium)
                Box {
                    OutlinedButton(
                        onClick = { invoiceMenuExpanded = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val selectedInvoice = sortedInvoices.firstOrNull { it.id == selectedInvoiceId }
                        Text(
                            selectedInvoice?.let { "فاکتور: ${it.invoiceNumber}" }
                                ?: "بدون اتصال به فاکتور"
                        )
                    }
                    DropdownMenu(
                        expanded = invoiceMenuExpanded,
                        onDismissRequest = { invoiceMenuExpanded = false },
                        modifier = Modifier.heightIn(max = 280.dp)
                    ) {
                        DropdownMenuItem(
                            text = { Text("بدون اتصال به فاکتور") },
                            onClick = {
                                selectedInvoiceId = null
                                invoiceMenuExpanded = false
                            }
                        )
                        sortedInvoices.forEach { invoice ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(invoice.invoiceNumber)
                                        Text(
                                            "${invoice.type} • ${invoice.customerName}",
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                },
                                onClick = {
                                    selectedInvoiceId = invoice.id
                                    invoiceMenuExpanded = false
                                }
                            )
                        }
                    }
                }

                // Priority selector
                Text(text = "اولویت:", style = MaterialTheme.typography.labelMedium)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf("عادی", "مهم", "فوری").forEach { p ->
                        FilterChip(
                            selected = priority == p,
                            onClick = { priority = p },
                            label = { Text(p) }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("یادآوری خصوصی", style = MaterialTheme.typography.bodyMedium)
                        Text("در زمان یادآوری، عنوان و متن نمایش داده نمی‌شود.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = isPrivateReminder, onCheckedChange = { isPrivateReminder = it })
                }

                // Pin switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = "سنجاق کردن در بالای فهرست:", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = isPinned,
                        onCheckedChange = { isPinned = it }
                    )
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage ?: "",
                        color = RoseExpense,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isBlank()) {
                        errorMessage = "عنوان یادداشت الزامی است."
                        return@Button
                    }
                    val normalizedNoteDate = runCatching {
                        PersianDateHelper.normalizeAndValidateDate(noteDateShamsi)
                    }.getOrElse {
                        errorMessage = "تاریخ ثبت یادداشت معتبر نیست؛ سال، ماه و روز را بررسی کنید."
                        return@Button
                    }
                    val normalizedReminderDate = if (dueDateShamsi.isBlank()) "" else {
                        runCatching { PersianDateHelper.normalizeAndValidateDate(dueDateShamsi) }.getOrElse {
                            errorMessage = "تاریخ یادآوری معتبر نیست؛ سال، ماه و روز را بررسی کنید."
                            return@Button
                        }
                    }
                    val note = (initialNote ?: Note(
                        title = "",
                        content = "",
                        dateShamsi = normalizedNoteDate
                    )).copy(
                        title = title.trim(),
                        content = content.trim(),
                        dateShamsi = normalizedNoteDate,
                        dueDateShamsi = normalizedReminderDate,
                        priority = priority,
                        isPinned = isPinned,
                        isPrivateReminder = isPrivateReminder,
                        customerId = selectedCustomerId,
                        invoiceId = selectedInvoiceId
                    )
                    onSave(note)
                }
            ) {
                Text("ذخیره یادداشت")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )
}
